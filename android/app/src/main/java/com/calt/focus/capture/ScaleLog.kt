package com.calt.focus.capture

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

data class WeightReading(
    val id: String,
    val measuredAt: Instant,
    val kilograms: Double?,
    val source: String,
    val metrics: Map<String, Double> = emptyMap(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("measured_at", measuredAt.toString())
        .put("kilograms", kilograms ?: JSONObject.NULL)
        .put("source", source)
        .put("metrics", JSONObject(metrics))
}

/** Stores weight locally before the user chooses to sync with their PC. */
object ScaleLog {
    val weightPermission: String = HealthPermission.getReadPermission(WeightRecord::class)

    private fun prefs(context: Context) = context.getSharedPreferences("scale_log", Context.MODE_PRIVATE)

    fun read(context: Context): List<WeightReading> {
        val saved = JSONArray(prefs(context).getString("readings", "[]") ?: "[]")
        return List(saved.length()) { index ->
            val row = saved.getJSONObject(index)
            WeightReading(
                row.getString("id"),
                Instant.parse(row.getString("measured_at")),
                row.optDouble("kilograms").takeIf { it.isFinite() },
                row.getString("source"),
                row.optJSONObject("metrics")?.let { values ->
                    values.keys().asSequence().mapNotNull { key ->
                        values.optDouble(key).takeIf { it.isFinite() }?.let { key to it }
                    }.toMap()
                }.orEmpty(),
            )
        }
    }

    @Synchronized
    fun store(context: Context, readings: List<WeightReading>): List<WeightReading> {
        val merged = (read(context) + readings).associateBy { it.id }.values
            .sortedByDescending { it.measuredAt }
        val json = JSONArray(merged.map { it.toJson() })
        check(prefs(context).edit().putString("readings", json.toString()).commit()) {
            "Could not save the weight log on this phone."
        }
        return merged
    }

    fun manual(kilograms: Double): WeightReading {
        require(kilograms in 0.01..1000.0) { "Enter a positive weight in kilograms." }
        return WeightReading(UUID.randomUUID().toString(), Instant.now(), kilograms, "manual")
    }

    suspend fun importHealthConnect(context: Context): List<WeightReading> {
        val client = HealthConnectClient.getOrCreate(context)
        check(weightPermission in client.permissionController.getGrantedPermissions()) {
            "Allow read access to weight in Health Connect."
        }
        val now = Instant.now()
        val records = client.readRecords(
            ReadRecordsRequest(
                WeightRecord::class,
                timeRangeFilter = TimeRangeFilter.between(now.minus(30, ChronoUnit.DAYS), now),
                ascendingOrder = false,
                pageSize = 100,
            ),
        ).records
        return records.mapNotNull { record ->
            val kg = record.weight.inKilograms
            if (kg !in 0.01..1000.0) return@mapNotNull null
            val key = record.metadata.dataOrigin.packageName + ":" + record.metadata.id
            WeightReading(
                UUID.nameUUIDFromBytes(key.toByteArray(Charsets.UTF_8)).toString(),
                record.time,
                kg,
                "health_connect",
            )
        }
    }
}
