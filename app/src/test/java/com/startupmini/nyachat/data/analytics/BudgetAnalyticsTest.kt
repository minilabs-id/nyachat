package com.startupmini.nyachat.data.analytics

import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.data.local.CategoryBudget
import com.startupmini.nyachat.data.local.FinancialTransaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class BudgetAnalyticsTest {

    private fun ts(year: Int, month: Int, day: Int = 10): Long =
        Calendar.getInstance().apply {
            clear()
            set(year, month - 1, day, 12, 0, 0)
        }.timeInMillis

    private fun tx(type: String, category: String, amount: Double, timestamp: Long) =
        FinancialTransaction(
            type = type,
            category = category,
            amount = amount,
            description = "uji",
            loggedBy = "Suami",
            timestamp = timestamp
        )

    private fun budget(category: String, limit: Double, threshold: Int = 80) =
        CategoryBudget(category = category, monthlyLimitAmount = limit, alertThresholdPercent = threshold)

    @Test
    fun `tanpa anggaran mengembalikan daftar kosong`() {
        assertTrue(
            BudgetAnalytics.compute(
                emptyList(),
                listOf(tx(Constants.TransactionTypes.EXPENSE, Constants.Categories.FOOD, 10_000.0, ts(2026, 3))),
                2026, 3
            ).isEmpty()
        )
    }

    @Test
    fun `menghitung pemakaian hanya dari pengeluaran pada bulan yang diminta`() {
        val budgets = listOf(budget(Constants.Categories.FOOD, 1_000_000.0))
        val txs = listOf(
            tx(Constants.TransactionTypes.EXPENSE, Constants.Categories.FOOD, 400_000.0, ts(2026, 3, 2)),
            tx(Constants.TransactionTypes.EXPENSE, Constants.Categories.FOOD, 300_000.0, ts(2026, 3, 8)),
            tx(Constants.TransactionTypes.INCOME, Constants.Categories.FOOD, 999_000.0, ts(2026, 3, 3)),
            tx(Constants.TransactionTypes.EXPENSE, Constants.Categories.FOOD, 500_000.0, ts(2026, 2, 20)),
            tx(Constants.TransactionTypes.EXPENSE, Constants.Categories.TRANSPORT, 250_000.0, ts(2026, 3, 9))
        )

        val result = BudgetAnalytics.compute(budgets, txs, 2026, 3)
        assertEquals(1, result.size)
        val food = result.first()
        assertEquals(Constants.Categories.FOOD, food.category)
        assertEquals(700_000.0, food.spentAmount, 0.001)
        assertEquals(70.0, food.percentUsed, 0.001)
        assertEquals(300_000.0, food.remainingAmount, 0.001)
        assertEquals(BudgetLevel.SAFE, food.level)
    }

    @Test
    fun `ambang peringatan dan terlampaui mengikuti alertThresholdPercent`() {
        val budgets = listOf(
            budget(Constants.Categories.FOOD, 100_000.0, 80),
            budget(Constants.Categories.TRANSPORT, 100_000.0, 90),
            budget(Constants.Categories.GROCERIES, 100_000.0, 80)
        )
        val txs = listOf(
            tx(Constants.TransactionTypes.EXPENSE, Constants.Categories.FOOD, 85_000.0, ts(2026, 3)),
            tx(Constants.TransactionTypes.EXPENSE, Constants.Categories.TRANSPORT, 85_000.0, ts(2026, 3)),
            tx(Constants.TransactionTypes.EXPENSE, Constants.Categories.GROCERIES, 120_000.0, ts(2026, 3))
        )

        val byCategory = BudgetAnalytics.compute(budgets, txs, 2026, 3).associateBy { it.category }
        assertEquals(BudgetLevel.WARNING, byCategory.getValue(Constants.Categories.FOOD).level)
        assertEquals(BudgetLevel.SAFE, byCategory.getValue(Constants.Categories.TRANSPORT).level)
        val groceries = byCategory.getValue(Constants.Categories.GROCERIES)
        assertEquals(BudgetLevel.EXCEEDED, groceries.level)
        assertTrue(groceries.isExceeded)
        assertEquals(0.0, groceries.remainingAmount, 0.001)
    }

    @Test
    fun `diurutkan dari persentase pemakaian tertinggi`() {
        val budgets = listOf(
            budget(Constants.Categories.FOOD, 1_000_000.0),
            budget(Constants.Categories.TRANSPORT, 100_000.0)
        )
        val txs = listOf(
            tx(Constants.TransactionTypes.EXPENSE, Constants.Categories.FOOD, 100_000.0, ts(2026, 3)),
            tx(Constants.TransactionTypes.EXPENSE, Constants.Categories.TRANSPORT, 90_000.0, ts(2026, 3))
        )
        val result = BudgetAnalytics.compute(budgets, txs, 2026, 3)
        assertEquals(Constants.Categories.TRANSPORT, result.first().category)
        assertEquals(Constants.Categories.FOOD, result.last().category)
    }
}
