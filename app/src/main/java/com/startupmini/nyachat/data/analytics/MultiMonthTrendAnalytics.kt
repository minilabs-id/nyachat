package com.startupmini.nyachat.data.analytics

import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.data.local.FinancialTransaction
import java.util.Calendar

/** Satu titik bulanan untuk grafik tren keuangan multi-bulan. */
data class MonthlyTrendPoint(
    val year: Int,
    val month: Int, // 1..12
    val income: Double,
    val expense: Double
) {
    /** Net cashflow bulan ini (pemasukan − pengeluaran). */
    val net: Double get() = income - expense

    /** Label pendek deterministik untuk sumbu grafik, mis. "Agu 25". */
    val label: String
        get() = "${MONTH_SHORT[month.coerceIn(1, 12) - 1]} ${(year % 100).toString().padStart(2, '0')}"

    companion object {
        private val MONTH_SHORT = listOf(
            "Jan", "Feb", "Mar", "Apr", "Mei", "Jun",
            "Jul", "Agu", "Sep", "Okt", "Nov", "Des"
        )
    }
}

/**
 * FASE 3.3 — agregator tren 6 bulan terakhir (murni JVM, tanpa Android/network).
 *
 * Satu pass atas daftar transaksi (O(n)) dengan satu instance Calendar yang
 * dipakai ulang — menghindari alokasi Calendar per transaksi pada daftar besar.
 * Bulan tanpa transaksi tetap muncul sebagai titik nol (kontinuitas grafik),
 * urut dari bulan terlama → terbaru, dan [now] di-inject untuk determinisme test.
 */
object MultiMonthTrendAnalytics {

    const val DEFAULT_MONTHS = 6

    /** Batas aman jumlah bulan agar grafik tetap terbaca. */
    private const val MIN_MONTHS = 1
    private const val MAX_MONTHS = 24

    fun lastMonths(
        transactions: List<FinancialTransaction>,
        now: Long = System.currentTimeMillis(),
        months: Int = DEFAULT_MONTHS
    ): List<MonthlyTrendPoint> {
        val count = months.coerceIn(MIN_MONTHS, MAX_MONTHS)
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val endYear = cal.get(Calendar.YEAR)
        val endMonth = cal.get(Calendar.MONTH) + 1

        // Bangun daftar bulan berurutan (terlama → terbaru) secara mundur.
        val ordered = ArrayList<Pair<Int, Int>>(count)
        var y = endYear
        var m = endMonth
        repeat(count) {
            ordered.add(y to m)
            m -= 1
            if (m == 0) {
                m = 12
                y -= 1
            }
        }
        ordered.reverse()

        // Jendela waktu [awal bulan pertama, awal bulan setelah bulan terakhir).
        val windowCal = Calendar.getInstance()
        val first = ordered.first()
        windowCal.clear()
        windowCal.set(first.first, first.second - 1, 1)
        val startInclusive = windowCal.timeInMillis
        windowCal.clear()
        windowCal.set(endYear, endMonth - 1, 1)
        windowCal.add(Calendar.MONTH, 1)
        val endExclusive = windowCal.timeInMillis

        val income = HashMap<Pair<Int, Int>, Double>(count * 2)
        val expense = HashMap<Pair<Int, Int>, Double>(count * 2)
        if (transactions.isNotEmpty()) {
            val txCal = Calendar.getInstance()
            for (t in transactions) {
                if (t.timestamp < startInclusive || t.timestamp >= endExclusive) continue
                txCal.timeInMillis = t.timestamp
                val key = txCal.get(Calendar.YEAR) to (txCal.get(Calendar.MONTH) + 1)
                when (t.type) {
                    Constants.TransactionTypes.INCOME ->
                        income[key] = (income[key] ?: 0.0) + t.amount
                    Constants.TransactionTypes.EXPENSE ->
                        expense[key] = (expense[key] ?: 0.0) + t.amount
                }
            }
        }

        return ordered.map { (year, month) ->
            MonthlyTrendPoint(
                year = year,
                month = month,
                income = income[year to month] ?: 0.0,
                expense = expense[year to month] ?: 0.0
            )
        }
    }
}
