package com.startupmini.nyachat.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase as AndroidSQLiteDatabase
import android.util.Log
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File
import java.nio.ByteBuffer

/**
 * FASE 1.1 — enkripsi database lokal Room dengan SQLCipher.
 *
 * - Native library `sqlcipher` wajib dimuat eksplisit sebelum API SQLCipher
 *   dipakai (lihat README sqlcipher-android).
 * - Database lama (plaintext) dimigrasikan NON-DESTRUKTIF: salin file (setelah
 *   checkpoint WAL) ke temp → buka temp dengan SQLCipher **tanpa kunci** → file
 *   tetap plaintext (SQLCipher tidak menyentuh header saat kunci kosong), lalu
 *   kunci koneksi dengan `PRAGMA rekey` → seluruh halaman ditulis ulang
 *   terenkripsi secara atomik → verifikasi dengan passphrase → rename atomik.
 * - Jalur cadangan: buka salinan plaintext dengan kunci kosong, ATTACH file
 *   terenkripsi + `sqlcipher_export`. Dipakai bila rekey tidak memberi hasil.
 * - Jika semua jalur gagal, file plaintext asli TIDAK dirusak dan pemanggil
 *   bisa fallback membuka plaintext (dicoba lagi pada peluncuran berikutnya).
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

        // 2) Siapkan file hasil terenkripsi. Coba rekey in-place pada salinan
        //    (via `PRAGMA rekey`); bila gagal, coba sqlcipher_export.
        var produced = false
        if (tryRekey(file, sourceCopy, tempEncrypted, passphrase) &&
            isEncryptedDatabase(tempEncrypted, passphrase)
        ) {
            produced = true
        } else {
            sourceCopy.delete()
            produced = tryExport(file, sourceCopy, tempEncrypted, passphrase) &&
                isEncryptedDatabase(tempEncrypted, passphrase)
        }
        sourceCopy.delete()

        if (!produced || !tempEncrypted.isFile || tempEncrypted.length() == 0L ||
            DatabaseFileFormat.isPlaintextSqlite(tempEncrypted)
        ) {
            tempEncrypted.delete()
            throw IllegalStateException("Ekspor SQLCipher gagal diverifikasi")
        }

        // 3) Ganti file lama: rename ke backup → rename temp ke nama asli →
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
     * Jalur 1: salin plaintext ke [workCopy], buka dengan SQLCipher tanpa kunci
     * (SQLCipher tidak mengenkripsi file yang belum punya header SQLCipher),
     * lalu `PRAGMA rekey` ke [passphrase]. SQLite menulis ulang semua halaman
     * secara atomik ke file kerja; hasilnya [workCopy] terenkripsi. Caller
     * memindahkan file hasil via rename di akhir (lihat [migratePlaintextToEncrypted]).
     */
    private fun tryRekey(original: File, workCopy: File, outFile: File, passphrase: String): Boolean {
        return runCatching {
            original.copyTo(workCopy, overwrite = true)
            val escapedPass = passphrase.replace("'", "''")
            val db = SQLiteDatabase.openDatabase(
                workCopy.absolutePath,
                "",
                null,
                SQLiteDatabase.OPEN_READWRITE,
                null
            )
            try {
                db.rawExecSQL("PRAGMA rekey = '$escapedPass'")
                db.rawQuery("SELECT count(*) FROM sqlite_master", null).use { it.moveToFirst() }
            } finally {
                runCatching { db.close() }
            }
            if (workCopy.renameTo(outFile)) true else {
                workCopy.copyTo(outFile, overwrite = true)
                workCopy.delete()
                true
            }
        }.getOrElse { t ->
            Log.w(TAG, "Rekey salinan gagal: ${t.message}")
            false
        }
    }

    /**
     * Jalur 2: salin plaintext ke [workCopy] (juga menyegarkan file utama agar
     * tidak ada WAL), lalu salin lagi ke [workCopy] sebagai header SQLite yang
     * bersih, buka dengan SQLCipher tanpa kunci ("membaca plaintext lewat
     * SQLCipher"), ATTACH file [outFile] dengan KEY lalu `sqlcipher_export`.
     */
    private fun tryExport(original: File, workCopy: File, outFile: File, passphrase: String): Boolean {
        return runCatching {
            if (workCopy.exists()) workCopy.delete()
            original.copyTo(workCopy, overwrite = true)
            if (outFile.exists()) outFile.delete()
            val escapedPass = passphrase.replace("'", "''")
            val escapedPath = outFile.absolutePath.replace("'", "''")
            val src = SQLiteDatabase.openDatabase(
                workCopy.absolutePath,
                "",
                null,
                SQLiteDatabase.OPEN_READWRITE,
                null
            )
            try {
                src.rawExecSQL("ATTACH DATABASE '$escapedPath' AS encrypted KEY '$escapedPass'")
                src.rawExecSQL("SELECT sqlcipher_export('encrypted')")
                src.rawExecSQL("DETACH DATABASE encrypted")
            } finally {
                runCatching { src.close() }
            }
            outFile.isFile && outFile.length() > 0
        }.getOrElse { t ->
            Log.w(TAG, "sqlcipher_export gagal: ${t.message}")
            false
        }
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
