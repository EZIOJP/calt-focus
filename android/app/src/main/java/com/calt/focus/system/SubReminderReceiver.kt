package com.calt.focus.system

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.calt.focus.MainActivity
import com.calt.focus.R
import com.calt.focus.capture.SubscriptionItem
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

class SubReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val name = intent.getStringExtra("sub_name").orEmpty().ifBlank { return }
        val amount = intent.getDoubleExtra("sub_amount", 0.0)
        val day = intent.getIntExtra("sub_day", 1)

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Subscription Renewals",
                NotificationManager.IMPORTANCE_DEFAULT,
            )
            nm.createNotificationChannel(ch)
        }
        val pi = PendingIntent.getActivity(
            context,
            5100 + (name.hashCode() and 0xFF),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val amtStr = "₹" + "%,.0f".format(Locale.US, amount)
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_calt_focus)
            .setContentTitle("$name renews in 2 days")
            .setContentText("$amtStr bills on day $day — still using it?")
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        runCatching { nm.notify(5200 + (name.hashCode() and 0xFF), notif) }
    }

    companion object {
        private const val CHANNEL_ID = "calt_sub_renewals"

        fun scheduleAll(ctx: Context, subs: List<SubscriptionItem>) {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val today = LocalDate.now()
            val zone = ZoneId.systemDefault()
            subs.filter { it.active && it.amountInr > 0 }.take(20).forEach { sub ->
                val targetDay = sub.billingDay.coerceIn(1, 28)
                var billDate = today.withDayOfMonth(targetDay)
                var remindDate = billDate.minusDays(2)
                if (!remindDate.isAfter(today)) {
                    billDate = billDate.plusMonths(1)
                    remindDate = billDate.minusDays(2)
                }
                val triggerMs = remindDate.atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
                val reqCode = 5300 + (sub.id.hashCode() and 0x3FF)
                val pi = PendingIntent.getBroadcast(
                    ctx,
                    reqCode,
                    Intent(ctx, SubReminderReceiver::class.java).apply {
                        putExtra("sub_name", sub.name)
                        putExtra("sub_amount", sub.amountInr)
                        putExtra("sub_day", sub.billingDay)
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                runCatching {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
                }
            }
        }
    }
}
