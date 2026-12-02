package com.calt.focus.system

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.calt.focus.MainActivity
import com.calt.focus.R
import java.time.LocalTime
import java.time.format.DateTimeFormatter

class CaltFocusWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { id -> mgr.updateAppWidget(id, buildViews(ctx)) }
    }

    companion object {
        private const val PREFS = "calt_widget_state"

        fun updateState(
            ctx: Context,
            profile: String,
            headline: String,
            score: Int?,
            bibleDone: Int,
            blockerOn: Boolean,
        ) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("profile", profile.uppercase())
                .putString("headline", headline.ifBlank { "Open your day board" })
                .putInt("score", score ?: -1)
                .putInt("bible_done", bibleDone)
                .putBoolean("blocker_on", blockerOn)
                .putString("synced_clock", LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")))
                .apply()
            refreshAll(ctx)
        }

        fun refreshAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, CaltFocusWidget::class.java))
            if (ids.isEmpty()) return
            val views = buildViews(ctx)
            ids.forEach { mgr.updateAppWidget(it, views) }
        }

        private fun buildViews(ctx: Context): RemoteViews {
            val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val profile = p.getString("profile", "OPEN").orEmpty().ifBlank { "OPEN" }
            val headline = p.getString("headline", "Tap to open your day board").orEmpty()
            val score = p.getInt("score", -1)
            val bibleDone = p.getInt("bible_done", 0)
            val blockerOn = p.getBoolean("blocker_on", AppBlocker.isEnabled(ctx))
            val clock = p.getString("synced_clock", "").orEmpty()

            val views = RemoteViews(ctx.packageName, R.layout.widget_calt_focus)
            views.setTextViewText(R.id.widget_mode, "CALT FOCUS · $profile")
            views.setTextViewText(R.id.widget_headline, headline)
            views.setTextViewText(R.id.widget_score, if (score >= 0) "$score/100" else "—")
            views.setTextViewText(
                R.id.widget_meta,
                "Bible $bibleDone/3 · Blocker ${if (blockerOn) "On" else "Off"}",
            )
            views.setTextViewText(R.id.widget_sync_time, clock.ifBlank { "CALT" })

            val openIntent = PendingIntent.getActivity(
                ctx,
                101,
                Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_root, openIntent)
            return views
        }
    }
}
