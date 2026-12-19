package com.startupmini.nyachat.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface RecurringRuleDao {
    @Query("SELECT * FROM recurring_rules ORDER BY isActive DESC, nextRunAt ASC, title ASC")
    fun getAllRules(): Flow<List<RecurringRule>>

    @Query("SELECT * FROM recurring_rules WHERE cloudId = :cloudId LIMIT 1")
    suspend fun getByCloudId(cloudId: String): RecurringRule?

    @Query(
        "SELECT * FROM recurring_rules WHERE isActive = 1 AND autoPost = 1 " +
            "AND nextRunAt <= :now ORDER BY nextRunAt ASC LIMIT :limit"
    )
    suspend fun getDueAutoPost(now: Long, limit: Int = 24): List<RecurringRule>

    @Upsert
    suspend fun upsert(rule: RecurringRule): Long

    @Query("DELETE FROM recurring_rules WHERE cloudId = :cloudId")
    suspend fun deleteByCloudId(cloudId: String)

    @Query("DELETE FROM recurring_rules")
    suspend fun deleteAllRules()

    /** Rekonsiliasi snapshot awal: semua aturan yang pernah berasal dari cloud. */
    @Query("SELECT * FROM recurring_rules WHERE cloudId IS NOT NULL")
    suspend fun getCloudRulesOnce(): List<RecurringRule>
}
