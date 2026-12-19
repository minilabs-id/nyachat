package com.startupmini.nyachat.data.analytics

import java.util.Calendar

/**
 * FASE 3.2 — perhitungan jadwal transaksi berulang (murni JVM, tanpa Android).
 *
 * - WEEKLY : `dayOfCycle` = Calendar.DAY_OF_WEEK (1=Minggu .. 7=Sabtu).
 * - MONTHLY: `dayOfCycle` = tanggal 1..31; bila bulan lebih pendek, dijepit ke
 *   hari terakhir bulan tersebut.
 * - Jadwal berjalan pada pukul 00:00 waktu lokal.
 */
object RecurringSchedule {
    const val WEEKLY = "WEEKLY"
    const val MONTHLY = "MONTHLY"
    /** Batas catch-up agar jam perangkat yang maju jauh tidak membanjiri DB. */
    const val MAX_CATCH_UP = 24

    fun isValidCadence(cadence: String): Boolean = cadence == WEEKLY || cadence == MONTHLY

    fun clampDayOfCycle(cadence: String, day: Int): Int =
        if (cadence == WEEKLY) day.coerceIn(1, 7) else day.coerceIn(1, 31)

    private fun startOfDay(cal: Calendar): Calendar = cal.apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }

    /**
     * Jatuh tempo pertama setelah [nowMillis] (tidak pernah di masa lalu).
     * Aturan yang dibuat tepat pada hari jadwalnya mulai berlaku pada siklus
     * berikutnya (hari ini sudah lewat pukul 00:00).
     */
    fun firstRunAt(
        nowMillis: Long,
        cadence: String,
        dayOfCycle: Int,
        calendar: Calendar = Calendar.getInstance()
    ): Long {
        val day = clampDayOfCycle(cadence, dayOfCycle)
        val cal = startOfDay(calendar.apply { timeInMillis = nowMillis })
        if (cadence == WEEKLY) {
            var diff = (day - cal.get(Calendar.DAY_OF_WEEK) + 7) % 7
            if (diff == 0) diff = 7
            cal.add(Calendar.DAY_OF_YEAR, diff)
            return cal.timeInMillis
        }
        cal.set(Calendar.DAY_OF_MONTH, 1)
        cal.set(Calendar.DAY_OF_MONTH, day.coerceAtMost(cal.getActualMaximum(Calendar.DAY_OF_MONTH)))
        if (cal.timeInMillis <= nowMillis) {
            cal.set(Calendar.DAY_OF_MONTH, 1)
            cal.add(Calendar.MONTH, 1)
            cal.set(Calendar.DAY_OF_MONTH, day.coerceAtMost(cal.getActualMaximum(Calendar.DAY_OF_MONTH)))
        }
        return cal.timeInMillis
    }

    /** Satu siklus setelah [fromNextRunAt] (mempertahankan jam lokal). */
    fun advance(
        fromNextRunAt: Long,
        cadence: String,
        dayOfCycle: Int,
        calendar: Calendar = Calendar.getInstance()
    ): Long {
        val day = clampDayOfCycle(cadence, dayOfCycle)
        val cal = calendar.apply { timeInMillis = fromNextRunAt }
        if (cadence == WEEKLY) {
            cal.add(Calendar.DAY_OF_YEAR, 7)
            return cal.timeInMillis
        }
        cal.set(Calendar.DAY_OF_MONTH, 1)
        cal.add(Calendar.MONTH, 1)
        cal.set(Calendar.DAY_OF_MONTH, day.coerceAtMost(cal.getActualMaximum(Calendar.DAY_OF_MONTH)))
        return cal.timeInMillis
    }
}
