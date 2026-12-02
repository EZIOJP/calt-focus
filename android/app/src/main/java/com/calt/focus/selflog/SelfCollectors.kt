package com.calt.focus.selflog

import android.Manifest
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.LocationManager
import android.os.Build
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import java.time.LocalDate
import java.util.Calendar

/** Reads only when you ask. Nothing here runs in the background. */
object SelfCollectors {
    fun has(ctx: Context, perm: String): Boolean =
        ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED

    private fun startOfToday(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun now(): Long = System.currentTimeMillis()

    fun unlocksToday(ctx: Context): SelfEntry? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val events = usm.queryEvents(startOfToday(), now())
        val e = UsageEvents.Event()
        var count = 0
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType == UsageEvents.Event.KEYGUARD_HIDDEN) count++
        }
        return SelfEntry(SelfLogStore.newId(), SelfSource.UNLOCKS.key, now(), "$count unlocks today")
    }

    @Suppress("DEPRECATION")
    fun appFlowToday(ctx: Context): SelfEntry? {
        val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val events = usm.queryEvents(startOfToday(), now())
        val e = UsageEvents.Event()
        var last: String? = null
        var switches = 0
        val pairs = HashMap<String, Int>()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                val pkg = e.packageName ?: continue
                if (pkg != last) {
                    switches++
                    val prev = last
                    if (prev != null) {
                        val key = "$prev -> $pkg"
                        pairs[key] = (pairs[key] ?: 0) + 1
                    }
                    last = pkg
                }
            }
        }
        val top = pairs.entries
            .sortedByDescending { it.value }
            .take(10)
            .joinToString("\n") { "${it.key} x${it.value}" }
        return SelfEntry(SelfLogStore.newId(), SelfSource.APPFLOW.key, now(), "$switches app switches today", top)
    }

    fun readSteps(ctx: Context, onResult: (Float?) -> Unit) {
        if (Build.VERSION.SDK_INT >= 29 && !has(ctx, Manifest.permission.ACTIVITY_RECOGNITION)) {
            onResult(null)
            return
        }
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val stepSensor = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        if (stepSensor == null) {
            onResult(null)
            return
        }
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                sm.unregisterListener(this)
                onResult(event.values[0])
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        sm.registerListener(listener, stepSensor, SensorManager.SENSOR_DELAY_NORMAL)
    }

    /** The step counter is a running total since boot. The first reading each day is the baseline. */
    fun stepsEntry(ctx: Context, total: Float): SelfEntry {
        val day = LocalDate.now().toString()
        val prefs = ctx.getSharedPreferences("calt_selflog", Context.MODE_PRIVATE)
        val key = "steps_base_$day"
        val base = if (prefs.contains(key)) {
            prefs.getFloat(key, total)
        } else {
            prefs.edit().putFloat(key, total).apply()
            total
        }
        val today = (total - base).toInt().coerceAtLeast(0)
        return SelfEntry(
            SelfLogStore.newId(),
            SelfSource.STEPS.key,
            now(),
            "$today steps today",
            "Counted from your first reading on $day",
        )
    }

    fun calendarToday(ctx: Context): List<SelfEntry> {
        if (!has(ctx, Manifest.permission.READ_CALENDAR)) return emptyList()
        val start = startOfToday()
        val end = start + 24L * 60 * 60 * 1000
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath(start.toString())
            .appendPath(end.toString())
            .build()
        val out = mutableListOf<SelfEntry>()
        ctx.contentResolver.query(
            uri,
            arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN),
            null,
            null,
            "begin ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                out += SelfEntry(
                    SelfLogStore.newId(),
                    SelfSource.CALENDAR.key,
                    c.getLong(1),
                    c.getString(0) ?: "Event",
                )
            }
        }
        return out
    }

    @Suppress("MissingPermission")
    fun currentPlace(ctx: Context): Pair<Double, Double>? {
        if (!has(ctx, Manifest.permission.ACCESS_FINE_LOCATION) &&
            !has(ctx, Manifest.permission.ACCESS_COARSE_LOCATION)
        ) {
            return null
        }
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val loc = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .mapNotNull { provider -> runCatching { lm.getLastKnownLocation(provider) }.getOrNull() }
            .maxByOrNull { it.time }
            ?: return null
        return Pair(loc.latitude, loc.longitude)
    }
}
