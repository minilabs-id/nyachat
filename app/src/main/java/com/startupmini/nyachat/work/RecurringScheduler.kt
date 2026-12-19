package com.startupmini.nyachat.work

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/** FASE 3.2: jadwalkan pemeriksaan transaksi berulang harian (idempoten). */
object RecurringScheduler {
    const val WORK_NAME = "recurring_rules_daily"

    fun schedule(context: Context) {
        runCatching {
            val request = PeriodicWorkRequestBuilder<RecurringWorker>(24, TimeUnit.HOURS)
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
