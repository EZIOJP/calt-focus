package com.calt.focus.system

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.calt.focus.MainActivity
import com.calt.focus.R

/**
 * Optional silent persistent notification ("Focus Pill") showing the live active
 * timetable block during FOCUS, BIBLE, BEDTIME, or STRICT modes. Auto-clears in FREE/OPEN.
 */
object FocusPillNotifier {
    private const val CHANNEL_ID = "calt_focus_pill"
    private const val NOTIF_ID = 4401
    private const val PREF = "calt_focus_pill"
    private const val KEY_ENABLED = "enabled"

    fun isEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()
        if (!enabled) clear(ctx)
    }

    fun clear(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(NOTIF_ID)
    }

    fun sync(ctx: Context, profile: String, headline: String, until: String) {
        if (!isEnabled(ctx)) {
            clear(ctx)
            return
        }
        val low = profile.lowercase()
        if (low == "free" || low == "open") {
            clear(ctx)
            return
        }
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Active Focus Block",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
            nm.createNotificationChannel(ch)
        }
        val pi = PendingIntent.getActivity(
            ctx,
            4402,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = "${AppBlocker.profileLabel(low).uppercase()} MODE" + if (until.isNotBlank()) " · until $until" else ""
        val body = headline.ifBlank { "Distracting apps are paused by CALT Focus" }
        val notif = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_calt_focus)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pi)
            .build()
        runCatching { nm.notify(NOTIF_ID, notif) }
    }
}
