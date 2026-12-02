package com.calt.focus.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import java.time.LocalDate
import java.time.ZoneId

data class DeviceEvent(
    val id: Long,
    val title: String,
    val beginMs: Long,
    val endMs: Long,
    val allDay: Boolean,
    val color: Int,
    val location: String,
)

/** Read-only access to the phone's calendars (Google Calendar accounts sync into this provider). */
object DeviceCalendar {
    fun hasPermission(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun eventsBetween(ctx: Context, from: LocalDate, toExclusive: LocalDate): List<DeviceEvent> {
        if (!hasPermission(ctx)) return emptyList()
        val zone = ZoneId.systemDefault()
        // All-day instances are stored in UTC, so widen the window by a day on each side.
        val start = from.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = toExclusive.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, start)
            ContentUris.appendId(it, end)
        }.build()
        val cols = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.DISPLAY_COLOR,
            CalendarContract.Instances.EVENT_LOCATION,
        )
        val out = mutableListOf<DeviceEvent>()
        runCatching {
            ctx.contentResolver.query(uri, cols, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
                while (c.moveToNext()) {
                    out += DeviceEvent(
                        id = c.getLong(0),
                        title = c.getString(1)?.ifBlank { null } ?: "(No title)",
                        beginMs = c.getLong(2),
                        endMs = c.getLong(3),
                        allDay = c.getInt(4) == 1,
                        color = c.getInt(5),
                        location = c.getString(6).orEmpty(),
                    )
                }
            }
        }
        return out
    }
}
