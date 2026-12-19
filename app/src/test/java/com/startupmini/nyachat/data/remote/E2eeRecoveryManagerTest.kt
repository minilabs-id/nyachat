package com.startupmini.nyachat.data.remote

import com.startupmini.nyachat.data.backup.BackupCrypto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class E2eeRecoveryManagerTest {

    @Test
    fun `generate menghasilkan 10 grup hex valid dan format konsisten`() {
        val key = E2eeRecoveryManager.generateRecoveryKey()
        assertEquals(10, key.split("-").size)
        assertTrue(key.split("-").all { it.length == 4 })
        val normalized = E2eeRecoveryManager.normalizeRecoveryKey(key)
        assertEquals(40, normalized.length)
        assertTrue(E2eeRecoveryManager.isValidRecoveryKey(normalized))
        assertEquals(key, E2eeRecoveryManager.formatRecoveryKey(normalized))
        // Dua kunci acak berbeda.
        assertFalse(key == E2eeRecoveryManager.generateRecoveryKey())
    }

    @Test
    fun `normalize mengabaikan dash spasi dan huruf kecil`() {
        assertEquals(
            "ABCDEF0123456789ABCDEF0123456789ABCDEF01",
            E2eeRecoveryManager.normalizeRecoveryKey("abcd-ef01 2345-6789abcd ef01-2345-6789-abcd-ef01")
        )
        assertFalse(E2eeRecoveryManager.isValidRecoveryKey("ABCD"))
        assertFalse(E2eeRecoveryManager.isValidRecoveryKey("G".repeat(40)))
    }

    @Test
    fun `amplop recovery hanya bisa dibuka kunci pemulihan yang benar`() {
        val key = E2eeRecoveryManager.normalizeRecoveryKey(E2eeRecoveryManager.generateRecoveryKey())
        val payload = """{"familyId":"ws-1","uid":"u1","privateKey":"secret"}"""
        val blob = BackupCrypto.encryptToEnvelope(payload, key, iterations = 1_000)
        assertEquals(payload, BackupCrypto.decryptEnvelope(blob, key))
        val wrong = BackupCrypto.encryptToEnvelope(payload, key, iterations = 1_000)
            .let { BackupCrypto.decryptEnvelope(it, "0".repeat(40)) }
        assertNull(wrong)
    }
}
