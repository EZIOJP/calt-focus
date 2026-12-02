package com.calt.focus.capture

import android.content.Context
import android.content.Intent
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.calt.focus.data.LifeDay
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class WorkoutEntry(
    val title: String,
    val dateLabel: String,
    val durationMin: Int,
)

data class SleepBreakdown(
    val totalMin: Int = 0,
    val deepMin: Int = 0,
    val lightMin: Int = 0,
    val remMin: Int = 0,
    val awakeMin: Int = 0,
    val fellAsleep: String = "",
    val wokeUp: String = "",
    val dateLabel: String = "",
)

data class HealthSnapshot(
    val days: List<LifeDay> = emptyList(),
    val latestHrBpm: Int? = null,
    val restingHrBpm: Int? = null,
    val hrvMs: Int? = null,
    val spo2Pct: Int? = null,
    val stressScore: Int? = null,
    val readinessScore: Int? = null,
    val paiScore: Int? = null,
    val sleepScore: Int? = null,
    val caloriesToday: Int = 0,
    val todaySteps: Int = 0,
    val recentHrSeries: List<Int> = emptyList(),
    val latestSleep: SleepBreakdown? = null,
    val workouts: List<WorkoutEntry> = emptyList(),
    val grantedPermissions: Int = 0,
    val totalPermissions: Int = HealthConnectSync.permissions.size,
    val status: String = "",
)

/**
 * Direct on-device Zepp → Android Health Connect → CALT Focus sync.
 * Reads Sleep (with Deep/Light/REM/Awake stages), Steps, Heart Rate curve, Resting HR,
 * HRV (RMSSD), SpO2, Workouts, and Calories burned.
 */
object HealthConnectSync {
    val permissions: Set<String> = setOf(
        HealthPermission.getReadPermission(SleepSessionRecord::class),
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(HeartRateRecord::class),
        HealthPermission.getReadPermission(RestingHeartRateRecord::class),
        HealthPermission.getReadPermission(HeartRateVariabilityRmssdRecord::class),
        HealthPermission.getReadPermission(OxygenSaturationRecord::class),
        HealthPermission.getReadPermission(ExerciseSessionRecord::class),
        HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class),
    )

    private val shortFmt = DateTimeFormatter.ofPattern("MM-dd")
    private val clockFmt = DateTimeFormatter.ofPattern("hh:mm a", Locale.US)
    private val dayLabelFmt = DateTimeFormatter.ofPattern("dd MMM", Locale.US)

    fun isAvailable(context: Context): Boolean =
        runCatching {
            HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE
        }.getOrDefault(false)

    suspend fun hasPermissions(context: Context): Boolean {
        if (!isAvailable(context)) return false
        return runCatching {
            val client = HealthConnectClient.getOrCreate(context)
            val granted = client.permissionController.getGrantedPermissions()
            // Allow partial grants (e.g., if user granted Sleep + Steps + HR first)
            granted.any { it in permissions }
        }.getOrDefault(false)
    }

    suspend fun hasAllPermissions(context: Context): Boolean {
        if (!isAvailable(context)) return false
        return runCatching {
            val client = HealthConnectClient.getOrCreate(context)
            client.permissionController.getGrantedPermissions().containsAll(permissions)
        }.getOrDefault(false)
    }

    fun openHealthConnectSettings(context: Context) {
        val intent = Intent("androidx.health.ACTION_HEALTH_CONNECT_SETTINGS").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    suspend fun readLast7Days(context: Context): HealthSnapshot {
        if (!isAvailable(context)) {
            return HealthSnapshot(status = "Health Connect not available on this device")
        }
        if (!hasPermissions(context)) {
            return HealthSnapshot(status = "Tap to grant Health Connect access for Zepp data")
        }
        return runCatching {
            val client = HealthConnectClient.getOrCreate(context)
            val granted = client.permissionController.getGrantedPermissions()
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            val startOfWindow = today.minusDays(6).atStartOfDay(zone).toInstant()
            val startOfMonth = today.minusDays(30).atStartOfDay(zone).toInstant()
            val startOfToday = today.atStartOfDay(zone).toInstant()
            val now = Instant.now()

            // 1. Sleep sessions + stage breakdown
            val sleepHoursByDate = mutableMapOf<LocalDate, Float>()
            var latestSleep: SleepBreakdown? = null
            if (HealthPermission.getReadPermission(SleepSessionRecord::class) in granted) {
                val sleepResp = runCatching {
                    client.readRecords(
                        ReadRecordsRequest(
                            recordType = SleepSessionRecord::class,
                            timeRangeFilter = TimeRangeFilter.between(startOfWindow.minusSeconds(12 * 3600), now),
                        ),
                    )
                }.getOrNull()
                val sessions = sleepResp?.records.orEmpty().sortedBy { it.startTime }
                // Merge overlapping intervals per wake-date so duplicate sleep writes never double-count.
                val intervalsByDate = mutableMapOf<LocalDate, MutableList<Pair<Instant, Instant>>>()
                sessions.forEach { rec ->
                    val wakeDate = rec.endTime.atZone(zone).toLocalDate()
                    if (!wakeDate.isBefore(today.minusDays(6)) && !wakeDate.isAfter(today)) {
                        val mins = Duration.between(rec.startTime, rec.endTime).toMinutes().toInt()
                        if (mins in 15..1080) {
                            intervalsByDate.getOrPut(wakeDate) { mutableListOf() }
                                .add(rec.startTime to rec.endTime)
                        }
                    }
                }
                intervalsByDate.forEach { (wakeDate, raw) ->
                    val sorted = raw.sortedBy { it.first }
                    val merged = mutableListOf<Pair<Instant, Instant>>()
                    for ((s, e) in sorted) {
                        val last = merged.lastOrNull()
                        if (last != null && !s.isAfter(last.second)) {
                            merged[merged.lastIndex] = last.first to maxOf(last.second, e)
                        } else {
                            merged.add(s to e)
                        }
                    }
                    val totalMins = merged.sumOf { Duration.between(it.first, it.second).toMinutes() }
                    sleepHoursByDate[wakeDate] = (totalMins / 60f)
                }
                sessions.maxByOrNull { it.endTime }?.let { rec ->
                    val totalMin = Duration.between(rec.startTime, rec.endTime).toMinutes().toInt().coerceAtLeast(0)
                    var deep = 0
                    var light = 0
                    var rem = 0
                    var awake = 0
                    rec.stages.forEach { st ->
                        val m = Duration.between(st.startTime, st.endTime).toMinutes().toInt().coerceAtLeast(0)
                        when (st.stage) {
                            SleepSessionRecord.STAGE_TYPE_DEEP -> deep += m
                            SleepSessionRecord.STAGE_TYPE_LIGHT,
                            SleepSessionRecord.STAGE_TYPE_SLEEPING -> light += m
                            SleepSessionRecord.STAGE_TYPE_REM -> rem += m
                            SleepSessionRecord.STAGE_TYPE_AWAKE,
                            SleepSessionRecord.STAGE_TYPE_OUT_OF_BED -> awake += m
                        }
                    }
                    latestSleep = SleepBreakdown(
                        totalMin = totalMin,
                        deepMin = deep,
                        lightMin = light,
                        remMin = rem,
                        awakeMin = awake,
                        fellAsleep = rec.startTime.atZone(zone).format(clockFmt),
                        wokeUp = rec.endTime.atZone(zone).format(clockFmt),
                        dateLabel = rec.endTime.atZone(zone).toLocalDate().format(dayLabelFmt),
                    )
                }
            }

            // 2. Steps (deduplicated per day via Health Connect aggregate API)
            val stepsByDate = mutableMapOf<LocalDate, Int>()
            if (HealthPermission.getReadPermission(StepsRecord::class) in granted) {
                for (offset in 6 downTo 0) {
                    val d = today.minusDays(offset.toLong())
                    val dayStart = d.atStartOfDay(zone).toInstant()
                    val dayEnd = if (d == today) now else d.plusDays(1).atStartOfDay(zone).toInstant()
                    if (dayEnd.isAfter(dayStart)) {
                        val agg = runCatching {
                            client.aggregate(
                                AggregateRequest(
                                    metrics = setOf(StepsRecord.COUNT_TOTAL),
                                    timeRangeFilter = TimeRangeFilter.between(dayStart, dayEnd),
                                ),
                            )
                        }.getOrNull()
                        val total = agg?.get(StepsRecord.COUNT_TOTAL)?.toInt() ?: 0
                        if (total > 0) stepsByDate[d] = total
                    }
                }
            }

            // 3. Recent Heart Rate curve (last 6 hours) + latest reading
            var latestHr: Int? = null
            var hrSeries: List<Int> = emptyList()
            if (HealthPermission.getReadPermission(HeartRateRecord::class) in granted) {
                val hrResp = runCatching {
                    client.readRecords(
                        ReadRecordsRequest(
                            recordType = HeartRateRecord::class,
                            timeRangeFilter = TimeRangeFilter.between(now.minusSeconds(24 * 3600), now),
                        ),
                    )
                }.getOrNull()
                val allSamples = hrResp?.records.orEmpty()
                    .flatMap { it.samples }
                    .sortedBy { it.time }
                latestHr = allSamples.lastOrNull()?.beatsPerMinute?.toInt()
                val recent = allSamples.takeLast(48)
                hrSeries = recent.map { it.beatsPerMinute.toInt() }
            }

            // 4. Resting Heart Rate (last 30 days, latest)
            var restingHr: Int? = null
            if (HealthPermission.getReadPermission(RestingHeartRateRecord::class) in granted) {
                val rhrResp = runCatching {
                    client.readRecords(
                        ReadRecordsRequest(
                            recordType = RestingHeartRateRecord::class,
                            timeRangeFilter = TimeRangeFilter.between(startOfMonth, now),
                        ),
                    )
                }.getOrNull()
                restingHr = rhrResp?.records.orEmpty()
                    .maxByOrNull { it.time }
                    ?.beatsPerMinute
                    ?.toInt()
            }

            // 5. HRV (RMSSD ms, last 30 days, latest)
            var hrvMs: Int? = null
            if (HealthPermission.getReadPermission(HeartRateVariabilityRmssdRecord::class) in granted) {
                val hrvResp = runCatching {
                    client.readRecords(
                        ReadRecordsRequest(
                            recordType = HeartRateVariabilityRmssdRecord::class,
                            timeRangeFilter = TimeRangeFilter.between(startOfMonth, now),
                        ),
                    )
                }.getOrNull()
                hrvMs = hrvResp?.records.orEmpty()
                    .maxByOrNull { it.time }
                    ?.heartRateVariabilityMillis
                    ?.toInt()
            }

            // 6. SpO2 (%, last 30 days, latest)
            var spo2Pct: Int? = null
            if (HealthPermission.getReadPermission(OxygenSaturationRecord::class) in granted) {
                val spo2Resp = runCatching {
                    client.readRecords(
                        ReadRecordsRequest(
                            recordType = OxygenSaturationRecord::class,
                            timeRangeFilter = TimeRangeFilter.between(startOfMonth, now),
                        ),
                    )
                }.getOrNull()
                spo2Pct = spo2Resp?.records.orEmpty()
                    .maxByOrNull { it.time }
                    ?.percentage
                    ?.value
                    ?.toInt()
            }

            // 7. Workouts (last 30 days, latest 6)
            val workouts = mutableListOf<WorkoutEntry>()
            if (HealthPermission.getReadPermission(ExerciseSessionRecord::class) in granted) {
                val exResp = runCatching {
                    client.readRecords(
                        ReadRecordsRequest(
                            recordType = ExerciseSessionRecord::class,
                            timeRangeFilter = TimeRangeFilter.between(startOfMonth, now),
                        ),
                    )
                }.getOrNull()
                exResp?.records.orEmpty()
                    .sortedByDescending { it.startTime }
                    .take(6)
                    .forEach { rec ->
                        val mins = Duration.between(rec.startTime, rec.endTime).toMinutes().toInt().coerceAtLeast(1)
                        val label = rec.title?.takeIf { it.isNotBlank() } ?: exerciseTypeLabel(rec.exerciseType)
                        workouts += WorkoutEntry(
                            title = label,
                            dateLabel = rec.startTime.atZone(zone).toLocalDate().format(dayLabelFmt),
                            durationMin = mins,
                        )
                    }
            }

            // 8. Total Calories Burned today (deduplicated via Health Connect aggregate API)
            var kcalToday = 0
            if (HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class) in granted) {
                val calAgg = runCatching {
                    client.aggregate(
                        AggregateRequest(
                            metrics = setOf(TotalCaloriesBurnedRecord.ENERGY_TOTAL),
                            timeRangeFilter = TimeRangeFilter.between(startOfToday, now),
                        ),
                    )
                }.getOrNull()
                kcalToday = calAgg?.get(TotalCaloriesBurnedRecord.ENERGY_TOTAL)?.inKilocalories?.toInt() ?: 0
            }

            val days = (6 downTo 0).mapNotNull { offset ->
                val d = today.minusDays(offset.toLong())
                val sleep = sleepHoursByDate[d] ?: 0f
                val steps = stepsByDate[d] ?: 0
                if (sleep <= 0f && steps <= 0) null
                else LifeDay(
                    date = d.format(shortFmt),
                    sleepHours = sleep,
                    studyMinutes = 0,
                    steps = steps,
                    screenHours = 0f,
                    mealsCount = 0,
                    source = "health_connect",
                )
            }

            val grantedCount = permissions.count { it in granted }
            val todaySteps = stepsByDate[today] ?: 0
            val todaySleep = sleepHoursByDate[today] ?: 0f
            val metricsPart = buildList {
                if (restingHr != null) add("RHR $restingHr")
                if (hrvMs != null) add("HRV ${hrvMs}ms")
                if (spo2Pct != null) add("SpO2 $spo2Pct%")
                if (todaySleep > 0f) add(String.format(Locale.US, "%.1fh sleep", todaySleep))
                if (todaySteps > 0) add("$todaySteps steps")
                if (latestHr != null && restingHr == null) add("$latestHr bpm")
            }.joinToString(" · ")
            val summary = if (metricsPart.isNotBlank()) {
                "Read-only ($grantedCount/${permissions.size}) · $metricsPart"
            } else {
                "Read-only ($grantedCount/${permissions.size}) — waiting for Zepp data"
            }

            HealthSnapshot(
                days = days,
                latestHrBpm = latestHr,
                restingHrBpm = restingHr,
                hrvMs = hrvMs,
                spo2Pct = spo2Pct,
                caloriesToday = kcalToday,
                todaySteps = todaySteps,
                recentHrSeries = hrSeries,
                latestSleep = latestSleep,
                workouts = workouts,
                grantedPermissions = grantedCount,
                totalPermissions = permissions.size,
                status = summary,
            )
        }.getOrElse { e ->
            HealthSnapshot(status = "Health Connect error: ${e.localizedMessage ?: "failed"}")
        }
    }

    private fun exerciseTypeLabel(type: Int): String = when (type) {
        ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> "Walking"
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL -> "Running"
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING,
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY -> "Cycling"
        ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
        ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING -> "Strength"
        ExerciseSessionRecord.EXERCISE_TYPE_YOGA -> "Yoga"
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL,
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER -> "Swimming"
        ExerciseSessionRecord.EXERCISE_TYPE_BADMINTON -> "Badminton"
        ExerciseSessionRecord.EXERCISE_TYPE_HIKING -> "Hiking"
        else -> "Workout"
    }
}
