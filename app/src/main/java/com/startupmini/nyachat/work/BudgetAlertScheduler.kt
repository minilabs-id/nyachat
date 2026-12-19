package com.startupmini.nyachat.work

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/** FASE 3.1: jadwalkan pemeriksaan anggaran kategori harian (idempoten). */
object BudgetAlertScheduler {
    const val WORK_NAME = "budget_alert_daily"

    fun schedule(context: Context) {
        runCatching {
            val request = PeriodicWorkRequestBuilder<BudgetAlertWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(1, TimeUnit.HOURS)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
