package com.startupmini.nyachat.data.remote

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r1.9 (perbaikan sync): kunci grup lokal harus dianggap basi bila belum ada
 * atau epoch tersimpannya berbeda dari epoch marker server — perangkat yang
 * ketinggalan rotasi tidak boleh terus memakai grup key lama.
 */
class E2eeKeyStalenessTest {

    @Test
    fun `tanpa kunci lokal selalu basi`() {
        assertTrue(E2eeSyncManager.isGroupKeyStale(hasKey = false, cachedEpoch = 0L, markerEpoch = 0L))
        assertTrue(E2eeSyncManager.isGroupKeyStale(hasKey = false, cachedEpoch = 3L, markerEpoch = 3L))
    }

    @Test
    fun `kunci dengan epoch sama tidak basi`() {
        assertFalse(E2eeSyncManager.isGroupKeyStale(hasKey = true, cachedEpoch = 0L, markerEpoch = 0L))
        assertFalse(E2eeSyncManager.isGroupKeyStale(hasKey = true, cachedEpoch = 4L, markerEpoch = 4L))
    }

    @Test
    fun `kunci yang ketinggalan epoch dianggap basi`() {
        assertTrue(E2eeSyncManager.isGroupKeyStale(hasKey = true, cachedEpoch = 0L, markerEpoch = 1L))
        assertTrue(E2eeSyncManager.isGroupKeyStale(hasKey = true, cachedEpoch = -1L, markerEpoch = 0L))
    }
}
