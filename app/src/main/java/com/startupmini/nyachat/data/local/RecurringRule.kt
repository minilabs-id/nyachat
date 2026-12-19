package com.startupmini.nyachat.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * FASE 3.2 — aturan transaksi berulang (mingguan/bulanan).
 *
 * `cloudId` adalah ID dokumen Firestore `families/{PIN}/recurringRules/{cloudId}`
 * sekaligus kunci idempoten transaksi otomatis: transaksi hasil auto-post memakai
 * `cloudId = "${cloudId}_${occurrenceMillis}"` sehingga dua perangkat yang
 * memproses siklus yang sama tidak menghasilkan duplikat (index unik cloudId).
 *
 * `cadence`: "WEEKLY" | "MONTHLY".
 * `dayOfCycle`: WEEKLY = Calendar.DAY_OF_WEEK (1=Minggu..7=Sabtu);
 *              MONTHLY = tanggal 1..31 (dijepit ke akhir bulan bila perlu).
 */
@Entity(
    tableName = "recurring_rules",
    indices = [
        Index(value = ["cloudId"], unique = true),
        Index(value = ["nextRunAt"])
    ]
)
data class RecurringRule(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val cloudId: String,
    val title: String,
    val type: String,
    val category: String,
    val amount: Double,
    val cadence: String,
    val dayOfCycle: Int,
    val nextRunAt: Long,
    val autoPost: Boolean = true,
    val isActive: Boolean = true,
    val loggedBy: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val serverUpdatedAt: Long? = null,
    val authorUid: String? = null
)
