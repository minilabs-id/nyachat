package com.startupmini.nyachat.data.local

import java.io.File

/**
 * Deteksi format file database murni Java (mudah di-unit-test tanpa Android).
 */
object DatabaseFileFormat {
    /** 16 byte header database SQLite plaintext. */
    private val PLAINTEXT_HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

    /** True bila [file] ada, minimal 16 byte, dan diawali header SQLite plaintext. */
    fun isPlaintextSqlite(file: File): Boolean {
        if (!file.isFile || file.length() < PLAINTEXT_HEADER.size) return false
        return try {
            val header = ByteArray(PLAINTEXT_HEADER.size)
            file.inputStream().use { input ->
                var read = 0
                while (read < header.size) {
                    val n = input.read(header, read, header.size - read)
                    if (n <= 0) return false
                    read += n
                }
            }
            header.contentEquals(PLAINTEXT_HEADER)
        } catch (e: Exception) {
            false
        }
    }
}
