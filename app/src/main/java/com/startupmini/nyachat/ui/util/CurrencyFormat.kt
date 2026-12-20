package com.startupmini.nyachat.ui.util

import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

/**
 * SATU sumber kebenaran formatter Rupiah UI (audit screens/ 2026-08-14).
 *
 * Sebelumnya pola identik ini diduplikasi di 7 tempat (RekapCharts ×3,
 * RekapList, RekapScreen, ChatBubbles, MainActivity) — mengubah format
 * (mis. 0 → 2 desimal) berarti mengedit 7 file dan mudah melenceng antar
 * layar. Sekarang cukup satu fungsi.
 *
 * Catatan: `NumberFormat` TIDAK thread-safe dan tidak di-cache antar
 * pemanggil — setiap pemanggil memegang instance sendiri (pola `remember {}`
 * di Composable tetap benar).
 */
fun idrCurrencyFormat(): NumberFormat =
    NumberFormat.getCurrencyInstance(Locale.forLanguageTag("id-ID")).apply {
        maximumFractionDigits = 0
    }

/**
 * Nominal ringkas untuk metadata chat (badge finansial) — tetap dibaca cepat
 * tanpa memakan lebar bubble: 50.000 → "Rp50rb", 5.000.000 → "Rp5jt",
 * 1.250.000 → "Rp1,3jt". Pembulatan 1 desimal (locale id-ID, koma) dan
 * ambang 999,5 supaya tidak pernah muncul "Rp1000rb". Nilai asli tetap utuh
 * di database; ini murni tampilan. Tanda minus diletakkan di depan "Rp".
 */
fun compactIdr(amount: Double): String {
    val locale = Locale.forLanguageTag("id-ID")
    fun fmt(value: Double, maxDecimals: Int): String =
        NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = 0
            maximumFractionDigits = maxDecimals
            // HALF_UP eksplisit: 1,25jt → 1,3jt (bukan 1,2jt karena HALF_EVEN).
            roundingMode = RoundingMode.HALF_UP
        }.format(value)
    val abs = kotlin.math.abs(amount)
    val sign = if (amount < 0) "-" else ""
    val body = when {
        abs >= 1_000_000_000_000.0 -> fmt(abs / 1_000_000_000_000.0, 1) + "T"
        abs >= 999_500_000.0 -> fmt(abs / 1_000_000_000.0, 1) + "M"
        abs >= 999_500.0 -> fmt(abs / 1_000_000.0, 1) + "jt"
        abs >= 1_000.0 -> fmt(abs / 1_000.0, 1) + "rb"
        else -> fmt(abs, 0)
    }
    return sign + "Rp" + body
}
