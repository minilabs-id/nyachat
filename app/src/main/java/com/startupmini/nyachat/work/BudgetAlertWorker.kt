package com.startupmini.nyachat.work

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.startupmini.nyachat.Constants
import com.startupmini.nyachat.data.analytics.BudgetAlertEvaluator
import com.startupmini.nyachat.data.analytics.BudgetAnalytics
import com.startupmini.nyachat.data.local.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar

/**
 * FASE 3.1 — worker harian yang mengecek pengeluaran bulan berjalan terhadap
 * anggaran per kategori dan mengirim notifikasi saat level naik ke WARNING /
 * EXCEEDED. Idempoten: level terakhir bulan itu disimpan di SharedPreferences.
 */
class BudgetAlertWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val ctx = applicationContext
        try {
            val prefs = ctx.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
            if (!prefs.getBoolean(Constants.Prefs.CHAT_NOTIFICATIONS_ENABLED, true)) {
                return@withContext Result.success()
            }
            val db = AppDatabase.getDatabase(ctx)
            val budgets = db.budgetDao().getAllBudgetsOnce()
            if (budgets.isEmpty()) return@withContext Result.success()

            val cal = Calendar.getInstance().apply {
                set(Calendar.DAY_OF_MONTH, 1)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val year = cal.get(Calendar.YEAR)
            val month = cal.get(Calendar.MONTH) + 1
            val start = cal.timeInMillis
            cal.add(Calendar.MONTH, 1)
            val end = cal.timeInMillis

            val expenses = db.transactionDao().getByTypeBetween(
                Constants.TransactionTypes.EXPENSE, start, end
            )
            val progress = BudgetAnalytics.compute(budgets, expenses, year, month)
            val prefKey = PREF_PREFIX + BudgetAlertEvaluator.monthKey(year, month)
            val notified = BudgetAlertEvaluator.decode(prefs.getString(prefKey, null))
            val alerts = BudgetAlertEvaluator.evaluate(progress, notified)

            val editor = prefs.edit()
            editor.putString(prefKey, BudgetAlertEvaluator.encode(BudgetAlertEvaluator.snapshot(progress)))
            // Bersihkan state bulan lama supaya SharedPreferences tidak menumpuk.
            prefs.all.keys
                .filter { it.startsWith(PREF_PREFIX) && it != prefKey }
                .forEach { editor.remove(it) }
            editor.apply()

            if (alerts.isNotEmpty()) BudgetNotifier.notifyAlerts(ctx, alerts)
            Result.success()
        } catch (e: Exception) {
            Log.w(TAG, "BudgetAlertWorker gagal: ${e.message}")
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "BudgetAlertWorker"
        private const val PREF_PREFIX = "budget_alert_levels_"
    }
}
