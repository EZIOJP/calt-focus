package com.calt.focus.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calt.focus.data.PlanBlock
import com.calt.focus.ui.theme.FocusLine
import com.calt.focus.ui.theme.FocusTeal
import com.calt.focus.ui.theme.InkBg
import com.calt.focus.ui.theme.LimeAccent
import com.calt.focus.ui.theme.MutedText
import com.calt.focus.ui.theme.PaperNote
import com.calt.focus.ui.theme.SurfaceCard
import com.calt.focus.ui.theme.SurfaceElevated
import kotlinx.coroutines.delay
import java.time.LocalTime
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/** Matches CALT timetable / day-widget category palette. */
private fun blockColorFor(block: PlanBlock): Color {
    val cat = block.category.lowercase(Locale.US)
    val title = block.title.lowercase(Locale.US)
    return when {
        cat in setOf("study", "focus", "deep", "work", "math", "code") ||
            title.contains("study") || title.contains("revision") -> Color(0xFF5B8DEF)
        cat in setOf("food", "meal", "nutrition") ||
            title.contains("breakfast") || title.contains("lunch") || title.contains("dinner") -> Color(0xFF34C77B)
        cat in setOf("spiritual", "bible", "prayer", "reflection") ||
            title.contains("bible") || title.contains("proverbs") || title.contains("psalms") -> Color(0xFFF5A623)
        cat in setOf("sleep", "rest", "wind") ||
            title.contains("sleep") || title.contains("wind down") -> Color(0xFF818CF8)
        cat in setOf("personal", "self", "self-care", "routine", "health") ||
            title.contains("bath") || title.contains("self-care") -> Color(0xFF38B2AC)
        else -> FocusTeal
    }
}

@Composable
fun LifeClock(
    blocks: List<PlanBlock>,
    modifier: Modifier = Modifier,
) {
    var tick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000)
            tick = System.currentTimeMillis()
        }
    }
    val now = remember(tick) { LocalTime.now() }
    val nowMin = now.hour * 60 + now.minute
    val hourF = now.hour + now.minute / 60f
    val dayPct = ((hourF / 24f) * 100f).toInt().coerceIn(0, 100)
    val leftH = (24f - hourF).coerceAtLeast(0f)
    val label = String.format(Locale.US, "%02d:%02d", now.hour, now.minute)

    val activeBlock = remember(blocks, nowMin) {
        blocks.firstOrNull { nowMin in it.startMinutes until it.endMinutes }
    }
    val nextBlock = remember(blocks, nowMin) {
        blocks.firstOrNull { it.startMinutes > nowMin }
    }

    val sweep = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        sweep.animateTo(1f, tween(650))
    }
    val drawn = sweep.value

    val dialSurface = SurfaceCard
    val ringTrack = FocusLine
    val tickColor = MutedText
    val accentColor = LimeAccent
    val fgColor = PaperNote
    val bgInk = InkBg

    Box(
        modifier = modifier.size(238.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize()) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val outerR = size.minDimension / 2f - 6.dp.toPx()
            val stroke = 10.dp.toPx()
            val activeStroke = 13.dp.toPx()
            val ringR = outerR - 14.dp.toPx()
            val arcSize = Size(ringR * 2f, ringR * 2f)
            val topLeft = Offset(c.x - ringR, c.y - ringR)

            // Precision watch face plate
            drawCircle(color = dialSurface, radius = ringR - stroke * 0.55f, center = c)
            drawCircle(
                color = ringTrack.copy(alpha = 0.85f),
                radius = ringR - stroke * 0.55f,
                center = c,
                style = Stroke(1.dp.toPx()),
            )

            // Base 24h ring track
            drawArc(
                color = ringTrack.copy(alpha = 0.9f),
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(stroke, cap = StrokeCap.Round),
            )

            // 24 outer hour ticks + subtle 00 / 06 / 12 / 18 numerals
            val numeralPaint = android.graphics.Paint().apply {
                isAntiAlias = true
                color = tickColor.copy(alpha = 0.65f).toArgb()
                textSize = 9.5.sp.toPx()
                textAlign = android.graphics.Paint.Align.CENTER
                typeface = android.graphics.Typeface.MONOSPACE
            }
            for (h in 0 until 24) {
                val a = Math.toRadians(-90.0 + h * 15.0)
                val isQuarter = h % 6 == 0
                val tIn = ringR + stroke * 0.7f
                val tOut = tIn + if (isQuarter) 5.dp.toPx() else 2.5.dp.toPx()
                drawLine(
                    color = tickColor.copy(alpha = if (isQuarter) 0.55f else 0.25f),
                    start = Offset(c.x + tIn * cos(a).toFloat(), c.y + tIn * sin(a).toFloat()),
                    end = Offset(c.x + tOut * cos(a).toFloat(), c.y + tOut * sin(a).toFloat()),
                    strokeWidth = if (isQuarter) 1.6.dp.toPx() else 1.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                if (isQuarter) {
                    val numR = ringR - stroke * 1.45f
                    val nx = c.x + numR * cos(a).toFloat()
                    val ny = c.y + numR * sin(a).toFloat() + 3.dp.toPx()
                    drawContext.canvas.nativeCanvas.drawText(
                        String.format(Locale.US, "%02d", h),
                        nx,
                        ny,
                        numeralPaint,
                    )
                }
            }

            // Elapsed day progress arc (always shows clean day progress, even when timetable is empty)
            val elapsedSweep = (hourF / 24f) * 360f * drawn
            drawArc(
                color = accentColor.copy(alpha = if (blocks.isEmpty()) 0.85f else 0.22f),
                startAngle = -90f,
                sweepAngle = elapsedSweep.coerceAtLeast(1f),
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(stroke, cap = StrokeCap.Round),
            )

            // Real timetable blocks (if synced)
            blocks.forEach { block ->
                val start = (block.startMinutes / (24f * 60f)) * 360f * drawn
                val sweepAngle = ((block.endMinutes - block.startMinutes) / (24f * 60f)) * 360f * drawn
                val isNow = nowMin in block.startMinutes until block.endMinutes
                val isPast = block.endMinutes <= nowMin
                val color = blockColorFor(block).copy(
                    alpha = when {
                        isNow -> 1f
                        isPast -> 0.35f
                        else -> 0.88f
                    },
                )
                drawArc(
                    color = color,
                    startAngle = -90f + start,
                    sweepAngle = sweepAngle.coerceAtLeast(1.8f),
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(if (isNow) activeStroke else stroke, cap = StrokeCap.Butt),
                )
            }

            // Glowing current-time indicator dot on the ring
            val angle = Math.toRadians(-90.0 + (hourF / 24f) * 360.0 * drawn)
            val dotCenter = Offset(
                c.x + ringR * cos(angle).toFloat(),
                c.y + ringR * sin(angle).toFloat(),
            )
            drawCircle(accentColor.copy(alpha = 0.28f), radius = 10.dp.toPx(), center = dotCenter)
            drawCircle(bgInk, radius = 6.dp.toPx(), center = dotCenter)
            drawCircle(fgColor, radius = 3.8.dp.toPx(), center = dotCenter)
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 42.dp),
        ) {
            Text(
                label,
                color = PaperNote,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 36.sp,
                letterSpacing = 1.2.sp,
            )
            Text(
                String.format(Locale.US, "%.1fh left · %d%%", leftH, dayPct),
                color = MutedText,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(SurfaceElevated)
                    .padding(horizontal = 9.dp, vertical = 3.dp),
            )
            val sub = activeBlock?.title ?: nextBlock?.let { "Next ${it.startClock}" }
            if (sub != null) {
                val subColor = (activeBlock ?: nextBlock)?.let { blockColorFor(it) } ?: LimeAccent
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.padding(top = 2.dp),
                ) {
                    Box(Modifier.size(6.dp).background(subColor, CircleShape))
                    Text(
                        sub,
                        color = MutedText,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
