package com.calt.focus.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.calt.focus.ui.CaltUiState
import com.calt.focus.ui.theme.EmberAccent
import com.calt.focus.ui.theme.InkBg
import com.calt.focus.ui.theme.LimeAccent
import com.calt.focus.ui.theme.MutedText
import com.calt.focus.ui.theme.SkyAccent
import com.calt.focus.ui.theme.SurfaceCard
import com.calt.focus.ui.theme.WarmSand
import kotlin.math.cos
import kotlin.math.sin

private data class Bar3D(
    val x: Float,
    val z: Float,
    val height: Float,
    val color: Color,
)

@Composable
fun DataFrame3DScreen(
    state: CaltUiState,
    contentPadding: PaddingValues,
    onRequestUsageAccess: () -> Unit,
    onRefreshUsage: () -> Unit,
) {
    var yaw by remember { mutableFloatStateOf(-0.62f) }
    var pitch by remember { mutableFloatStateOf(0.45f) }
    var split3D by remember { mutableStateOf(true) }
    var deviceTab by remember { mutableStateOf("combined") } // "phone" | "pc" | "combined"

    val days = state.lifeHistory.takeLast(10)
    val maxSleep = maxOf(1f, days.maxOfOrNull { it.sleepHours } ?: 8f)
    val maxStudy = maxOf(1f, days.maxOfOrNull { it.studyMinutes.toFloat() } ?: 300f)
    val maxSteps = maxOf(1f, days.maxOfOrNull { it.steps.toFloat() } ?: 2000f)
    val maxPhoneScreen = maxOf(1f, days.maxOfOrNull { it.screenHours } ?: 4f)
    val maxPcScreen = maxOf(1f, days.maxOfOrNull { it.pcScreenHours } ?: 4f)
    val maxCombinedScreen = maxOf(1f, days.maxOfOrNull { it.screenHours + it.pcScreenHours } ?: 6f)
    val maxMeals = maxOf(1f, days.maxOfOrNull { it.mealsCount.toFloat() } ?: 4f)
    val pcScreenColor = Color(0xFF7B9DFF)

    val phoneMinutesToday = state.usageRows.sumOf { it.minutesToday }.takeIf { it > 0 }
        ?: (state.screenSummary?.phoneMinutes ?: 0)
    val pcMinutesToday = state.screenSummary?.pcMinutes ?: 0
    val combinedMinutesToday = phoneMinutesToday + pcMinutesToday
    fun fmtMin(m: Int) = if (m >= 60) "${m / 60}h ${m % 60}m" else "${m}m"

    val pcRows = state.screenSummary?.pcTopApps.orEmpty()
    val combinedRows = remember(state.usageRows, pcRows) {
        (state.usageRows.map { Triple("Phone · ${it.label}", it.minutesToday, if (it.isDistraction) "Distraction" else if (it.isEssential) "Essential" else "Phone") } +
            pcRows.map { Triple("PC · ${it.label}", it.minutes, "PC") })
            .sortedByDescending { it.second }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = contentPadding.calculateTopPadding() + 12.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "3D Life Data Frame (drag to orbit)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                if (split3D) "Sleep, study, steps, PC screen, phone screen & meals."
                                else "Sleep, study, steps, combined screen & meals.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedText,
                            )
                        }
                        androidx.compose.material3.FilterChip(
                            selected = split3D,
                            onClick = { split3D = !split3D },
                            label = { Text(if (split3D) "PC / Phone" else "Combined") },
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(InkBg)
                            .pointerInput(Unit) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    yaw += dragAmount.x / 180f
                                    pitch = (pitch + dragAmount.y / 240f).coerceIn(0.15f, 1.1f)
                                }
                            }
                    ) {
                        val bars = mutableListOf<Bar3D>()
                        days.forEachIndexed { dIdx, d ->
                            val x = (dIdx - (days.size - 1) / 2f) * 1.1f
                            if (split3D) {
                                bars.add(Bar3D(x, -2.0f, d.sleepHours / maxSleep, SkyAccent))
                                bars.add(Bar3D(x, -1.2f, d.studyMinutes / maxStudy, LimeAccent))
                                bars.add(Bar3D(x, -0.4f, d.steps / maxSteps, WarmSand))
                                bars.add(Bar3D(x, 0.4f, d.pcScreenHours / maxPcScreen, pcScreenColor))
                                bars.add(Bar3D(x, 1.2f, d.screenHours / maxPhoneScreen, EmberAccent))
                                bars.add(Bar3D(x, 2.0f, d.mealsCount / maxMeals, Color(0xFFE7B39A)))
                            } else {
                                bars.add(Bar3D(x, -1.6f, d.sleepHours / maxSleep, SkyAccent))
                                bars.add(Bar3D(x, -0.8f, d.studyMinutes / maxStudy, LimeAccent))
                                bars.add(Bar3D(x, 0.0f, d.steps / maxSteps, WarmSand))
                                bars.add(Bar3D(x, 0.8f, (d.screenHours + d.pcScreenHours) / maxCombinedScreen, EmberAccent))
                                bars.add(Bar3D(x, 1.6f, d.mealsCount / maxMeals, Color(0xFFE7B39A)))
                            }
                        }
                        val cy = cos(yaw)
                        val sy = sin(yaw)
                        val sorted = bars.sortedBy { it.x * sy + it.z * cy }
                        val scaleX = size.width / 15f
                        val scaleY = size.height * 0.44f
                        val baseY = size.height * 0.74f

                        fun proj(x: Float, y: Float, z: Float): Offset {
                            val xr = x * cy - z * sy
                            val zr = x * sy + z * cy
                            return Offset(
                                x = size.width * 0.5f + xr * scaleX,
                                y = baseY - y * scaleY + zr * scaleX * pitch,
                            )
                        }

                        sorted.forEach { b ->
                            val p0 = proj(b.x, 0f, b.z)
                            val p1 = proj(b.x, b.height.coerceAtLeast(0.03f), b.z)
                            drawLine(
                                color = b.color.copy(alpha = if (b.height > 0f) 0.95f else 0.25f),
                                start = p0,
                                end = p1,
                                strokeWidth = 7f,
                                cap = StrokeCap.Round,
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        LegendDot("Sleep", SkyAccent)
                        LegendDot("Study", LimeAccent)
                        LegendDot("Steps", WarmSand)
                        if (split3D) {
                            LegendDot("PC", pcScreenColor)
                            LegendDot("Phone", EmberAccent)
                        } else {
                            LegendDot("Screen", EmberAccent)
                        }
                        LegendDot("Meals", Color(0xFFE7B39A))
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Screen Time · Today",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column {
                            Text(fmtMin(combinedMinutesToday), fontWeight = FontWeight.Bold, color = LimeAccent)
                            Text("Combined", style = MaterialTheme.typography.labelSmall, color = MutedText)
                        }
                        Column {
                            Text(fmtMin(pcMinutesToday), fontWeight = FontWeight.Bold, color = pcScreenColor)
                            Text("Computer", style = MaterialTheme.typography.labelSmall, color = MutedText)
                        }
                        Column {
                            Text(fmtMin(phoneMinutesToday), fontWeight = FontWeight.Bold, color = EmberAccent)
                            Text("Phone", style = MaterialTheme.typography.labelSmall, color = MutedText)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("combined" to "Combined", "pc" to "Computer", "phone" to "Phone").forEach { (id, label) ->
                            androidx.compose.material3.FilterChip(
                                selected = deviceTab == id,
                                onClick = { deviceTab = id },
                                label = { Text(label) },
                            )
                        }
                    }
                    if (!state.hasUsagePermission) {
                        Text(
                            "Grant Usage Access so CALT can read real Android screen time and fill the Phone axis.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedText,
                        )
                        Button(onClick = onRequestUsageAccess) {
                            Text("Grant Usage Access")
                        }
                    } else {
                        Button(onClick = onRefreshUsage) {
                            Text("Refresh Today's Usage")
                        }
                    }
                }
            }
        }

        if (deviceTab == "phone") {
            items(state.usageRows, key = { "ph-${it.packageName}" }) { row ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(row.label, fontWeight = FontWeight.Medium)
                            Text(
                                when {
                                    row.isEssential -> "Always Open (Essential)"
                                    row.isDistraction -> "Distraction Target"
                                    else -> "Phone App"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = when {
                                    row.isEssential -> LimeAccent
                                    row.isDistraction -> EmberAccent
                                    else -> MutedText
                                },
                            )
                        }
                        Text(fmtMin(row.minutesToday), fontWeight = FontWeight.Bold)
                    }
                }
            }
        } else if (deviceTab == "pc") {
            if (pcRows.isEmpty()) {
                item {
                    Text(
                        "No PC app usage synced yet. Connect to the PC hub to pull today's computer screen time.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedText,
                    )
                }
            } else {
                items(pcRows, key = { "pc-${it.label}" }) { row ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(row.label, fontWeight = FontWeight.Medium)
                                Text("Computer", style = MaterialTheme.typography.bodySmall, color = pcScreenColor)
                            }
                            Text(fmtMin(row.minutes), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        } else {
            items(combinedRows, key = { "cb-${it.first}" }) { (label, mins, tag) ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(label, fontWeight = FontWeight.Medium)
                            Text(
                                tag,
                                style = MaterialTheme.typography.bodySmall,
                                color = when (tag) {
                                    "PC" -> pcScreenColor
                                    "Distraction" -> EmberAccent
                                    "Essential" -> LimeAccent
                                    else -> MutedText
                                },
                            )
                        }
                        Text(fmtMin(mins), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(label, style = MaterialTheme.typography.labelSmall, color = MutedText)
    }
}
