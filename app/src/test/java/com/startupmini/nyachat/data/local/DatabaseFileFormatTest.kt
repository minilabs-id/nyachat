package com.startupmini.nyachat.data.local

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Unit test deteksi database plaintext (dasar migrasi SQLCipher non-destruktif). */
class DatabaseFileFormatTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `file dengan header SQLite terdeteksi plaintext`() {
        val file = temp.newFile("plain.db")
        file.writeBytes("SQLite format 3\u0000".toByteArray(Charsets.US_ASCII) + ByteArray(100))
        assertTrue(DatabaseFileFormat.isPlaintextSqlite(file))
    }

    @Test
    fun `file terenkripsi acak bukan plaintext`() {
        val file = temp.newFile("enc.db")
        file.writeBytes(ByteArray(64) { (it * 37 + 11).toByte() })
        assertFalse(DatabaseFileFormat.isPlaintextSqlite(file))
    }

    @Test
    fun `file terlalu pendek, kosong, atau tidak ada bukan plaintext`() {
        val short = temp.newFile("short.db").apply { writeBytes("SQLite".toByteArray()) }
        val empty = temp.newFile("empty.db")
        val missing = temp.root.resolve("missing.db")
        assertFalse(DatabaseFileFormat.isPlaintextSqlite(short))
        assertFalse(DatabaseFileFormat.isPlaintextSqlite(empty))
        assertFalse(DatabaseFileFormat.isPlaintextSqlite(missing))
    }
}
