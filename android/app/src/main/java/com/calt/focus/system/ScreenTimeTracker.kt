package com.calt.focus.system

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Process
import android.provider.Settings
import com.calt.focus.data.AppUsageRow
import java.util.Calendar

object ScreenTimeTracker {
    // Hard rule: Phone, Chrome, and WhatsApp are NEVER blocked.
    val neverBlockedPackages = setOf(
        "com.android.dialer",
        "com.google.android.dialer",
        "com.samsung.android.dialer",
        "com.android.chrome",
        "com.whatsapp",
        "com.whatsapp.w4b",
    )

    val distractionPackages = setOf(
        "com.google.android.youtube",
        "com.instagram.android",
        "com.zhiliaoapp.musically",
        "com.snapchat.android",
        "com.reddit.frontpage",
        "com.twitter.android",
    )

    fun hasUsagePermission(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        @Suppress("DEPRECATION")
        val mode = appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName,
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /** Opens this app's own Usage Access page where supported, otherwise the full list. */
    fun openUsageSettings(context: Context) {
        val pkgUri = Uri.parse("package:${context.packageName}")
        val direct = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, pkgUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val list = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(direct) }.onFailure { context.startActivity(list) }
    }

    /**
     * Sideloaded apps on Android 13+ get "restricted settings": the Usage Access and
     * Notification Access switches stay greyed out until the user allows them from App info (⋮ menu).
     */
    fun openAppInfo(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    /** Phone unlocks per day for the last [days] days, oldest first (Android 9+). */
    fun dailyUnlocks(context: Context, days: Int = 7): List<Pair<java.time.LocalDate, Int>> {
        if (!hasUsagePermission(context) || android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.P) {
            return emptyList()
        }
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val zone = java.time.ZoneId.systemDefault()
        val today = java.time.LocalDate.now()
        val first = today.minusDays((days - 1).toLong())
        val counts = IntArray(days)
        val events = usm.queryEvents(first.atStartOfDay(zone).toInstant().toEpochMilli(), System.currentTimeMillis())
        val e = android.app.usage.UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType == android.app.usage.UsageEvents.Event.KEYGUARD_HIDDEN) {
                val d = java.time.Instant.ofEpochMilli(e.timeStamp).atZone(zone).toLocalDate()
                val idx = java.time.temporal.ChronoUnit.DAYS.between(first, d).toInt()
                if (idx in 0 until days) counts[idx]++
            }
        }
        return (0 until days).map { first.plusDays(it.toLong()) to counts[it] }
    }

    /** Total foreground minutes per day for the last [days] days, oldest first. */
    fun dailyMinutes(context: Context, days: Int = 7): List<Pair<java.time.LocalDate, Int>> {
        if (!hasUsagePermission(context)) return emptyList()
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val zone = java.time.ZoneId.systemDefault()
        val today = java.time.LocalDate.now()
        return (days - 1 downTo 0).map { back ->
            val day = today.minusDays(back.toLong())
            val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
            val end = if (back == 0) System.currentTimeMillis() else day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val total = usm.queryAndAggregateUsageStats(start, end).values
                .filter { it.packageName != context.packageName }
                .sumOf { it.totalTimeInForeground }
            day to (total / 60_000L).toInt()
        }
    }

    fun readTodayUsage(context: Context): List<AppUsageRow> {
        if (!hasUsagePermission(context)) return emptyList()
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val stats = usm.queryUsageStats(
            UsageStatsManager.INTERVAL_DAILY,
            cal.timeInMillis,
            System.currentTimeMillis(),
        ) ?: return emptyList()

        val pm = context.packageManager
        return stats
            .groupBy { it.packageName }
            .mapValues { (_, list) -> list.sumOf { it.totalTimeInForeground } }
            .filterValues { it >= 60_000L }
            .map { (pkg, ms) ->
                val label = runCatching {
                    val info = pm.getApplicationInfo(pkg, 0)
                    pm.getApplicationLabel(info).toString()
                }.getOrDefault(pkg.substringAfterLast('.'))
                AppUsageRow(
                    packageName = pkg,
                    label = label,
                    minutesToday = (ms / 60_000L).toInt(),
                    isEssential = pkg in neverBlockedPackages,
                    isDistraction = pkg in distractionPackages,
                )
            }
            .sortedByDescending { it.minutesToday }
            .take(12)
    }
}
