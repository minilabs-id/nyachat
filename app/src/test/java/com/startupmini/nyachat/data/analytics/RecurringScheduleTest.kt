package com.startupmini.nyachat.data.analytics

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class RecurringScheduleTest {

    private fun ts(
        year: Int,
        month: Int,
        day: Int,
        hour: Int = 12,
        minute: Int = 0,
        second: Int = 0
    ): Long = Calendar.getInstance().apply {
        clear()
        set(year, month - 1, day, hour, minute, second)
    }.timeInMillis

    private fun assertLocal(
        expectedYear: Int,
        expectedMonth: Int,
        expectedDay: Int,
        expectedHour: Int,
        expectedMinute: Int,
        actual: Long
    ) {
        val cal = Calendar.getInstance().apply { timeInMillis = actual }
        assertEquals("tahun", expectedYear, cal.get(Calendar.YEAR))
        assertEquals("bulan", expectedMonth, cal.get(Calendar.MONTH) + 1)
        assertEquals("tanggal", expectedDay, cal.get(Calendar.DAY_OF_MONTH))
        assertEquals("jam", expectedHour, cal.get(Calendar.HOUR_OF_DAY))
        assertEquals("menit", expectedMinute, cal.get(Calendar.MINUTE))
    }

    @Test
    fun `mingguan jatuh tempo pada hari target berikutnya pukul 00_00`() {
        // 11 Maret 2026 = Rabu.
        val now = ts(2026, 3, 11)
        val wednesday = Calendar.WEDNESDAY
        val friday = Calendar.FRIDAY
        assertLocal(2026, 3, 18, 0, 0, RecurringSchedule.firstRunAt(now, RecurringSchedule.WEEKLY, wednesday))
        assertLocal(2026, 3, 13, 0, 0, RecurringSchedule.firstRunAt(now, RecurringSchedule.WEEKLY, friday))
    }

    @Test
    fun `bulanan menghitung hari target bulan ini atau bulan berikutnya`() {
        val now = ts(2026, 1, 15)
        assertLocal(2026, 1, 31, 0, 0, RecurringSchedule.firstRunAt(now, RecurringSchedule.MONTHLY, 31))
        // Tepat di tanggal target (sudah lewat 00:00) → bulan berikutnya.
        assertLocal(2026, 2, 28, 0, 0, RecurringSchedule.firstRunAt(ts(2026, 1, 31), RecurringSchedule.MONTHLY, 31))
        // Februari 2028 kabisat → 29.
        assertLocal(2028, 2, 29, 0, 0, RecurringSchedule.firstRunAt(ts(2028, 1, 31), RecurringSchedule.MONTHLY, 31))
    }

    @Test
    fun `advance bulanan menjepit akhir bulan dan mempertahankan hari asli`() {
        val jan31 = ts(2026, 1, 31, 0, 0)
        val feb28 = RecurringSchedule.advance(jan31, RecurringSchedule.MONTHLY, 31)
        assertLocal(2026, 2, 28, 0, 0, feb28)
        val mar31 = RecurringSchedule.advance(feb28, RecurringSchedule.MONTHLY, 31)
        assertLocal(2026, 3, 31, 0, 0, mar31)
    }

    @Test
    fun `advance mingguan menambah tepat tujuh hari`() {
        val start = ts(2026, 3, 13, 0, 0)
        val next = RecurringSchedule.advance(start, RecurringSchedule.WEEKLY, Calendar.FRIDAY)
        assertLocal(2026, 3, 20, 0, 0, next)
    }

    @Test
    fun `validasi dan jepit dayOfCycle sesuai cadence`() {
        assertEquals(1, RecurringSchedule.clampDayOfCycle(RecurringSchedule.WEEKLY, 0))
        assertEquals(7, RecurringSchedule.clampDayOfCycle(RecurringSchedule.WEEKLY, 31))
        assertEquals(28, RecurringSchedule.clampDayOfCycle(RecurringSchedule.MONTHLY, 28))
        assertEquals(31, RecurringSchedule.clampDayOfCycle(RecurringSchedule.MONTHLY, 99))
        org.junit.Assert.assertFalse(RecurringSchedule.isValidCadence("DAILY"))
        org.junit.Assert.assertTrue(RecurringSchedule.isValidCadence(RecurringSchedule.MONTHLY))
    }
}
