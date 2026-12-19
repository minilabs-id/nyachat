package com.startupmini.nyachat.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * FASE 3.1 — anggaran (budget) bulanan per kategori pengeluaran.
 *
 * Satu baris per kategori (index unik). Nominal selalu di-snap ke rupiah penuh
 * (normalizeAmount). `updatedAt` = jam perangkat penulis (kontrak rules
 * Firestore budgets), `serverUpdatedAt` = waktu server Firestore untuk resolusi
 * konflik deterministik lintas perangkat (LWW).
 */
@Entity(
    tableName = "category_budgets",
    indices = [Index(value = ["category"], unique = true)]
)
data class CategoryBudget(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val category: String,
    val monthlyLimitAmount: Double,
    val alertThresholdPercent: Int = 80,
    val updatedAt: Long = System.currentTimeMillis(),
    val serverUpdatedAt: Long? = null,
    val authorUid: String? = null
)
