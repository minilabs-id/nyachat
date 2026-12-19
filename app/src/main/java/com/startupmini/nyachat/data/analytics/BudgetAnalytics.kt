package com.startupmini.nyachat.data.analytics

import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.data.local.CategoryBudget
import com.startupmini.nyachat.data.local.FinancialTransaction
import java.util.Calendar

enum class BudgetLevel { SAFE, WARNING, EXCEEDED }

/** Progres satu anggaran kategori pada bulan tertentu. */
data class BudgetProgress(
    val category: String,
    val limitAmount: Double,
    val spentAmount: Double,
    val percentUsed: Double,
    val thresholdPercent: Int,
    val level: BudgetLevel
) {
    val remainingAmount: Double get() = (limitAmount - spentAmount).coerceAtLeast(0.0)
    val isExceeded: Boolean get() = level == BudgetLevel.EXCEEDED
}

/**
 * FASE 3.1 — perhitungan progres anggaran (murni JVM, O(n) satu pass).
 * Hanya transaksi PENGELUARAN pada tahun/bulan yang diminta yang dihitung.
 */
object BudgetAnalytics {

    fun compute(
        budgets: List<CategoryBudget>,
        transactions: List<FinancialTransaction>,
        year: Int,
        month: Int
    ): List<BudgetProgress> {
        if (budgets.isEmpty()) return emptyList()
        val spentByCategory = HashMap<String, Double>()
        if (transactions.isNotEmpty()) {
            val cal = Calendar.getInstance()
            for (t in transactions) {
                if (t.type != Constants.TransactionTypes.EXPENSE) continue
                cal.timeInMillis = t.timestamp
                if (cal.get(Calendar.YEAR) != year || cal.get(Calendar.MONTH) + 1 != month) continue
                spentByCategory[t.category] = (spentByCategory[t.category] ?: 0.0) + t.amount
            }
        }
        return budgets
            .filter { it.monthlyLimitAmount > 0.0 && it.category.isNotBlank() }
            .map { b ->
                val spent = spentByCategory[b.category] ?: 0.0
                val percent = spent / b.monthlyLimitAmount * 100.0
                val threshold = b.alertThresholdPercent.coerceIn(1, 100)
                val level = when {
                    percent >= 100.0 -> BudgetLevel.EXCEEDED
                    percent >= threshold -> BudgetLevel.WARNING
                    else -> BudgetLevel.SAFE
                }
                BudgetProgress(
                    category = b.category,
                    limitAmount = b.monthlyLimitAmount,
                    spentAmount = spent,
                    percentUsed = percent,
                    thresholdPercent = threshold,
                    level = level
                )
            }
            .sortedByDescending { it.percentUsed }
    }
}
