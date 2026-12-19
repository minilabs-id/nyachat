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
import com.startupmini.nyachat.data.repository.RecurringPosting
import java.text.NumberFormat
import java.util.Locale

/** FASE 3.2: notifikasi lokal setelah transaksi berulang dicatat otomatis. */
object RecurringNotifier {
    const val CHANNEL_ID = "recurring_reminders"
    private const val NOTIFICATION_ID = 0x52454355 // "RECU"

    fun notifyPosted(context: Context, postings: List<RecurringPosting>) {
        if (postings.isEmpty()) return
        createChannel(context)
        val fmt = NumberFormat.getNumberInstance(Locale.forLanguageTag("id-ID"))
        val total = postings.sumOf { it.totalAmount }
        val totalText = "Rp ${fmt.format(total)}"
        val body = if (postings.size == 1 && postings.first().occurrences == 1) {
            context.getString(
                R.string.recurring_notif_body_single,
                postings.first().ruleTitle,
                "Rp ${fmt.format(postings.first().totalAmount)}"
            )
        } else {
            context.getString(
                R.string.recurring_notif_body_multi,
                postings.sumOf { it.occurrences },
                totalText
            )
        }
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
            .setContentTitle(context.getString(R.string.recurring_notif_title))
            .setContentText(body)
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
            context.getString(R.string.recurring_notif_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.recurring_notif_channel_desc)
        }
        manager.createNotificationChannel(channel)
    }
}
