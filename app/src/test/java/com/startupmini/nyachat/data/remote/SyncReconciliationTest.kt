package com.startupmini.nyachat.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncReconciliationTest {

    @Test
    fun `baris cloud yang hilang dari snapshot dikembalikan untuk dipurge`() {
        val local = listOf(
            "a" to 100L,
            "b" to 200L,
            "c" to 300L
        )
        assertEquals(listOf("b"), missingRemoteCloudIds(local, setOf("a", "c")))
    }

    @Test
    fun `baris lokal yang belum pernah tersinkron tidak pernah dibuang`() {
        val local = listOf(
            "baru-lokal-1" to null,
            "baru-lokal-2" to null
        )
        assertTrue(missingRemoteCloudIds(local, emptySet()).isEmpty())
    }

    @Test
    fun `baris yang masih ada di cloud tidak dibuang`() {
        val local = listOf("a" to 100L)
        assertTrue(missingRemoteCloudIds(local, setOf("a")).isEmpty())
    }

    @Test
    fun `cloudId kosong diabaikan`() {
        val local = listOf("" to 100L, "   " to 100L)
        assertTrue(missingRemoteCloudIds(local, emptySet()).isEmpty())
    }

    @Test
    fun `allAcked menghitung semua anggota lain tanpa pengirim`() {
        assertTrue(DeliveryState(cloudId = "m1", acked = 2, members = 3).allAcked)
        assertFalse(DeliveryState(cloudId = "m1", acked = 1, members = 3).allAcked)
        assertTrue(DeliveryState(cloudId = "m1", acked = 1, members = 2).allAcked)
        assertFalse(DeliveryState(cloudId = "m1", acked = 0, members = 1).allAcked)
    }
}
