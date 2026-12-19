package com.startupmini.nyachat.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface BudgetDao {
    @Query("SELECT * FROM category_budgets ORDER BY category ASC")
    fun getAllBudgets(): Flow<List<CategoryBudget>>

    // FASE 3.1: snapshot sekali-jalan untuk worker notifikasi (tanpa Flow).
    @Query("SELECT * FROM category_budgets ORDER BY category ASC")
    suspend fun getAllBudgetsOnce(): List<CategoryBudget>

    @Query("SELECT * FROM category_budgets WHERE category = :category LIMIT 1")
    suspend fun getByCategory(category: String): CategoryBudget?

    @Upsert
    suspend fun upsert(budget: CategoryBudget): Long

    @Query("DELETE FROM category_budgets WHERE category = :category")
    suspend fun deleteByCategory(category: String)

    @Query("DELETE FROM category_budgets")
    suspend fun deleteAllBudgets()
}
