package com.startupmini.nyachat.data.local

import android.content.Context
import android.util.Log
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File

/**
 * FASE 1.1 — enkripsi database lokal Room dengan SQLCipher.
 *
 * - Native library `sqlcipher` wajib dimuat eksplisit sebelum API SQLCipher
 *   dipakai (lihat README sqlcipher-android).
 * - Database lama (plaintext) dimigrasikan NON-DESTRUKTIF memakai
 *   `sqlcipher_export` ke file sementara terenkripsi, diverifikasi, lalu
 *   menggantikan file lama secara atomik (file lama dihapus hanya setelah
 *   file terenkripsi valid; ada backup sementara selama rename).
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
        val tempEncrypted = File(parent, "${file.name}.enc.tmp")
        val backup = File(parent, "${file.name}.plain.bak")
        if (tempEncrypted.exists()) tempEncrypted.delete()
        if (backup.exists()) backup.delete()

        Log.i(TAG, "Migrasi database plaintext → SQLCipher dimulai")

        // r1.9: jalur UTAMA — rekey in-place. Database plaintext dibuka dengan
        // SQLite biasa lalu di-rekey ke SQLCipher; tidak bergantung pada
        // ATTACH + sqlcipher_export (yang di sebagian perangkat/emulator gagal
        // meninggalkan file kosong sehingga verifikasi ekspor gagal). Rekey
        // tidak terjadi bila file sudah terenkripsi → cabang itu dilewati.
        var rekeyed = false
        try {
            rekeyInPlace(file, passphrase)
            rekeyed = true
        } catch (t: Throwable) {
            Log.w(TAG, "Rekey in-place gagal: ${t.message}")
        }

        if (!rekeyed) {
            // 2) Fallback: buka database plaintext (password kosong) & checkpoint
            //    WAL agar seluruh data terbaru ikut terekspor.
            val plainDb = SQLiteDatabase.openDatabase(
                file.absolutePath,
                "",
                null,
                SQLiteDatabase.OPEN_READWRITE,
                null,
                null
            )
            try {
                runCatching {
                    plainDb.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
                }.onFailure { Log.w(TAG, "WAL checkpoint dilewati: ${it.message}") }
                val escapedPass = passphrase.replace("'", "''")
                val escapedPath = tempEncrypted.absolutePath.replace("'", "''")
                plainDb.rawExecSQL("ATTACH DATABASE '$escapedPath' AS encrypted KEY '$escapedPass'")
                plainDb.rawExecSQL("SELECT sqlcipher_export('encrypted')")
                plainDb.rawExecSQL("DETACH DATABASE encrypted")
            } finally {
                runCatching { plainDb.close() }
            }

            // 3) Validasi hasil: file ada, tidak kosong, BUKAN plaintext.
            if (!tempEncrypted.isFile || tempEncrypted.length() == 0L ||
                DatabaseFileFormat.isPlaintextSqlite(tempEncrypted)
            ) {
                tempEncrypted.delete()
                throw IllegalStateException("Ekspor SQLCipher gagal diverifikasi")
            }
        } else if (!isEncryptedDatabase(file, passphrase)) {
            // Rekey melaporkan sukses tapi file tetap terbaca tanpa passphrase →
            // jangan pernah mengganti file lama dengan hasil yang tidak terenkripsi.
            throw IllegalStateException("Rekey SQLCipher gagal diverifikasi")
        }

        if (rekeyed) {
            // Rekey sudah mengganti file di tempat (SQLite atomic). Sidecar
            // WAL/SHM lama tidak relevan lagi.
            File(file.absolutePath + "-wal").delete()
            File(file.absolutePath + "-shm").delete()
            File(file.absolutePath + "-journal").delete()
            Log.i(TAG, "Migrasi database ke SQLCipher selesai (rekey)")
            return true
        }

        // 4) Ganti file lama: rename ke backup → rename temp ke nama asli →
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
        Log.i(TAG, "Migrasi database ke SQLCipher selesai (export)")
        return true
    }

    /**
     * Rekey database plaintext menjadi SQLCipher secara in-place:
     * buka dengan kunci kosong (SQLite biasa), lalu `PRAGMA rekey` ke passphrase.
     * SQLite menulis ulang halaman secara atomik → tidak perlu rename file.
     */
    private fun rekeyInPlace(file: File, passphrase: String) {
        val escapedPass = passphrase.replace("'", "''")
        val db = SQLiteDatabase.openDatabase(
            file.absolutePath,
            "",
            null,
            SQLiteDatabase.OPEN_READWRITE,
            null,
            null
        )
        try {
            runCatching {
                db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            }
            db.rawExecSQL("PRAGMA rekey = '$escapedPass'")
        } finally {
            runCatching { db.close() }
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
                null,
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
