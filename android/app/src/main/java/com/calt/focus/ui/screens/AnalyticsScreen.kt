package com.calt.focus.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calt.focus.capture.SpendLedger
import com.calt.focus.selflog.LocationTrail
import com.calt.focus.selflog.SelfLogStore
import com.calt.focus.selflog.SelfSource
import com.calt.focus.system.ScreenTimeTracker
import com.calt.focus.ui.CaltUiState
import com.calt.focus.ui.theme.FocusLine
import com.calt.focus.ui.theme.FocusTeal
import com.calt.focus.ui.theme.LimeAccent
import com.calt.focus.ui.theme.MutedText
import com.calt.focus.ui.theme.PaperNote
import com.calt.focus.ui.theme.SurfaceCard
import com.calt.focus.ui.theme.SurfaceElevated
import com.calt.focus.ui.theme.WarmSand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

private enum class AnalyticsTab(val label: String) {
    OVERVIEW("Overview"),
    SCREEN("Screen"),
    LIFE("Life & Hub"),
}

private data class LocalStats(
    val screen: List<Pair<LocalDate, Int>> = emptyList(),
    val unlocks: List<Pair<LocalDate, Int>> = emptyList(),
    val checkins: Int = 0,
    val avgEnergy: Float? = null,
    val stopsToday: Int = 0,
    val loaded: Boolean = false,
)

private fun dayLabel(d: LocalDate, today: LocalDate): String =
    if (d == today) "Today" else d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()).take(2)

@Composable
fun AnalyticsScreen(
    state: CaltUiState,
    contentPadding: PaddingValues,
) {
    val ctx = LocalContext.current
    val today = LocalDate.now()
    val zone = ZoneId.systemDefault()
    var activeTab by remember { mutableStateOf(AnalyticsTab.OVERVIEW) }

    val stats by produceState(LocalStats(), state.hasUsagePermission) {
        value = withContext(Dispatchers.IO) {
            val since = today.minusDays(6)
            val self = SelfLogStore.load(ctx).filter { it.source == SelfSource.CHECKIN.key }
            val week = self.filter { !Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate().isBefore(since) }
            val energies = week.mapNotNull { it.extra["energy"]?.toIntOrNull() }
            val midnight = today.atStartOfDay(zone).toInstant().toEpochMilli()
            val stops = LocationTrail.stays(
                LocationTrail.load(ctx).filter { it.at >= midnight },
                emptyList(),
            ).size
            LocalStats(
                screen = ScreenTimeTracker.dailyMinutes(ctx, 7),
                unlocks = ScreenTimeTracker.dailyUnlocks(ctx, 7),
                checkins = week.count { !it.extra.containsKey("swap") },
                avgEnergy = energies.takeIf { it.isNotEmpty() }?.average()?.toFloat(),
                stopsToday = stops,
                loaded = true,
            )
        }
    }

    val spend7 = remember(state.timelineEvents) {
        val items = SpendLedger.items(state.timelineEvents).filterNot { it.excluded }
        (6 downTo 0).map { back ->
            val d = today.minusDays(back.toLong())
            d to items.filter { it.day == d }.sumOf { it.amount }.toFloat()
        }
    }
    val thisWeekSpend = remember(state.timelineEvents) {
        SpendLedger.total(state.timelineEvents, today.minusDays(6), today)
    }
    val prevWeekSpend = remember(state.timelineEvents) {
        SpendLedger.total(state.timelineEvents, today.minusDays(13), today.minusDays(7))
    }
    val monthSpend = remember(state.timelineEvents) {
        SpendLedger.total(state.timelineEvents, today.withDayOfMonth(1), today)
    }
    val topCats = remember(state.timelineEvents) {
        SpendLedger.items(state.timelineEvents)
            .filter { !it.excluded && !it.day.isBefore(today.minusDays(6)) }
            .groupBy { it.category }
            .mapValues { (_, v) -> v.sumOf { it.amount } }
            .toList()
            .sortedByDescending { it.second }
            .take(3)
    }

    val kcal = state.meals.sumOf { it.kcal }
    val protein = state.meals.sumOf { it.proteinG.toDouble() }.toInt()
    val avgScreen = stats.screen.takeIf { it.isNotEmpty() }?.map { it.second }?.average()?.toInt()
    val unlocksToday = stats.unlocks.lastOrNull()?.second

    val diffPct = if (prevWeekSpend > 0) ((thisWeekSpend - prevWeekSpend) / prevWeekSpend * 100).toInt() else 0
    val diffBadge = when {
        prevWeekSpend <= 0 -> "New week"
        diffPct > 0 -> "+$diffPct% vs prev"
        diffPct < 0 -> "$diffPct% vs prev"
        else -> "Same as prev"
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = contentPadding.calculateTopPadding()),
        contentPadding = PaddingValues(
            start = 14.dp,
            end = 14.dp,
            top = 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 28.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Segmented Tabs (Overview | Screen | Life & Hub)
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(SurfaceCard)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AnalyticsTab.entries.forEach { tab ->
                    val selected = activeTab == tab
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) SurfaceElevated else Color.Transparent)
                            .clickable { activeTab = tab }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            tab.label,
                            color = if (selected) PaperNote else MutedText,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        )
                    }
                }
            }
        }

        when (activeTab) {
            AnalyticsTab.OVERVIEW -> {
                // Weekly Review Hero Card
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "WEEKLY REVIEW · 7 DAYS",
                                    color = MutedText,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 1.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    diffBadge,
                                    color = if (diffPct > 10) WarmSand else LimeAccent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(SurfaceElevated)
                                        .padding(horizontal = 9.dp, vertical = 4.dp),
                                )
                            }
                            Text(
                                "₹${"%,.0f".format(Locale.US, thisWeekSpend)}",
                                color = PaperNote,
                                fontSize = 32.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            if (topCats.isNotEmpty()) {
                                Text(
                                    "Top: " + topCats.joinToString(" · ") { (c, amt) -> "${c.label} ₹${"%,.0f".format(Locale.US, amt)}" },
                                    color = MutedText,
                                    fontSize = 12.sp,
                                    maxLines = 2,
                                )
                            }
                            val screenHist = state.screenSummary?.history.orEmpty()
                            if (screenHist.isNotEmpty()) {
                                val avgH = screenHist.takeLast(7).map { it.pcHours + it.phoneHours }.average()
                                Text(
                                    "Avg combined screen: ${"%.1f".format(Locale.US, avgH)}h / day",
                                    color = LimeAccent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }

                // 2x2 Snapshot Grid
                item {
                    val budgetCap = state.monthlyBudget.totalInr
                    val budgetText = if (budgetCap > 0) {
                        val pct = ((monthSpend / budgetCap) * 100).toInt()
                        "$pct% used"
                    } else {
                        "₹${"%,.0f".format(Locale.US, monthSpend)}"
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetricTile(
                                label = "SCREEN / DAY",
                                value = avgScreen?.let { "${it / 60}h ${it % 60}m" } ?: "—",
                                sub = if (unlocksToday != null) "$unlocksToday unlocks today" else "7-day average",
                                modifier = Modifier.weight(1f),
                                onClick = { activeTab = AnalyticsTab.SCREEN },
                            )
                            MetricTile(
                                label = if (budgetCap > 0) "MONTH BUDGET" else "MONTH SPEND",
                                value = budgetText,
                                sub = if (budgetCap > 0) "₹${"%,.0f".format(Locale.US, monthSpend)} / ₹${"%,.0f".format(Locale.US, budgetCap)}" else "This month",
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetricTile(
                                label = "FOOD TODAY",
                                value = if (kcal > 0) "$kcal kcal" else "—",
                                sub = if (kcal > 0) "${protein}g protein" else "No meals logged",
                                modifier = Modifier.weight(1f),
                            )
                            MetricTile(
                                label = "CHECK-INS · 7D",
                                value = "${stats.checkins}",
                                sub = stats.avgEnergy?.let { "Energy %.1f/5".format(it) } ?: "${stats.stopsToday} stops today",
                                modifier = Modifier.weight(1f),
                                onClick = { activeTab = AnalyticsTab.LIFE },
                            )
                        }
                    }
                }

                // Combined PC + Phone Goals Card
                state.combinedGoals?.let { g ->
                    item {
                        val focusFrac = (g.focusMinutes.toFloat() / g.focusGoalMinutes.coerceAtLeast(1)).coerceIn(0f, 1f)
                        val distFrac = (g.combinedDistractionMinutes.toFloat() / g.distractionCapMinutes.coerceAtLeast(1)).coerceIn(0f, 1f)
                        val bibleFrac = (g.bibleDone.toFloat() / g.bibleTotal.coerceAtLeast(1)).coerceIn(0f, 1f)
                        val ringColor = if (g.distractionOver) WarmSand else LimeAccent
                        AnalyticsCard("Combined PC + Phone Goals") {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.padding(bottom = 4.dp),
                            ) {
                                Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) {
                                    Canvas(Modifier.fillMaxSize()) {
                                        val stroke = Stroke(width = 4.5.dp.toPx(), cap = StrokeCap.Round)
                                        drawArc(FocusLine, -90f, 360f, false, style = stroke)
                                        drawArc(ringColor, -90f, (g.score.coerceIn(0, 100) / 100f) * 360f, false, style = stroke)
                                    }
                                    Text("${g.score}", color = PaperNote, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                }
                                Column(Modifier.weight(1f)) {
                                    Text("Score ${g.score}/100", color = PaperNote, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "Combined screen: ${g.combinedScreenMinutes / 60}h ${g.combinedScreenMinutes % 60}m (cap ${g.screenCapMinutes / 60}h)",
                                        color = MutedText,
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                            GoalProgressRow("PC Focus", "${g.focusMinutes}m / ${g.focusGoalMinutes}m", focusFrac, LimeAccent)
                            GoalProgressRow(
                                "Distraction (PC ${g.pcDistractionMinutes}m + Phone ${g.phoneDistractionMinutes}m)",
                                "${g.combinedDistractionMinutes}m / ${g.distractionCapMinutes}m",
                                distFrac,
                                if (g.distractionOver) Color(0xFFF87171) else WarmSand,
                            )
                            GoalProgressRow("Bible reading", "${g.bibleDone} / ${g.bibleTotal}", bibleFrac, Color(0xFF38BDF8))
                        }
                    }
                }

                // 7-day Spend Chart
                item {
                    AnalyticsCard("Spend · last 7 days") {
                        Bars(spend7.map { dayLabel(it.first, today) to it.second }) { v -> if (v <= 0f) "" else "₹${v.toInt()}" }
                    }
                }
            }

            AnalyticsTab.SCREEN -> {
                if (!state.hasUsagePermission) {
                    item {
                        AnalyticsCard("Screen time is off") {
                            Text(
                                "Allow Usage Access to track daily screen time, unlocks, and top apps. " +
                                    "If the switch is greyed out, open App info → ⋮ → Allow restricted settings first.",
                                color = MutedText,
                                fontSize = 12.sp,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { ScreenTimeTracker.openUsageSettings(ctx) }, modifier = Modifier.weight(1f)) {
                                    Text("Usage access", fontSize = 12.sp)
                                }
                                OutlinedButton(onClick = { ScreenTimeTracker.openAppInfo(ctx) }, modifier = Modifier.weight(1f)) {
                                    Text("App info", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                } else {
                    item {
                        AnalyticsCard("Screen time · 7 days") {
                            Bars(stats.screen.map { dayLabel(it.first, today) to it.second.toFloat() }) { v ->
                                val m = v.toInt()
                                if (m >= 60) "${m / 60}h" else "${m}m"
                            }
                        }
                    }
                    if (state.usageRows.isNotEmpty()) {
                        item {
                            AnalyticsCard("Top apps today") {
                                val top = state.usageRows.maxOf { it.minutesToday }.coerceAtLeast(1)
                                state.usageRows.take(8).forEach { row ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(vertical = 2.dp),
                                    ) {
                                        Text(
                                            row.label,
                                            color = PaperNote,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.width(116.dp),
                                        )
                                        Box(
                                            Modifier
                                                .weight(1f)
                                                .height(8.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(FocusLine),
                                        ) {
                                            Box(
                                                Modifier
                                                    .fillMaxWidth(row.minutesToday / top.toFloat())
                                                    .height(8.dp)
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(if (row.isDistraction) LimeAccent else FocusTeal),
                                            )
                                        }
                                        Text(
                                            "${row.minutesToday}m",
                                            color = MutedText,
                                            fontSize = 12.sp,
                                            modifier = Modifier.padding(start = 8.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (stats.unlocks.isNotEmpty()) {
                        item {
                            AnalyticsCard("Phone unlocks · 7 days") {
                                Bars(stats.unlocks.map { dayLabel(it.first, today) to it.second.toFloat() }) { it.toInt().toString() }
                            }
                        }
                    }
                }
            }

            AnalyticsTab.LIFE -> {
                item {
                    ZeppBodyVitalsSection(
                        snap = state.healthSnapshot,
                        hcConnected = state.hasHealthConnectAccess,
                    )
                }

                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MetricTile(
                            label = "CHECK-INS (7D)",
                            value = "${stats.checkins}",
                            sub = stats.avgEnergy?.let { "Avg energy %.1f/5".format(it) } ?: "Log in Self log",
                            modifier = Modifier.weight(1f),
                        )
                        MetricTile(
                            label = "STOPS TODAY",
                            value = if (stats.stopsToday > 0) "${stats.stopsToday}" else "—",
                            sub = "Location trail",
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                item {
                    AnalyticsCard("Sleep & study · 7 days") {
                        val days = state.lifeHistory.takeLast(7)
                        if (days.isEmpty()) {
                            Text(
                                "Connect Zepp via Health Connect in Settings or sync with PC Hub to view 7-day sleep and study logs.",
                                color = MutedText,
                                fontSize = 12.sp,
                            )
                        } else {
                            if (days.any { it.studyMinutes > 0 }) {
                                Text("Study minutes", color = MutedText, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                Bars(days.map { it.date.takeLast(5) to it.studyMinutes.toFloat() }) { "${it.toInt()}" }
                            }
                            Text("Sleep hours", color = MutedText, fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 6.dp))
                            Bars(days.map { it.date.takeLast(5) to it.sleepHours }, barColor = Color(0xFF8AB4F8)) { "%.1f".format(it) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    sub: String,
    modifier: Modifier = Modifier,
    accentColor: Color = PaperNote,
    onClick: (() -> Unit)? = null,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        shape = RoundedCornerShape(16.dp),
        modifier = if (onClick != null) modifier.clickable { onClick() } else modifier,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, color = MutedText, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
            Text(value, color = accentColor, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(sub, color = MutedText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun AnalyticsCard(title: String, content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = PaperNote, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            content()
        }
    }
}

@Composable
private fun GoalProgressRow(label: String, value: String, fraction: Float, color: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = MutedText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(value, color = PaperNote, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(FocusLine),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fraction.coerceIn(0f, 1f))
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(color),
            )
        }
    }
}

@Composable
private fun Bars(
    values: List<Pair<String, Float>>,
    barColor: Color = FocusTeal,
    format: (Float) -> String,
) {
    if (values.isEmpty()) {
        Text("No data yet", color = MutedText, fontSize = 12.sp)
        return
    }
    val peak = values.maxOf { it.second }.takeIf { it > 0f } ?: 1f
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        values.forEachIndexed { i, (label, v) ->
            Column(
                Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(format(v), color = MutedText, fontSize = 9.sp, maxLines = 1)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(86.dp * (v / peak).coerceIn(0.04f, 1f))
                        .clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp))
                        .background(if (i == values.lastIndex) LimeAccent else barColor),
                )
                Text(
                    label,
                    color = if (i == values.lastIndex) LimeAccent else MutedText,
                    fontSize = 10.sp,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ZeppBodyVitalsSection(
    snap: com.calt.focus.capture.HealthSnapshot,
    hcConnected: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = if (hcConnected) {
                "Accepting from Zepp via Health Connect (read-only · ${snap.grantedPermissions}/${snap.totalPermissions})"
            } else {
                "Health Connect not connected — grant read access in Settings to accept Zepp data"
            },
            color = if (hcConnected) LimeAccent else MutedText,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        // 2x2 Vitals grid: Resting HR, HRV, SpO2, Stress / Readiness / PAI
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricTile(
                label = "RESTING HR",
                value = snap.restingHrBpm?.let { "$it bpm" } ?: snap.latestHrBpm?.let { "$it bpm" } ?: "—",
                sub = if (snap.restingHrBpm != null && snap.latestHrBpm != null) "Latest ${snap.latestHrBpm} bpm" else "Zepp / Health Connect",
                accentColor = Color(0xFFE05263),
                modifier = Modifier.weight(1f),
            )
            MetricTile(
                label = "HRV (RMSSD)",
                value = snap.hrvMs?.let { "$it ms" } ?: "—",
                sub = if (snap.readinessScore != null) "Readiness ${snap.readinessScore}" else "Recovery",
                accentColor = Color(0xFF5B8DEF),
                modifier = Modifier.weight(1f),
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricTile(
                label = "SPO2",
                value = snap.spo2Pct?.let { "$it%" } ?: "—",
                sub = if (snap.paiScore != null) "PAI ${snap.paiScore}" else "Blood oxygen",
                accentColor = Color(0xFF34C77B),
                modifier = Modifier.weight(1f),
            )
            MetricTile(
                label = if (snap.stressScore != null) "STRESS" else "STEPS TODAY",
                value = when {
                    snap.stressScore != null -> "${snap.stressScore}"
                    snap.todaySteps > 0 -> "${snap.todaySteps}"
                    else -> "—"
                },
                sub = when {
                    snap.stressScore != null && snap.todaySteps > 0 -> "${snap.todaySteps} steps"
                    snap.caloriesToday > 0 -> "${snap.caloriesToday} kcal burned"
                    hcConnected -> "Health Connect active"
                    else -> "Enable in Settings"
                },
                accentColor = Color(0xFFF5A623),
                modifier = Modifier.weight(1f),
            )
        }

        // Recent Heart Rate Sparkline
        if (snap.recentHrSeries.size >= 3) {
            AnalyticsCard("Recent heart rate") {
                val pts = snap.recentHrSeries
                val minHr = (pts.minOrNull() ?: 50).coerceAtMost(55)
                val maxHr = (pts.maxOrNull() ?: 110).coerceAtLeast(minHr + 20)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Text(
                        "${snap.latestHrBpm ?: pts.last()} bpm",
                        color = PaperNote,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "Range ${pts.minOrNull()}–${pts.maxOrNull()} bpm",
                        color = MutedText,
                        fontSize = 11.sp,
                    )
                }
                androidx.compose.foundation.Canvas(
                    modifier = Modifier.fillMaxWidth().height(64.dp),
                ) {
                    val path = androidx.compose.ui.graphics.Path()
                    val stepX = size.width / (pts.size - 1).coerceAtLeast(1)
                    pts.forEachIndexed { i, v ->
                        val x = i * stepX
                        val norm = ((v - minHr).toFloat() / (maxHr - minHr).toFloat()).coerceIn(0f, 1f)
                        val y = size.height * (1f - norm)
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(
                        path = path,
                        color = Color(0xFFE05263),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                            width = 2.dp.toPx(),
                            cap = androidx.compose.ui.graphics.StrokeCap.Round,
                        ),
                    )
                }
            }
        }

        // Sleep Structure (Deep / Light / REM / Awake + Bed/Wake)
        snap.latestSleep?.let { sl ->
            if (sl.totalMin > 0) {
                val h = sl.totalMin / 60
                val m = sl.totalMin % 60
                AnalyticsCard("Sleep · ${sl.dateLabel}") {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${h}h ${m}m",
                            color = PaperNote,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        if (snap.sleepScore != null) {
                            Text(
                                "Score ${snap.sleepScore}",
                                color = LimeAccent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    val stageTotal = (sl.deepMin + sl.lightMin + sl.remMin + sl.awakeMin).coerceAtLeast(1)
                    if (sl.deepMin + sl.lightMin + sl.remMin > 0) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            if (sl.deepMin > 0) Box(Modifier.weight(sl.deepMin.toFloat() / stageTotal).fillMaxHeight().background(Color(0xFF5B8DEF)))
                            if (sl.lightMin > 0) Box(Modifier.weight(sl.lightMin.toFloat() / stageTotal).fillMaxHeight().background(Color(0xFF818CF8)))
                            if (sl.remMin > 0) Box(Modifier.weight(sl.remMin.toFloat() / stageTotal).fillMaxHeight().background(Color(0xFF38B2AC)))
                            if (sl.awakeMin > 0) Box(Modifier.weight(sl.awakeMin.toFloat() / stageTotal).fillMaxHeight().background(Color(0xFFF5A623)))
                        }
                        Text(
                            "Deep ${sl.deepMin}m · Light ${sl.lightMin}m · REM ${sl.remMin}m · Awake ${sl.awakeMin}m",
                            color = MutedText,
                            fontSize = 11.sp,
                        )
                    }
                    if (sl.fellAsleep.isNotBlank() && sl.wokeUp.isNotBlank()) {
                        Text(
                            "Fell asleep ${sl.fellAsleep}  →  Woke ${sl.wokeUp}",
                            color = MutedText,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
        }

        // Recent Workouts
        if (snap.workouts.isNotEmpty()) {
            AnalyticsCard("Recent workouts") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    snap.workouts.take(5).forEach { w ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(w.title, color = PaperNote, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text("${w.durationMin} min · ${w.dateLabel}", color = MutedText, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}
