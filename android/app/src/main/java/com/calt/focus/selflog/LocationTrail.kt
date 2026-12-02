package com.calt.focus.selflog

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import com.calt.focus.system.DeviceBox
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class TrailPoint(val at: Long, val lat: Double, val lon: Double, val accuracyM: Float)

/** A run of consecutive points within [LocationTrail.STAY_RADIUS_M] of each other. */
data class TrailStay(
    val start: Long,
    val end: Long,
    val lat: Double,
    val lon: Double,
    val points: Int,
    val place: String?,
)

/** Automatic location trail: one fix about every 15 minutes, kept on this phone only. */
object LocationTrail {
    private const val PREF = "calt_trail"
    private const val FILE = "trail.box"
    private const val MAX_POINTS = 3000
    private const val INTERVAL_MS = 15 * 60 * 1000L
    const val STAY_RADIUS_M = 150.0

    fun isOn(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean("on", false)

    fun setOn(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean("on", on).apply()
        if (on) schedule(ctx) else cancel(ctx)
    }

    fun hasForeground(ctx: Context): Boolean =
        SelfCollectors.has(ctx, Manifest.permission.ACCESS_FINE_LOCATION) ||
            SelfCollectors.has(ctx, Manifest.permission.ACCESS_COARSE_LOCATION)

    fun hasBackground(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            SelfCollectors.has(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION)

    private fun alarmIntent(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx,
        7301,
        Intent(ctx, LocationTrailReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.setInexactRepeating(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + 60_000L,
            INTERVAL_MS,
            alarmIntent(ctx),
        )
    }

    fun cancel(ctx: Context) {
        (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(alarmIntent(ctx))
    }

    private fun file(ctx: Context) = File(ctx.filesDir, FILE)

    fun load(ctx: Context): List<TrailPoint> {
        val raw = DeviceBox.read(file(ctx)) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                TrailPoint(o.optLong("t"), o.optDouble("a"), o.optDouble("o"), o.optDouble("r", 0.0).toFloat())
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun append(ctx: Context, p: TrailPoint) {
        val items = (load(ctx) + p).takeLast(MAX_POINTS)
        val arr = JSONArray()
        items.forEach {
            arr.put(JSONObject().put("t", it.at).put("a", it.lat).put("o", it.lon).put("r", it.accuracyM.toDouble()))
        }
        DeviceBox.write(file(ctx), arr.toString())
    }

    fun clear(ctx: Context) {
        file(ctx).delete()
    }

    fun exportCsv(ctx: Context): String = buildString {
        appendLine("time_ms,lat,lon,accuracy_m")
        load(ctx).forEach { appendLine("${it.at},${it.lat},${it.lon},${it.accuracyM}") }
    }

    /** Takes a fresh fix (falls back to last known) and stores it. Call off the main thread. */
    fun captureNow(ctx: Context, timeoutSec: Long = 25): TrailPoint? {
        if (!hasForeground(ctx)) return null
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val fresh: Location? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val provider = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) -> LocationManager.FUSED_PROVIDER
                lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                else -> LocationManager.GPS_PROVIDER
            }
            val latch = java.util.concurrent.CountDownLatch(1)
            var got: Location? = null
            val exec = Executors.newSingleThreadExecutor()
            val cancel = CancellationSignal()
            runCatching {
                lm.getCurrentLocation(provider, cancel, exec) { loc ->
                    got = loc
                    latch.countDown()
                }
                latch.await(timeoutSec, TimeUnit.SECONDS)
            }
            cancel.cancel()
            exec.shutdown()
            got
        } else {
            null
        }
        val loc = fresh ?: listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
            ?: return null
        val point = TrailPoint(System.currentTimeMillis(), loc.latitude, loc.longitude, loc.accuracy)
        append(ctx, point)
        return point
    }

    fun distanceM(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(bLat - aLat)
        val dLon = Math.toRadians(bLon - aLon)
        val h = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(aLat)) * cos(Math.toRadians(bLat)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * r * atan2(sqrt(h), sqrt(1 - h))
    }

    /** Named places come from the Self log "Named places" entries (lat/lon in extra). */
    fun namedPlaces(ctx: Context): List<Triple<String, Double, Double>> =
        SelfLogStore.load(ctx).filter { it.source == SelfSource.PLACES.key }.mapNotNull { e ->
            val lat = e.extra["lat"]?.toDoubleOrNull() ?: return@mapNotNull null
            val lon = e.extra["lon"]?.toDoubleOrNull() ?: return@mapNotNull null
            Triple(e.title, lat, lon)
        }

    fun stays(points: List<TrailPoint>, named: List<Triple<String, Double, Double>>): List<TrailStay> {
        val out = mutableListOf<TrailStay>()
        var group = mutableListOf<TrailPoint>()
        fun flush() {
            if (group.isEmpty()) return
            val lat = group.map { it.lat }.average()
            val lon = group.map { it.lon }.average()
            val place = named
                .map { it to distanceM(lat, lon, it.second, it.third) }
                .filter { it.second <= 250.0 }
                .minByOrNull { it.second }
                ?.first?.first
            out += TrailStay(group.first().at, group.last().at, lat, lon, group.size, place)
            group = mutableListOf()
        }
        points.sortedBy { it.at }.forEach { p ->
            val anchor = group.firstOrNull()
            if (anchor != null && distanceM(anchor.lat, anchor.lon, p.lat, p.lon) > STAY_RADIUS_M) flush()
            group += p
        }
        flush()
        return out
    }
}

class LocationTrailReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (!LocationTrail.isOn(context)) return
        val pending = goAsync()
        Thread {
            try {
                LocationTrail.captureNow(context.applicationContext, timeoutSec = 20)
            } finally {
                pending.finish()
            }
        }.start()
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED) {
            if (LocationTrail.isOn(context)) LocationTrail.schedule(context)
            com.calt.focus.capture.GmailReceipts.ensureScheduled(context)
        }
    }
}
