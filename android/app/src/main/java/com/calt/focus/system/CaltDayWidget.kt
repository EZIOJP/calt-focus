package com.calt.focus.system

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.calt.focus.MainActivity
import com.calt.focus.R
import com.calt.focus.data.PlanBlock
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.TextStyle
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Home-screen day calendar in an agenda style: date header with a day-progress ring, a NOW / NEXT card
 * with live block progress, and a scrollable colour-coded schedule. Data comes from the last hub sync;
 * the widget re-renders at each block boundary (and every few minutes) so "now" stays accurate.
 */
class CaltDayWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        render(ctx, mgr, ids)
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == ACTION_TICK) refreshAll(ctx) else super.onReceive(ctx, intent)
    }

    override fun onDisabled(ctx: Context) {
        ctx.getSystemService(AlarmManager::class.java)?.cancel(tickIntent(ctx))
    }

    internal data class DayRow(
        val start: Int,
        val end: Int,
        val startClock: String,
        val endClock: String,
        val status: String,
        val category: String,
        val title: String,
    )

    companion object {
        private const val PREFS = "calt_day_widget"
        private const val ACTION_TICK = "com.calt.focus.DAY_WIDGET_TICK"
        private const val MAX_TICK_MIN = 5
        private val clockFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

        /** Saves today's blocks (called after each hub sync) and redraws every day widget. */
        fun updateBlocks(ctx: Context, blocks: List<PlanBlock>) {
            val today = LocalDate.now().toString()
            val rows = blocks
                .filter { it.date.isBlank() || it.date == today }
                .sortedBy { it.startMinutes }
                .joinToString("\n") { b ->
                    listOf(
                        b.startMinutes,
                        b.endMinutes,
                        b.startClock,
                        b.endClock,
                        b.status,
                        b.category.ifBlank { b.tag }.replace('|', '/'),
                        b.title.replace('\n', ' ').replace('|', '/'),
                    ).joinToString("|")
                }
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("day", today)
                .putString("rows", rows)
                .putString("synced", LocalTime.now().format(clockFmt))
                .apply()
            refreshAll(ctx)
        }

        fun refreshAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, CaltDayWidget::class.java))
            if (ids.isEmpty()) return
            render(ctx, mgr, ids)
        }

        internal fun loadRows(ctx: Context): List<DayRow> {
            val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (p.getString("day", "") != LocalDate.now().toString()) return emptyList()
            return p.getString("rows", "").orEmpty().lines().mapNotNull { line ->
                val f = line.split('|', limit = 7)
                if (f.size < 7) return@mapNotNull null
                val start = f[0].toIntOrNull() ?: return@mapNotNull null
                val end = f[1].toIntOrNull() ?: return@mapNotNull null
                DayRow(start, end, f[2], f[3], f[4], f[5], f[6])
            }
        }

        /** Category label and colour for a block, from its title and category. */
        internal fun styleFor(title: String, category: String): Pair<String, Int> {
            val s = "$title $category".lowercase(Locale.US)
            fun has(vararg words: String) = words.any { it in s }
            return when {
                has("bible", "prayer", "devotion", "church", "worship") -> "Bible" to 0xFFF5B841.toInt()
                has("breakfast", "brunch", "lunch", "dinner", "meal", "snack", "food") -> "Meal" to 0xFF3DD68C.toInt()
                has("gym", "workout", "exercise", "walk", "sport", "yoga", "run ") -> "Move" to 0xFFFF6B6B.toInt()
                has("sleep", "bed", "nap", "wind down") -> "Rest" to 0xFF9B8CFF.toInt()
                has("bath", "self-care", "self care", "selfcare", "shower", "hygiene") -> "Self-care" to 0xFF36C2B4.toInt()
                has("break", "free", "leisure", "social", "family") -> "Break" to 0xFF8A94A6.toInt()
                has("study", "focus", "deep", "work", "class", "lecture", "exam", "revision", "sprint", "code") ->
                    "Focus" to 0xFF4C8DFF.toInt()
                else -> category.ifBlank { "Block" }.replaceFirstChar { it.uppercase() } to 0xFF4C8DFF.toInt()
            }
        }

        internal fun duration(min: Int): String {
            val m = min.coerceAtLeast(0)
            return when {
                m < 60 -> "$m min"
                m % 60 == 0 -> "${m / 60}h"
                else -> "${m / 60}h ${m % 60}m"
            }
        }

        internal fun nowMinutes(): Int = LocalTime.now().let { it.hour * 60 + it.minute }

        private fun render(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
            val rows = loadRows(ctx)
            ids.forEach { id -> mgr.updateAppWidget(id, buildViews(ctx, id, rows)) }
            mgr.notifyAppWidgetViewDataChanged(ids, R.id.day_list)
            scheduleTick(ctx, rows)
        }

        private fun buildViews(ctx: Context, appWidgetId: Int, rows: List<DayRow>): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget_calt_day)
            val today = LocalDate.now()
            val nowMin = nowMinutes()

            v.setTextViewText(R.id.day_num, today.dayOfMonth.toString())
            v.setTextViewText(R.id.day_weekday, today.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US))
            val month = today.month.getDisplayName(TextStyle.FULL, Locale.US)
            v.setTextViewText(R.id.day_month, if (rows.isEmpty()) month else "$month · ${rows.size} blocks")

            val done = rows.count { it.status == "done" || it.end <= nowMin }
            v.setProgressBar(R.id.day_ring, 100, if (rows.isEmpty()) 0 else done * 100 / rows.size, false)
            v.setTextViewText(R.id.day_ring_text, if (rows.isEmpty()) "—" else "$done/${rows.size}")

            val current = rows.firstOrNull { nowMin in it.start until it.end }
            val next = rows.firstOrNull { it.start > nowMin }
            when {
                current != null -> {
                    val (label, _) = styleFor(current.title, current.category)
                    v.setTextViewText(R.id.day_now_label, "NOW")
                    v.setTextViewText(R.id.day_now_left, "${duration(current.end - nowMin)} left")
                    v.setTextViewText(R.id.day_now_title, current.title)
                    v.setTextViewText(
                        R.id.day_now_time,
                        "${current.startClock} – ${current.endClock} · $label" +
                            (next?.let { " · then ${it.title}" } ?: ""),
                    )
                    val span = (current.end - current.start).coerceAtLeast(1)
                    v.setViewVisibility(R.id.day_now_progress, View.VISIBLE)
                    v.setProgressBar(R.id.day_now_progress, 100, (nowMin - current.start) * 100 / span, false)
                }
                next != null -> {
                    val (label, _) = styleFor(next.title, next.category)
                    v.setTextViewText(R.id.day_now_label, "NEXT")
                    v.setTextViewText(R.id.day_now_left, "in ${duration(next.start - nowMin)}")
                    v.setTextViewText(R.id.day_now_title, next.title)
                    v.setTextViewText(R.id.day_now_time, "${next.startClock} – ${next.endClock} · $label")
                    v.setViewVisibility(R.id.day_now_progress, View.GONE)
                }
                else -> {
                    v.setTextViewText(R.id.day_now_label, if (rows.isEmpty()) "SYNC" else "DONE")
                    v.setTextViewText(R.id.day_now_left, "")
                    v.setTextViewText(
                        R.id.day_now_title,
                        if (rows.isEmpty()) "No plan for today yet" else "Day complete",
                    )
                    v.setTextViewText(
                        R.id.day_now_time,
                        if (rows.isEmpty()) "Open CALT Focus to sync your PC plan" else "All ${rows.size} blocks finished",
                    )
                    v.setViewVisibility(R.id.day_now_progress, View.GONE)
                }
            }

            val svc = Intent(ctx, CaltDayWidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }
            @Suppress("DEPRECATION")
            v.setRemoteAdapter(R.id.day_list, svc)
            v.setEmptyView(R.id.day_list, R.id.day_empty)
            val firstOpen = rows.indexOfFirst { it.end > nowMin }
            if (firstOpen > 0) v.setScrollPosition(R.id.day_list, firstOpen)

            val open = Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            v.setOnClickPendingIntent(
                R.id.day_root,
                PendingIntent.getActivity(ctx, 102, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
            )
            val templateFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            v.setPendingIntentTemplate(R.id.day_list, PendingIntent.getActivity(ctx, 103, open, templateFlags))

            val synced = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("synced", "").orEmpty()
            v.setTextViewText(R.id.day_footer, if (synced.isBlank()) "CALT Focus" else "Synced $synced · CALT Focus")
            return v
        }

        private fun tickIntent(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
            ctx,
            104,
            Intent(ctx, CaltDayWidget::class.java).setAction(ACTION_TICK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        /** Re-renders at the next block boundary, or within a few minutes so the countdown stays fresh. */
        private fun scheduleTick(ctx: Context, rows: List<DayRow>) {
            val am = ctx.getSystemService(AlarmManager::class.java) ?: return
            val nowMin = nowMinutes()
            val boundary = rows.flatMap { listOf(it.start, it.end) }.filter { it > nowMin }.minOrNull()
            val waitMin = ((boundary ?: (nowMin + MAX_TICK_MIN)) - nowMin).coerceIn(1, MAX_TICK_MIN)
            val now = System.currentTimeMillis()
            val minuteStart = now - (now % 60_000L)
            val at = minuteStart + waitMin * 60_000L + 2_000L
            runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC, at, tickIntent(ctx)) }
        }
    }
}

class CaltDayWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = DayRowsFactory(applicationContext)
}

private class DayRowsFactory(private val ctx: Context) : RemoteViewsService.RemoteViewsFactory {
    private var rows: List<CaltDayWidget.DayRow> = emptyList()

    override fun onCreate() {}

    override fun onDataSetChanged() {
        rows = CaltDayWidget.loadRows(ctx)
    }

    override fun onDestroy() {
        rows = emptyList()
    }

    override fun getCount(): Int = rows.size

    override fun getViewAt(position: Int): RemoteViews {
        val v = RemoteViews(ctx.packageName, R.layout.widget_day_row)
        val r = rows.getOrNull(position) ?: return v
        val nowMin = CaltDayWidget.nowMinutes()
        val isNow = nowMin in r.start until r.end
        val done = !isNow && (r.status == "done" || r.end <= nowMin)
        val (label, color) = CaltDayWidget.styleFor(r.title, r.category)
        val textColor = ctx.getColor(if (done) R.color.day_muted else R.color.day_text)

        v.setTextViewText(R.id.row_start, r.startClock)
        v.setTextViewText(R.id.row_end, r.endClock)
        v.setTextViewText(R.id.row_title, if (done) "✓  ${r.title}" else r.title)
        v.setTextViewText(R.id.row_meta, "${CaltDayWidget.duration(r.end - r.start)} · $label")
        v.setTextColor(R.id.row_title, textColor)
        v.setTextColor(R.id.row_start, textColor)
        v.setInt(R.id.row_bar, "setColorFilter", if (done) ctx.getColor(R.color.day_track) else color)
        v.setInt(R.id.row_root, "setBackgroundResource", if (isNow) R.drawable.day_row_now_bg else 0)
        v.setViewVisibility(R.id.row_badge, if (isNow) View.VISIBLE else View.GONE)
        v.setOnClickFillInIntent(R.id.row_root, Intent())
        return v
    }

    override fun getLoadingView(): RemoteViews? = null

    override fun getViewTypeCount(): Int = 1

    override fun getItemId(position: Int): Long = position.toLong()

    override fun hasStableIds(): Boolean = true
}
