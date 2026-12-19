package com.startupmini.nyachat.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase as AndroidSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * FASE 1.1 — uji migrasi database plaintext lama → SQLCipher pada perangkat/emulator.
 * Memastikan data lama utuh, file hasil tidak lagi memuat header SQLite plaintext,
 * dan dapat dibuka kembali dengan passphrase yang sama.
 */
@RunWith(AndroidJUnit4::class)
class DatabaseEncryptionInstrumentedTest {

    private lateinit var context: Context
    private lateinit var dir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dir = File(context.cacheDir, "sqlcipher-test-${UUID.randomUUID()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun migrasi_plaintext_ke_sqlcipher_mempertahankan_data() {
        val dbFile = File(dir, "legacy.db")
        val plain = AndroidSQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try {
            plain.execSQL("CREATE TABLE notes (id INTEGER PRIMARY KEY, value TEXT NOT NULL)")
            plain.execSQL("INSERT INTO notes (id, value) VALUES (1, 'rahasia keluarga')")
        } finally {
            plain.close()
        }
        assertTrue("File awal harus plaintext", DatabaseEncryption.isPlaintextDatabase(dbFile))

        val passphrase = "passphrase-uji-32-byte-acak-1234"
        assertTrue(DatabaseEncryption.migratePlaintextToEncrypted(dbFile, passphrase))

        assertFalse("Header SQLite plaintext harus hilang", DatabaseEncryption.isPlaintextDatabase(dbFile))
        val bytes = dbFile.readBytes()
        val headerText = String(bytes.take(16).toByteArray(), Charsets.US_ASCII)
        assertFalse(headerText.startsWith("SQLite format 3"))

        // Data lama harus bisa dibaca kembali dengan passphrase.
        val encrypted = SQLiteDatabase.openDatabase(
            dbFile.absolutePath,
            passphrase,
            null,
            SQLiteDatabase.OPEN_READONLY,
            null,
            null
        )
        try {
            encrypted.rawQuery("SELECT value FROM notes WHERE id = 1", null).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("rahasia keluarga", cursor.getString(0))
            }
        } finally {
            encrypted.close()
        }
    }

    @Test
    fun file_sudah_terenkripsi_tidak_dimigrasi_ulang() {
        val dbFile = File(dir, "legacy2.db")
        val plain = AndroidSQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try {
            plain.execSQL("CREATE TABLE t (id INTEGER PRIMARY KEY)")
        } finally {
            plain.close()
        }
        val passphrase = "passphrase-uji-kedua-567890"
        assertTrue(DatabaseEncryption.migratePlaintextToEncrypted(dbFile, passphrase))
        assertFalse(
            "Migrasi kedua pada file terenkripsi harus no-op",
            DatabaseEncryption.migratePlaintextToEncrypted(dbFile, passphrase)
        )
    }
}
