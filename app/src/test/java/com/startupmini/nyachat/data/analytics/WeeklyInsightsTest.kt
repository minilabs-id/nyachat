package com.startupmini.nyachat.data.analytics

import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.data.local.FinancialTransaction
import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sprint-4: unit test insight mingguan/bulanan. Waktu "sekarang" di-inject
 * (Rabu, 15 Juli 2026) supaya hasil deterministik di zona waktu mana pun.
 */
class WeeklyInsightsTest {

    private fun at(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        Calendar.getInstance().apply {
            clear()
            set(year, month - 1, day, hour, 0, 0)
        }.timeInMillis

    /** Rabu, 15 Juli 2026, 12:00. */
    private val now = at(2026, 7, 15)

    private fun expense(amount: Double, timestamp: Long, category: String = Constants.Categories.FOOD, desc: String = "belanja") =
        FinancialTransaction(
            type = Constants.TransactionTypes.EXPENSE,
            category = category,
            amount = amount,
            description = desc,
            loggedBy = "Suami",
            timestamp = timestamp
        )

    @Test
    fun formatRupiahMemakaiPemisahTitikDeterministik() {
        assertEquals("Rp 1.234.567", WeeklyInsights.formatRupiah(1_234_567.0))
        assertEquals("Rp 500", WeeklyInsights.formatRupiah(500.0))
        assertEquals("Rp 0", WeeklyInsights.formatRupiah(0.0))
        assertEquals("Rp 25.000", WeeklyInsights.formatRupiah(25_000.99)) // desimal dibuang
    }

    @Test
    fun weekStartOfMengembalikanSeninNolNol() {
        val monday = WeeklyInsights.weekStartOf(now) // Rabu 15 Juli → Senin 13 Juli
        val cal = Calendar.getInstance().apply { timeInMillis = monday }
        assertEquals(Calendar.MONDAY, cal.get(Calendar.DAY_OF_WEEK))
        assertEquals(0, cal.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, cal.get(Calendar.MINUTE))
        assertEquals(at(2026, 7, 13, 0), monday)
    }

    @Test
    fun weekStartOfHariSeninAdalahHariItuSendiri() {
        assertEquals(at(2026, 7, 13, 0), WeeklyInsights.weekStartOf(at(2026, 7, 13, 7)))
    }

    @Test
    fun tanpaTransaksiTidakAdaInsight() {
        assertTrue(WeeklyInsights.generateInsights(emptyList(), now).isEmpty())
    }

    @Test
    fun skenarioLengkapMenghasilkanTigaInsight() {
        val txs = listOf(
            FinancialTransaction( // pemasukan awal bulan
                type = Constants.TransactionTypes.INCOME,
                category = Constants.Categories.SALARY,
                amount = 5_000_000.0, description = "gaji", loggedBy = "Istri",
                timestamp = at(2026, 7, 1)
            ),
            expense(200_000.0, at(2026, 7, 14), desc = "nasi padang"),        // minggu ini
            expense(50_000.0, at(2026, 7, 15), category = Constants.Categories.TRANSPORT), // minggu ini
            expense(100_000.0, at(2026, 7, 8))                                // minggu lalu
        )
        val insights = WeeklyInsights.generateInsights(txs, now)

        assertEquals(3, insights.size)
        // Minggu ini 250rb vs minggu lalu 100rb → naik 150%.
        assertTrue(insights[0].contains("naik 150%"))
        // Pengeluaran terbesar.
        assertTrue(insights[1].contains("nasi padang"))
        assertTrue(insights[1].contains("Rp 200.000"))
        // Rata-rata harian = 350rb / 15 hari = 23.333.
        assertTrue(insights[2].contains("Rp 23.333"))
    }

    // Dedup: rasio tabungan (kebalikan rasio di banner) & kategori terboros
    // (baris teratas kartu Pengeluaran per Kategori) tidak boleh muncul lagi.
    @Test
    fun tidakMengulangAngkaYangSudahTampilDiKartuLain() {
        val txs = listOf(
            FinancialTransaction(
                type = Constants.TransactionTypes.INCOME,
                category = Constants.Categories.SALARY,
                amount = 5_000_000.0, description = "gaji", loggedBy = "Istri",
                timestamp = at(2026, 7, 1)
            ),
            expense(200_000.0, at(2026, 7, 14), desc = "nasi padang")
        )
        val insights = WeeklyInsights.generateInsights(txs, now)
        assertTrue(insights.none { it.startsWith("Rasio tabungan") })
        assertTrue(insights.none { it.startsWith("Kategori terboros") })
    }

    // Saat Rekap menampilkan bulan tertentu, perbandingan mingguan dimatikan
    // (anchor = akhir bulan itu): tersisa insight yang memang lingkup bulanan.
    @Test
    fun modeBulananTanpaPerbandinganMingguan() {
        val txs = listOf(
            expense(200_000.0, at(2026, 7, 14), desc = "nasi padang"),
            expense(100_000.0, at(2026, 7, 8)),
            expense(500_000.0, at(2026, 6, 20), desc = "bulan lalu") // di luar Juli
        )
        val insights = WeeklyInsights.generateInsights(
            transactions = txs,
            now = at(2026, 7, 31),
            includeWeeklyComparison = false
        )
        assertEquals(2, insights.size)
        assertTrue(insights[0].startsWith("Pengeluaran terbesar: nasi padang"))
        // 300rb / 31 hari = 9.677
        assertTrue(insights[1].contains("Rp 9.677"))
    }

    @Test
    fun pengeluaranTurunMemberiInsightPositif() {
        val txs = listOf(
            expense(50_000.0, at(2026, 7, 14)),  // minggu ini
            expense(100_000.0, at(2026, 7, 8))   // minggu lalu
        )
        val insights = WeeklyInsights.generateInsights(txs, now)
        assertTrue(insights.first().contains("turun 50%"))
    }

    // Audit UI/UX Rekap: persentase ekstrem (baseline kecil) membingungkan —
    // "naik 4739%" diganti kata sederhana supaya tidak terkesan bug.
    @Test
    fun persentaseEkstremDipakaiKataSederhana() {
        val txs = listOf(
            expense(41_305_500.0, at(2026, 7, 14)), // minggu ini (besar)
            expense(850_000.0, at(2026, 7, 8))      // minggu lalu (kecil)
        )
        val insights = WeeklyInsights.generateInsights(txs, now)
        assertTrue(insights.first().contains("naik tajam"))
        // Guard regresi: tidak boleh ada persentase ekstrem yang membingungkan.
        assertTrue(!insights.first().contains("%"))
    }

}
