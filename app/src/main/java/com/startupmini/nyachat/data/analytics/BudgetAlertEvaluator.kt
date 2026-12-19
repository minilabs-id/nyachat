package com.startupmini.nyachat.data.analytics

import java.net.URLDecoder
import java.net.URLEncoder

/** FASE 3.1: satu peringatan anggaran yang baru melewati ambang. */
data class BudgetAlert(
    val category: String,
    val level: BudgetLevel,
    val percentUsed: Double,
    val spentAmount: Double,
    val limitAmount: Double
)

/**
 * FASE 3.1 — logika murni penentuan notifikasi anggaran.
 *
 * Notifikasi hanya dikirim saat level NAIK (SAFE→WARNING→EXCEEDED) pada bulan
 * berjalan, sehingga worker harian tidak mengirim notifikasi yang sama berulang
 * kali. Status level terakhir disimpan per bulan oleh worker di SharedPreferences
 * memakai [encode]/[decode].
 */
object BudgetAlertEvaluator {

    private val RANK = mapOf(
        BudgetLevel.SAFE to 0,
        BudgetLevel.WARNING to 1,
        BudgetLevel.EXCEEDED to 2
    )

    /**
     * Kembalikan anggaran yang levelnya baru naik dibanding `notified`.
     * `notified` = level yang sudah diberitahukan bulan ini (kategori → level).
     */
    fun evaluate(
        progress: List<BudgetProgress>,
        notified: Map<String, BudgetLevel>
    ): List<BudgetAlert> = progress.mapNotNull { p ->
        if (p.level == BudgetLevel.SAFE) return@mapNotNull null
        val previous = notified[p.category]?.let { RANK.getValue(it) } ?: 0
        if (RANK.getValue(p.level) <= previous) return@mapNotNull null
        BudgetAlert(
            category = p.category,
            level = p.level,
            percentUsed = p.percentUsed,
            spentAmount = p.spentAmount,
            limitAmount = p.limitAmount
        )
    }

    /**
     * Snapshot level SEMUA kategori (termasuk yang turun karena anggaran diubah)
     * agar kategori yang turun bisa memicu notifikasi lagi bila naik kembali.
     */
    fun snapshot(progress: List<BudgetProgress>): Map<String, BudgetLevel> =
        progress.associate { it.category to it.level }

    /** Kunci bulan stabil untuk SharedPreferences, mis. `2026-03`. */
    fun monthKey(year: Int, month: Int): String =
        "$year-${month.toString().padStart(2, '0')}"

    fun encode(levels: Map<String, BudgetLevel>): String =
        levels.entries
            .sortedBy { it.key }
            .joinToString("\n") {
                "${URLEncoder.encode(it.key, "UTF-8")}|${it.value.name}"
            }

    fun decode(raw: String?): Map<String, BudgetLevel> {
        if (raw.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, BudgetLevel>()
        for (line in raw.split('\n')) {
            val sep = line.lastIndexOf('|')
            if (sep <= 0) continue
            val category = runCatching {
                URLDecoder.decode(line.substring(0, sep), "UTF-8")
            }.getOrNull() ?: continue
            val level = runCatching {
                BudgetLevel.valueOf(line.substring(sep + 1))
            }.getOrNull() ?: continue
            if (category.isNotEmpty()) out[category] = level
        }
        return out
    }
}
