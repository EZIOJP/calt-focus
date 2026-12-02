package com.calt.focus.system

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.calt.focus.MainActivity

class AssistantReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra(EXTRA_TITLE) ?: "To-do"
        AssistantReminders.show(context, title)
    }

    companion object {
        const val EXTRA_TITLE = "title"
    }
}

object AssistantReminders {
    private const val CHANNEL_ID = "calt_assistant_todos"

    fun show(context: Context, title: String) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "CALT reminders", NotificationManager.IMPORTANCE_DEFAULT),
        )
        if (!NutriNotifier.hasNotificationPermission(context)) return
        val open = PendingIntent.getActivity(
            context,
            title.hashCode(),
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        nm.notify(
            title.hashCode(),
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_agenda)
                .setContentTitle("Reminder")
                .setContentText(title)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }

    fun schedule(context: Context, todoId: String, title: String, atMillis: Long) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, AssistantReminderReceiver::class.java).apply {
            putExtra(AssistantReminderReceiver.EXTRA_TITLE, title)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            todoId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (atMillis > System.currentTimeMillis()) {
            am.set(AlarmManager.RTC_WAKEUP, atMillis, pi)
        }
    }
}
