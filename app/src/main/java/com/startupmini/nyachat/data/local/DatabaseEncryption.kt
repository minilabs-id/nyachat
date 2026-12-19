package com.startupmini.nyachat.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase as AndroidSQLiteDatabase
import android.util.Log
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File

/**
 * FASE 1.1 — enkripsi database lokal Room dengan SQLCipher.
 *
 * - Native library `sqlcipher` wajib dimuat eksplisit sebelum API SQLCipher
 *   dipakai (lihat README sqlcipher-android).
 * - Database lama (plaintext) dimigrasikan NON-DESTRUKTIF: salin file (setelah
 *   checkpoint WAL) ke temp → buka temp dengan SQLCipher kunci kosong (membaca
 *   plaintext) → `ATTACH` file terenkripsi + `sqlcipher_export` → verifikasi
 *   dengan passphrase → rename atomik menggantikan file lama.
 * - Jika migrasi gagal, file plaintext asli TIDAK dirusak dan pemanggil bisa
 *   fallback membuka plaintext (dicoba lagi pada peluncuran berikutnya).
 */
object DatabaseEncryption {
    private const val TAG = "DatabaseEncryption"

    /** Nama file database Room — satu sumber kebenaran dengan AppDatabase. */
    const val DATABASE_NAME = "keuangan_pasutri_db"

    @Volatile
    private var nativeLoaded = false

    fun ensureNativeLoaded() {
        if (nativeLoaded) return
        synchronized(this) {
            if (!nativeLoaded) {
                System.loadLibrary("sqlcipher")
                nativeLoaded = true
            }
        }
    }

    fun databaseFile(context: Context): File =
        context.applicationContext.getDatabasePath(DATABASE_NAME)

    fun isPlaintextDatabase(file: File): Boolean = DatabaseFileFormat.isPlaintextSqlite(file)

    /**
     * Migrasi plaintext → SQLCipher bila [file] masih plaintext.
     * Return true kalau migrasi terjadi; false kalau file tidak ada / sudah
     * terenkripsi. Melempar exception bila migrasi gagal (file lama utuh).
     */
    @Throws(Exception::class)
    fun migratePlaintextToEncrypted(file: File, passphrase: String): Boolean {
        if (!file.isFile || !DatabaseFileFormat.isPlaintextSqlite(file)) return false
        ensureNativeLoaded()
        val parent = file.parentFile ?: throw IllegalStateException("Folder database tidak ditemukan")
        val sourceCopy = File(parent, "${file.name}.plain.src.tmp")
        val tempEncrypted = File(parent, "${file.name}.enc.tmp")
        val backup = File(parent, "${file.name}.plain.bak")
        if (sourceCopy.exists()) sourceCopy.delete()
        if (tempEncrypted.exists()) tempEncrypted.delete()
        if (backup.exists()) backup.delete()

        Log.i(TAG, "Migrasi database plaintext → SQLCipher dimulai")

        // 1) Checkpoint WAL lewat SQLite Android (membaca plaintext apa adanya):
        //    seluruh data terbaru harus berada di file utama sebelum disalin.
        runCatching {
            val androidDb = AndroidSQLiteDatabase.openDatabase(
                file.absolutePath,
                null,
                AndroidSQLiteDatabase.OPEN_READWRITE
            )
            try {
                androidDb.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            } finally {
                runCatching { androidDb.close() }
            }
        }.onFailure { Log.w(TAG, "Checkpoint WAL dilewati: ${it.message}") }

        // 2) Salin database plaintext ke file kerja. SQLite selalu menulis
        //    header "SQLite format 3" di awal file; SQLCipher yang membuka
        //    file ini dengan kunci kosong akan memperlakukannya sebagai
        //    SQLite biasa, lalu ATTACH + sqlcipher_export menulis file baru
        //    yang terenkripsi.
        file.copyTo(sourceCopy, overwrite = true)

        // 3) Ekspor ke database terenkripsi baru.
        var source: SQLiteDatabase? = null
        try {
            source = openSqlCipherPlaintext(sourceCopy)
            val escapedPass = passphrase.replace("'", "''")
            val escapedPath = tempEncrypted.absolutePath.replace("'", "''")
            source.rawExecSQL("ATTACH DATABASE '$escapedPath' AS encrypted KEY '$escapedPass'")
            source.rawExecSQL("SELECT sqlcipher_export('encrypted')")
            source.rawExecSQL("DETACH DATABASE encrypted")
        } finally {
            runCatching { source?.close() }
            sourceCopy.delete()
        }

        // 4) Validasi hasil: file ada, tidak kosong, BUKAN plaintext, dan dapat
        //    dibuka memakai passphrase.
        if (!tempEncrypted.isFile || tempEncrypted.length() == 0L ||
            DatabaseFileFormat.isPlaintextSqlite(tempEncrypted) ||
            !isEncryptedDatabase(tempEncrypted, passphrase)
        ) {
            tempEncrypted.delete()
            throw IllegalStateException("Ekspor SQLCipher gagal diverifikasi")
        }

        // 5) Ganti file lama: rename ke backup → rename temp ke nama asli →
        //    hapus backup + sidecar WAL/SHM lama. Bila rename kedua gagal,
        //    kembalikan backup agar data lama tetap dapat dibuka.
        if (!file.renameTo(backup)) {
            tempEncrypted.delete()
            throw IllegalStateException("Gagal memindahkan database lama")
        }
        if (!tempEncrypted.renameTo(file)) {
            backup.renameTo(file)
            tempEncrypted.delete()
            throw IllegalStateException("Gagal memasang database terenkripsi")
        }
        File(file.absolutePath + "-wal").delete()
        File(file.absolutePath + "-shm").delete()
        File(file.absolutePath + "-journal").delete()
        backup.delete()
        Log.i(TAG, "Migrasi database ke SQLCipher selesai")
        return true
    }

    /**
     * Buka file plaintext dengan SQLCipher kunci kosong. Pada sebagian versi
     * SQLCipher, kunci kosong tetap membuka file sebagai plaintext; bila tidak
     * (file dianggap terenkripsi/rusak), lempar agar fallback dipakai pemanggil.
     */
    private fun openSqlCipherPlaintext(sourceCopy: File): SQLiteDatabase {
        return SQLiteDatabase.openDatabase(
            sourceCopy.absolutePath,
            "",
            null,
            SQLiteDatabase.OPEN_READWRITE,
            null
        )
    }

    /** Verifikasi file dapat dibuka dengan passphrase (SQLCipher) dan bukan plaintext. */
    private fun isEncryptedDatabase(file: File, passphrase: String): Boolean {
        if (!file.isFile || file.length() < 16 || DatabaseFileFormat.isPlaintextSqlite(file)) return false
        return try {
            val db = SQLiteDatabase.openDatabase(
                file.absolutePath,
                passphrase,
                null,
                SQLiteDatabase.OPEN_READONLY,
                null
            )
            try {
                db.rawQuery("SELECT count(*) FROM sqlite_master", null).use { it.moveToFirst() }
                true
            } finally {
                runCatching { db.close() }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Verifikasi SQLCipher gagal: ${t.message}")
            false
        }
    }
}
