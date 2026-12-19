package com.startupmini.nyachat.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.startupmini.nyachat.MainActivity
import com.startupmini.nyachat.R
import com.startupmini.nyachat.data.analytics.BudgetAlert
import com.startupmini.nyachat.data.analytics.BudgetLevel
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

/** FASE 3.1: notifikasi lokal saat pengeluaran kategori melewati ambang anggaran. */
object BudgetNotifier {
    const val CHANNEL_ID = "budget_alerts"
    private const val NOTIFICATION_ID = 0x42554447 // "BUDG"

    fun notifyAlerts(context: Context, alerts: List<BudgetAlert>) {
        if (alerts.isEmpty()) return
        createChannel(context)
        val fmt = NumberFormat.getNumberInstance(Locale.forLanguageTag("id-ID"))
        val lines = alerts.map { a ->
            val percent = a.percentUsed.coerceAtLeast(0.0).roundToInt()
            val spent = "Rp ${fmt.format(a.spentAmount)}"
            val limit = "Rp ${fmt.format(a.limitAmount)}"
            val template = if (a.level == BudgetLevel.EXCEEDED) {
                R.string.budget_notif_line_exceeded
            } else {
                R.string.budget_notif_line_warning
            }
            context.getString(template, a.category, percent, spent, limit)
        }
        val body = lines.joinToString("\n")
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_logo)
            .setContentTitle(context.getString(R.string.budget_notif_title))
            .setContentText(lines.first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pending)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            // Izin POST_NOTIFICATIONS belum diberikan — abaikan.
        }
    }

    private fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.budget_notif_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.budget_notif_channel_desc)
        }
        manager.createNotificationChannel(channel)
    }
}
