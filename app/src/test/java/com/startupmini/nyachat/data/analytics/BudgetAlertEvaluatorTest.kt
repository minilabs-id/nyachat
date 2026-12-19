package com.startupmini.nyachat.data.analytics

import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.data.local.CategoryBudget
import com.startupmini.nyachat.data.local.FinancialTransaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class BudgetAlertEvaluatorTest {

    private fun ts(year: Int, month: Int, day: Int = 10): Long =
        Calendar.getInstance().apply {
            clear()
            set(year, month - 1, day, 12, 0, 0)
        }.timeInMillis

    private fun tx(category: String, amount: Double, timestamp: Long) =
        FinancialTransaction(
            type = Constants.TransactionTypes.EXPENSE,
            category = category,
            amount = amount,
            description = "uji",
            loggedBy = "Suami",
            timestamp = timestamp
        )

    private fun budget(category: String, limit: Double, threshold: Int = 80) =
        CategoryBudget(category = category, monthlyLimitAmount = limit, alertThresholdPercent = threshold)

    private fun progress(spent: Double, limit: Double = 100_000.0, threshold: Int = 80, category: String = Constants.Categories.FOOD): List<BudgetProgress> =
        BudgetAnalytics.compute(
            listOf(budget(category, limit, threshold)),
            listOf(tx(category, spent, ts(2026, 3))),
            2026, 3
        )

    @Test
    fun `level aman tidak memicu notifikasi`() {
        val p = progress(50_000.0)
        assertTrue(BudgetAlertEvaluator.evaluate(p, emptyMap()).isEmpty())
    }

    @Test
    fun `warning dan exceeded memicu notifikasi saat pertama kali`() {
        val warn = BudgetAlertEvaluator.evaluate(progress(85_000.0), emptyMap())
        assertEquals(1, warn.size)
        assertEquals(BudgetLevel.WARNING, warn.first().level)
        assertEquals(Constants.Categories.FOOD, warn.first().category)

        val exceeded = BudgetAlertEvaluator.evaluate(progress(120_000.0), emptyMap())
        assertEquals(1, exceeded.size)
        assertEquals(BudgetLevel.EXCEEDED, exceeded.first().level)
        assertEquals(120.0, exceeded.first().percentUsed, 0.001)
    }

    @Test
    fun `level yang sama tidak dinotifikasi ulang tetapi kenaikan level dinotifikasi`() {
        val notifiedWarn = mapOf(Constants.Categories.FOOD to BudgetLevel.WARNING)
        assertTrue(BudgetAlertEvaluator.evaluate(progress(90_000.0), notifiedWarn).isEmpty())

        val alerts = BudgetAlertEvaluator.evaluate(progress(110_000.0), notifiedWarn)
        assertEquals(1, alerts.size)
        assertEquals(BudgetLevel.EXCEEDED, alerts.first().level)
    }

    @Test
    fun `level turun lalu naik lagi bisa memicu notifikasi baru`() {
        val p = progress(110_000.0)
        val snapshot = BudgetAlertEvaluator.snapshot(p)
        assertEquals(BudgetLevel.EXCEEDED, snapshot[Constants.Categories.FOOD])

        // Anggaran dinaikkan → turun ke SAFE, snapshot ikut turun.
        val lowered = progress(50_000.0, limit = 200_000.0)
        val snapshot2 = BudgetAlertEvaluator.snapshot(lowered)
        assertEquals(BudgetLevel.SAFE, snapshot2[Constants.Categories.FOOD])
        assertTrue(
            BudgetAlertEvaluator.evaluate(lowered, snapshot2).isEmpty()
        )

        // Naik ke WARNING lagi dengan snapshot terbaru → notifikasi muncul.
        val raisedAgain = progress(170_000.0, limit = 200_000.0)
        val alerts = BudgetAlertEvaluator.evaluate(raisedAgain, snapshot2)
        assertEquals(1, alerts.size)
        assertEquals(BudgetLevel.WARNING, alerts.first().level)
    }

    @Test
    fun `encode dan decode round-trip mempertahankan kategori khusus`() {
        val levels = mapOf(
            Constants.Categories.FOOD to BudgetLevel.WARNING,
            "Kebutuhan | Rumah Tangga" to BudgetLevel.EXCEEDED,
            "Anak & Sekolah" to BudgetLevel.SAFE
        )
        val decoded = BudgetAlertEvaluator.decode(BudgetAlertEvaluator.encode(levels))
        assertEquals(levels, decoded)
        assertTrue(BudgetAlertEvaluator.decode(null).isEmpty())
    }

    @Test
    fun `decode mengabaikan baris tidak valid`() {
        val raw = "Makanan|WARNING\nrusak\n|EXCEEDED\nTransport|UNKNOWN"
        val decoded = BudgetAlertEvaluator.decode(raw)
        assertEquals(mapOf("Makanan" to BudgetLevel.WARNING), decoded)
    }

    @Test
    fun `monthKey selalu dua digit`() {
        assertEquals("2026-03", BudgetAlertEvaluator.monthKey(2026, 3))
        assertEquals("2026-12", BudgetAlertEvaluator.monthKey(2026, 12))
    }
}
