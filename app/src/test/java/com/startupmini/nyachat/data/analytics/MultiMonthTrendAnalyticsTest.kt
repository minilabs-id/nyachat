package com.startupmini.nyachat.data.analytics

import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.data.local.FinancialTransaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class MultiMonthTrendAnalyticsTest {

    private fun ts(year: Int, month: Int, day: Int = 10): Long =
        Calendar.getInstance().apply {
            clear()
            set(year, month - 1, day, 12, 0, 0)
        }.timeInMillis

    private fun tx(type: String, amount: Double, timestamp: Long) = FinancialTransaction(
        type = type,
        category = if (type == Constants.TransactionTypes.INCOME) {
            Constants.Categories.SALARY
        } else {
            Constants.Categories.FOOD
        },
        amount = amount,
        description = "uji",
        loggedBy = "Suami",
        timestamp = timestamp
    )

    @Test
    fun `daftar kosong menghasilkan enam bulan nol urut terlama ke terbaru`() {
        val now = ts(2026, 3, 15)
        val points = MultiMonthTrendAnalytics.lastMonths(emptyList(), now = now)

        assertEquals(6, points.size)
        assertEquals(listOf(10, 11, 12, 1, 2, 3), points.map { it.month })
        assertEquals(listOf(2025, 2025, 2025, 2026, 2026, 2026), points.map { it.year })
        assertTrue(points.all { it.income == 0.0 && it.expense == 0.0 && it.net == 0.0 })
    }

    @Test
    fun `menjumlahkan pemasukan dan pengeluaran per bulan serta net cashflow`() {
        val now = ts(2026, 3, 15)
        val txs = listOf(
            tx(Constants.TransactionTypes.INCOME, 5_000_000.0, ts(2026, 3, 1)),
            tx(Constants.TransactionTypes.EXPENSE, 1_250_000.0, ts(2026, 3, 2)),
            tx(Constants.TransactionTypes.EXPENSE, 750_000.0, ts(2026, 3, 9)),
            tx(Constants.TransactionTypes.EXPENSE, 300_000.0, ts(2026, 1, 20))
        )

        val points = MultiMonthTrendAnalytics.lastMonths(txs, now = now)
        val mar = points.last()
        val jan = points[3]

        assertEquals(3, mar.month)
        assertEquals(5_000_000.0, mar.income, 0.001)
        assertEquals(2_000_000.0, mar.expense, 0.001)
        assertEquals(3_000_000.0, mar.net, 0.001)
        assertEquals(300_000.0, jan.expense, 0.001)
        assertEquals(0.0, points[4].expense, 0.001) // Februari kosong tetap ada
    }

    @Test
    fun `transaksi di luar jendela enam bulan diabaikan`() {
        val now = ts(2026, 3, 15)
        val txs = listOf(
            tx(Constants.TransactionTypes.EXPENSE, 999_000.0, ts(2025, 9, 30)), // sebelum Okt 2025
            tx(Constants.TransactionTypes.EXPENSE, 111_000.0, ts(2026, 4, 1)),  // bulan depan
            tx(Constants.TransactionTypes.EXPENSE, 45_000.0, ts(2025, 10, 1))  // tepat awal jendela
        )

        val points = MultiMonthTrendAnalytics.lastMonths(txs, now = now)
        val total = points.sumOf { it.expense }

        assertEquals(45_000.0, total, 0.001)
        assertEquals(45_000.0, points.first().expense, 0.001)
    }

    @Test
    fun `melintasi batas tahun dan menghormati jumlah bulan kustom`() {
        val now = ts(2026, 1, 5)
        val points = MultiMonthTrendAnalytics.lastMonths(
            listOf(tx(Constants.TransactionTypes.INCOME, 100_000.0, ts(2025, 12, 31))),
            now = now,
            months = 3
        )

        assertEquals(3, points.size)
        assertEquals(listOf(11, 12, 1), points.map { it.month })
        assertEquals(100_000.0, points[1].income, 0.001)
        assertEquals(12, points[1].month)
        assertEquals(2025, points[1].year)
        assertEquals("Des 25", points[1].label)
        assertEquals("Jan 26", points.last().label)
    }

    @Test
    fun `jumlah bulan di luar batas dijepit 1 sampai 24`() {
        val now = ts(2026, 3, 15)
        assertEquals(1, MultiMonthTrendAnalytics.lastMonths(emptyList(), now, 0).size)
        assertEquals(24, MultiMonthTrendAnalytics.lastMonths(emptyList(), now, 999).size)
    }
}
