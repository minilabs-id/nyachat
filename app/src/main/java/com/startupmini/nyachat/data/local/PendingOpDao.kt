package com.startupmini.nyachat.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface PendingOpDao {
    @Insert
    suspend fun insert(op: PendingOp): Long

    /** Semua ops, urut dari yang tertua. */
    @Query("SELECT * FROM pending_ops ORDER BY createdAt ASC")
    suspend fun getAll(): List<PendingOp>

    /**
     * Hanya ops berstatus PENDING (FASE 1.2) — op FAILED_PERM tidak ikut
     * dikuras sehingga tidak memblokir op lain di belakangnya.
     */
    @Query("SELECT * FROM pending_ops WHERE status = 'PENDING' ORDER BY createdAt ASC")
    suspend fun getPending(): List<PendingOp>

    @Query("SELECT COUNT(*) FROM pending_ops")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM pending_ops WHERE status = 'FAILED_PERM'")
    suspend fun countFailedPerm(): Int

    /** Jumlah op gagal permanen secara reaktif (banner/indikator UI). */
    @Query("SELECT COUNT(*) FROM pending_ops WHERE status = 'FAILED_PERM'")
    fun countFailedPermFlow(): Flow<Int>

    @Query(
        "UPDATE pending_ops SET status = :status, attemptCount = :attempts, " +
            "lastErrorCode = :errorCode WHERE id = :id"
    )
    suspend fun updateStatus(id: Long, status: String, attempts: Int, errorCode: String?)

    @Query(
        "UPDATE pending_ops SET attemptCount = :attempts, lastErrorCode = :errorCode " +
            "WHERE id = :id"
    )
    suspend fun recordAttempt(id: Long, attempts: Int, errorCode: String?)

    @Query("DELETE FROM pending_ops WHERE status = 'FAILED_PERM'")
    suspend fun deleteFailedPerm()

    @Query("DELETE FROM pending_ops WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM pending_ops")
    suspend fun deleteAll()
}
