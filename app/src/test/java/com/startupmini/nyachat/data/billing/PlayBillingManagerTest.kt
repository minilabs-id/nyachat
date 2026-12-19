package com.startupmini.nyachat.data.billing

import com.startupmini.nyachat.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** FASE BILLING: kontrak product ID klien harus sinkron dengan default backend. */
class PlayBillingManagerTest {

    @Test
    fun `product id default sinkron dengan backend nyachat_pro_monthly`() {
        assertEquals("nyachat_pro_monthly", PlayBillingManager.productId())
        assertEquals(PlayBillingManager.productId(), BuildConfig.PLAY_PRO_PRODUCT_ID)
        assertTrue(PlayBillingManager.productId().isNotBlank())
    }
}
