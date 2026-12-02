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

/**
 * Home-screen clipboard bridge widget:
 * - Clip -> PC: sends phone clipboard (text OR copied image) to the PC clipboard.
 * - Photo -> PC: opens photo picker and puts the chosen picture on the PC clipboard (Ctrl+V ready).
 * - PC -> Phone: pulls the PC clipboard onto the phone.
 */
class CaltCopyWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { id -> mgr.updateAppWidget(id, buildViews(ctx)) }
    }

    companion object {
        private const val PREFS = "calt_copy_widget"
        private const val KEY_STATUS = "status"

        fun setStatus(ctx: Context, status: String) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_STATUS, status)
                .apply()
            refreshAll(ctx)
        }

        fun refreshAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, CaltCopyWidget::class.java))
            if (ids.isEmpty()) return
            val views = buildViews(ctx)
            ids.forEach { mgr.updateAppWidget(it, views) }
        }

        private fun modeIntent(ctx: Context, mode: String, reqCode: Int): PendingIntent {
            val intent = Intent(ctx, CaltCopyActivity::class.java)
                .putExtra(CaltCopyActivity.EXTRA_MODE, mode)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            return PendingIntent.getActivity(
                ctx,
                reqCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun buildViews(ctx: Context): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget_calt_copy)
            val status = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_STATUS, null)
                ?: "Tap Clip or Photo to copy to PC"
            v.setTextViewText(R.id.copy_status, status)

            v.setOnClickPendingIntent(R.id.copy_clip_pc, modeIntent(ctx, CaltCopyActivity.MODE_PUSH_CLIP, 401))
            v.setOnClickPendingIntent(R.id.copy_photo_pc, modeIntent(ctx, CaltCopyActivity.MODE_PUSH_PHOTO, 402))
            v.setOnClickPendingIntent(R.id.copy_pc_phone, modeIntent(ctx, CaltCopyActivity.MODE_PULL, 403))

            val open = Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            v.setOnClickPendingIntent(
                R.id.copy_title,
                PendingIntent.getActivity(ctx, 410, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
            )
            return v
        }
    }
}
