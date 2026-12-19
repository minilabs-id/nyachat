package com.startupmini.nyachat.work

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.data.local.AppDatabase
import com.startupmini.nyachat.data.local.SecureStorage
import com.startupmini.nyachat.data.remote.FirestoreSyncManager
import com.startupmini.nyachat.data.repository.FinanceRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * FASE 3.2 — worker latar belakang untuk auto-catat transaksi berulang.
 *
 * Jika user login + PIN workspace tersimpan, sinkronisasi diaktifkan lebih dulu
 * (sebentar) supaya transaksi & aturan hasil auto-post langsung terkirim ke
 * antrean/cloud; dihentikan lagi di finally. Worker aman dijalankan berulang:
 * transaksi memakai cloudId deterministik dan aturan di-advance setelah diproses.
 */
class RecurringWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val ctx = applicationContext
        val prefs = ctx.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
        var started = false
        try {
            val db = AppDatabase.getDatabase(ctx)
            val repository = FinanceRepository(
                db,
                db.chatMessageDao(),
                db.transactionDao(),
                db.pendingOpDao()
            )
            val pin = SecureStorage.getSecret(ctx, Constants.Prefs.WORKSPACE_PIN)
            val role = prefs.getString(Constants.Prefs.WORKSPACE_ROLE, Constants.Roles.MEMBER)
                ?: Constants.Roles.MEMBER
            if (!pin.isNullOrBlank() && FirestoreSyncManager.isSignedIn()) {
                FirestoreSyncManager.start(
                    pin, role,
                    db.chatMessageDao(), db.transactionDao(), db.pendingOpDao(),
                    db.budgetDao(), db.recurringRuleDao()
                )
                started = true
            }
            val postings = repository.processDueRecurringRules()
            if (postings.isNotEmpty() &&
                prefs.getBoolean(Constants.Prefs.CHAT_NOTIFICATIONS_ENABLED, true)
            ) {
                RecurringNotifier.notifyPosted(ctx, postings)
            }
            Result.success()
        } catch (e: Exception) {
            Log.w(TAG, "RecurringWorker gagal: ${e.message}")
            Result.retry()
        } finally {
            if (started) runCatching { FirestoreSyncManager.stop() }
        }
    }

    companion object {
        private const val TAG = "RecurringWorker"
    }
}
