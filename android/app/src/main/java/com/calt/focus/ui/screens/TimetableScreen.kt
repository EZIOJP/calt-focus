package com.calt.focus.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calt.focus.data.DeviceCalendar
import com.calt.focus.data.DeviceEvent
import com.calt.focus.data.PlanBlock
import com.calt.focus.ui.CaltUiState
import com.calt.focus.ui.theme.FocusLine
import com.calt.focus.ui.theme.FocusTeal
import com.calt.focus.ui.theme.LimeAccent
import com.calt.focus.ui.theme.MutedText
import com.calt.focus.ui.theme.PaperNote
import com.calt.focus.ui.theme.SurfaceCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.TextStyle
import java.util.Locale

private enum class CalView { Day, Week, Month }

private val NowRed = Color(0xFFEA4335)

/** One thing to draw on a day: a Calt plan block or a phone calendar event. */
private data class CalItem(
    val key: String,
    val title: String,
    val day: LocalDate,
    val startMin: Int,
    val endMin: Int,
    val color: Color,
    val allDay: Boolean,
    val detail: String,
    val dim: Boolean = false,
)

private fun deviceItems(events: List<DeviceEvent>, from: LocalDate, toExclusive: LocalDate): List<CalItem> {
    val zone = ZoneId.systemDefault()
    val out = mutableListOf<CalItem>()
    events.forEach { e ->
        if (e.allDay) {
            val first = Instant.ofEpochMilli(e.beginMs).atZone(ZoneOffset.UTC).toLocalDate()
            val last = Instant.ofEpochMilli(e.endMs - 1).atZone(ZoneOffset.UTC).toLocalDate()
            var d = maxOf(first, from)
            while (!d.isAfter(last) && d.isBefore(toExclusive)) {
                out += CalItem("e${e.id}-$d", e.title, d, 0, 24 * 60, Color(e.color), true, e.location)
                d = d.plusDays(1)
            }
        } else {
            val s = Instant.ofEpochMilli(e.beginMs).atZone(zone)
            val en = Instant.ofEpochMilli(e.endMs).atZone(zone)
            var d = maxOf(s.toLocalDate(), from)
            while (!d.isAfter(en.toLocalDate()) && d.isBefore(toExclusive)) {
                val startMin = if (d == s.toLocalDate()) s.hour * 60 + s.minute else 0
                val endMin = if (d == en.toLocalDate()) en.hour * 60 + en.minute else 24 * 60
                if (endMin > startMin) {
                    val clock = "%02d:%02d–%02d:%02d".format(s.hour, s.minute, en.hour, en.minute)
                    out += CalItem(
                        "e${e.id}-$d", e.title, d, startMin, endMin, Color(e.color), false,
                        listOf(clock, e.location).filter { it.isNotBlank() }.joinToString(" · "),
                    )
                }
                d = d.plusDays(1)
            }
        }
    }
    return out
}

/** The Calt routine repeats daily: solid on today, faded on upcoming days, hidden on past days. */
private fun blockColor(b: PlanBlock) = when (b.category.lowercase()) {
    "study", "coursework", "work", "spiritual" -> FocusTeal
    "break", "free", "reward", "leisure", "rest", "relax", "food", "meal", "buffer" -> LimeAccent.copy(alpha = 0.85f)
    else -> if (b.tag == "focus") FocusTeal else MutedText.copy(alpha = 0.8f)
}

/** PC plan blocks placed on their real dates. */
private fun datedPlanItems(blocks: List<PlanBlock>, from: LocalDate, toExclusive: LocalDate): List<CalItem> =
    blocks.mapNotNull { b ->
        val d = runCatching { LocalDate.parse(b.date) }.getOrNull() ?: return@mapNotNull null
        if (d.isBefore(from) || !d.isBefore(toExclusive)) return@mapNotNull null
        val end = if (b.endMinutes <= b.startMinutes) 24 * 60 else b.endMinutes
        CalItem(
            "p${b.id}-$d", b.title, d, b.startMinutes, end, blockColor(b),
            false, "${b.startClock}–${b.endClock} · ${b.category} · from PC plan",
        )
    }

private fun planItems(blocks: List<PlanBlock>, from: LocalDate, toExclusive: LocalDate, today: LocalDate): List<CalItem> {
    val out = mutableListOf<CalItem>()
    var d = maxOf(from, today)
    while (d.isBefore(toExclusive)) {
        blocks.forEach { b ->
            val end = if (b.endMinutes <= b.startMinutes) 24 * 60 else b.endMinutes
            out += CalItem(
                "p${b.id}-$d", b.title, d, b.startMinutes, end,
                if (b.tag == "focus" || b.category.contains("study", true)) FocusTeal else LimeAccent.copy(alpha = 0.85f),
                false, "${b.startClock}–${b.endClock} · ${b.category}", dim = d != today,
            )
        }
        d = d.plusDays(1)
    }
    return out
}

/** Side-by-side lanes for overlapping events, like Google Calendar. */
private fun lanes(items: List<CalItem>): List<Triple<CalItem, Int, Int>> {
    val out = mutableListOf<Triple<CalItem, Int, Int>>()
    val sorted = items.sortedWith(compareBy({ it.startMin }, { -it.endMin }))
    val cluster = mutableListOf<Pair<CalItem, Int>>()
    val laneEnds = mutableListOf<Int>()
    var clusterEnd = -1
    fun flush() {
        val n = laneEnds.size.coerceAtLeast(1)
        cluster.forEach { (ev, lane) -> out.add(Triple(ev, lane, n)) }
        cluster.clear()
        laneEnds.clear()
    }
    sorted.forEach { item ->
        if (item.startMin >= clusterEnd) flush()
        var lane = laneEnds.indexOfFirst { it <= item.startMin }
        if (lane < 0) {
            laneEnds.add(0)
            lane = laneEnds.lastIndex
        }
        laneEnds[lane] = item.endMin
        cluster.add(item to lane)
        clusterEnd = maxOf(clusterEnd, item.endMin)
    }
    flush()
    return out
}

private fun weekStart(d: LocalDate): LocalDate = d.minusDays((d.dayOfWeek.value % 7).toLong())

@Composable
fun TimetableScreen(
    state: CaltUiState,
    contentPadding: PaddingValues,
    onSync: () -> Unit,
) {
    val ctx = LocalContext.current
    val today = LocalDate.now()
    var view by remember { mutableStateOf(CalView.Day) }
    var anchor by remember { mutableStateOf(today) }
    var permVersion by remember { mutableIntStateOf(0) }
    var opened by remember { mutableStateOf<CalItem?>(null) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permVersion++ }
    val hasCal = remember(permVersion) { DeviceCalendar.hasPermission(ctx) }

    val (from, toEx) = when (view) {
        CalView.Day -> anchor to anchor.plusDays(1)
        CalView.Week -> weekStart(anchor).let { it to it.plusDays(7) }
        CalView.Month -> weekStart(anchor.withDayOfMonth(1)).let { it to it.plusDays(42) }
    }
    val deviceEvents by produceState(emptyList<DeviceEvent>(), from, toEx, permVersion) {
        value = withContext(Dispatchers.IO) { DeviceCalendar.eventsBetween(ctx, from, toEx) }
    }
    val items = remember(deviceEvents, state.blocks, state.weekBlocks, from, toEx) {
        val plan = if (state.weekBlocks.isNotEmpty()) {
            datedPlanItems(state.weekBlocks, from, toEx)
        } else {
            planItems(state.blocks, from, toEx, today)
        }
        deviceItems(deviceEvents, from, toEx) + plan
    }
    val nowMin by produceState(LocalTime.now().let { it.hour * 60 + it.minute }) {
        while (true) {
            delay(30_000)
            value = LocalTime.now().let { it.hour * 60 + it.minute }
        }
    }

    fun shift(sign: Long) {
        anchor = when (view) {
            CalView.Day -> anchor.plusDays(sign)
            CalView.Week -> anchor.plusWeeks(sign)
            CalView.Month -> anchor.plusMonths(sign)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(top = contentPadding.calculateTopPadding(), bottom = contentPadding.calculateBottomPadding()),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                anchor.month.getDisplayName(TextStyle.FULL, Locale.getDefault()) +
                    if (anchor.year != today.year) " ${anchor.year}" else "",
                color = PaperNote,
                fontWeight = FontWeight.SemiBold,
                fontSize = 22.sp,
                modifier = Modifier.weight(1f).clickable { view = CalView.Month },
            )
            Text(
                "Today",
                color = PaperNote,
                fontSize = 13.sp,
                modifier = Modifier
                    .border(1.dp, FocusLine, RoundedCornerShape(8.dp))
                    .clickable { anchor = today }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            )
            IconButton(onClick = { shift(-1) }) { Icon(Icons.Default.ChevronLeft, "Previous", tint = PaperNote) }
            IconButton(onClick = { shift(1) }) { Icon(Icons.Default.ChevronRight, "Next", tint = PaperNote) }
            IconButton(onClick = onSync) {
                Icon(Icons.Default.Refresh, "Sync", tint = if (state.syncing) LimeAccent else MutedText)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CalView.entries.forEach { v ->
                val sel = v == view
                Text(
                    v.name,
                    color = if (sel) Color.Black else PaperNote,
                    fontSize = 13.sp,
                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (sel) LimeAccent else SurfaceCard)
                        .clickable { view = v }
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            if (!hasCal) {
                Text(
                    "Show phone calendar",
                    color = LimeAccent,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clickable { permLauncher.launch(Manifest.permission.READ_CALENDAR) }
                        .padding(4.dp),
                )
            }
        }

        val swipe = Modifier.pointerInput(view) {
            var total = 0f
            detectHorizontalDragGestures(
                onDragStart = { total = 0f },
                onDragEnd = {
                    if (total > 120f) shift(-1) else if (total < -120f) shift(1)
                },
                onHorizontalDrag = { _, dx -> total += dx },
            )
        }

        when (view) {
            CalView.Day -> TimeGrid(
                days = listOf(anchor),
                items = items,
                today = today,
                nowMin = nowMin,
                hourHeight = 60.dp,
                modifier = Modifier.weight(1f).then(swipe),
                onOpen = { opened = it },
                onDayTap = {},
            )
            CalView.Week -> TimeGrid(
                days = (0..6).map { from.plusDays(it.toLong()) },
                items = items,
                today = today,
                nowMin = nowMin,
                hourHeight = 48.dp,
                modifier = Modifier.weight(1f).then(swipe),
                onOpen = { opened = it },
                onDayTap = { anchor = it; view = CalView.Day },
            )
            CalView.Month -> MonthGrid(
                gridStart = from,
                month = anchor.month,
                today = today,
                items = items,
                modifier = Modifier.weight(1f).then(swipe),
                onDayTap = { anchor = it; view = CalView.Day },
            )
        }
    }

    opened?.let { item ->
        AlertDialog(
            onDismissRequest = { opened = null },
            confirmButton = { TextButton(onClick = { opened = null }) { Text("Close") } },
            title = { Text(item.title) },
            text = {
                Column {
                    Text(
                        item.day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault()) + ", " +
                            item.day.dayOfMonth + " " + item.day.month.getDisplayName(TextStyle.SHORT, Locale.getDefault()),
                    )
                    Text(if (item.allDay) "All day" else item.detail)
                    if (item.key.startsWith("p")) Text("Calt plan block", color = MutedText, fontSize = 12.sp)
                }
            },
        )
    }
}

@Composable
private fun TimeGrid(
    days: List<LocalDate>,
    items: List<CalItem>,
    today: LocalDate,
    nowMin: Int,
    hourHeight: Dp,
    modifier: Modifier,
    onOpen: (CalItem) -> Unit,
    onDayTap: (LocalDate) -> Unit,
) {
    val gutter = 44.dp
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    LaunchedEffect(Unit) {
        val target = with(density) { (hourHeight * ((nowMin / 60) - 1).coerceAtLeast(0)).toPx() }
        scroll.scrollTo(target.toInt())
    }
    val byDay = remember(items, days) { days.associateWith { d -> items.filter { it.day == d } } }

    Column(modifier) {
        // Day headers + all-day row
        Row(Modifier.fillMaxWidth().padding(end = 4.dp)) {
            Spacer(Modifier.width(gutter))
            days.forEach { d ->
                val isToday = d == today
                Column(
                    Modifier.weight(1f).clickable { onDayTap(d) }.padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()).uppercase(),
                        color = if (isToday) LimeAccent else MutedText,
                        fontSize = 11.sp,
                    )
                    Box(
                        Modifier.size(if (days.size == 1) 40.dp else 30.dp)
                            .clip(CircleShape)
                            .background(if (isToday) LimeAccent else Color.Transparent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            d.dayOfMonth.toString(),
                            color = if (isToday) Color.Black else PaperNote,
                            fontSize = if (days.size == 1) 20.sp else 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    byDay[d].orEmpty().filter { it.allDay }.take(2).forEach { ev ->
                        Text(
                            ev.title,
                            color = Color.White,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 1.dp, vertical = 1.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(ev.color)
                                .clickable { onOpen(ev) }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(FocusLine))

        Row(Modifier.fillMaxWidth().verticalScroll(scroll).padding(end = 4.dp)) {
            Column(Modifier.width(gutter)) {
                (0 until 24).forEach { h ->
                    Box(Modifier.height(hourHeight).fillMaxWidth()) {
                        if (h > 0) {
                            Text(
                                when {
                                    h == 12 -> "12 PM"
                                    h < 12 -> "$h AM"
                                    else -> "${h - 12} PM"
                                },
                                color = MutedText,
                                fontSize = 10.sp,
                                modifier = Modifier.align(Alignment.TopEnd).offset(y = (-7).dp).padding(end = 6.dp),
                            )
                        }
                    }
                }
            }
            days.forEach { d ->
                BoxWithConstraints(
                    Modifier
                        .weight(1f)
                        .height(hourHeight * 24)
                        .border(0.5.dp, FocusLine.copy(alpha = 0.5f)),
                ) {
                    val colW = maxWidth
                    (1 until 24).forEach { h ->
                        Box(
                            Modifier
                                .offset(y = hourHeight * h)
                                .fillMaxWidth()
                                .height(0.5.dp)
                                .background(FocusLine.copy(alpha = 0.6f)),
                        )
                    }
                    lanes(byDay[d].orEmpty().filter { !it.allDay }).forEach { (ev, lane, n) ->
                        val top = hourHeight * (ev.startMin / 60f)
                        val h = (hourHeight * ((ev.endMin - ev.startMin) / 60f)).coerceAtLeast(18.dp)
                        val w = colW / n
                        Column(
                            Modifier
                                .offset(x = w * lane, y = top)
                                .width(w)
                                .height(h)
                                .padding(start = 1.dp, end = 2.dp, bottom = 1.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(ev.color.copy(alpha = if (ev.dim) 0.35f else 0.92f))
                                .clickable { onOpen(ev) }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                        ) {
                            Text(
                                ev.title,
                                color = if (ev.dim) PaperNote else Color.White,
                                fontSize = if (days.size == 1) 13.sp else 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = if (h < 40.dp) 1 else 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (days.size == 1 && h >= 40.dp) {
                                Text(ev.detail, color = Color.White.copy(alpha = 0.85f), fontSize = 11.sp, maxLines = 1)
                            }
                        }
                    }
                    if (d == today) {
                        val y = hourHeight * (nowMin / 60f)
                        Box(Modifier.offset(y = y).fillMaxWidth().height(2.dp).background(NowRed))
                        Box(Modifier.offset(x = (-5).dp, y = y - 4.dp).size(10.dp).clip(CircleShape).background(NowRed))
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthGrid(
    gridStart: LocalDate,
    month: java.time.Month,
    today: LocalDate,
    items: List<CalItem>,
    modifier: Modifier,
    onDayTap: (LocalDate) -> Unit,
) {
    val byDay = remember(items) { items.groupBy { it.day } }
    Column(modifier.padding(horizontal = 4.dp)) {
        Row(Modifier.fillMaxWidth()) {
            listOf("S", "M", "T", "W", "T", "F", "S").forEach {
                Text(
                    it,
                    color = MutedText,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f).padding(vertical = 4.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
        (0 until 6).forEach { row ->
            Row(Modifier.fillMaxWidth().weight(1f)) {
                (0 until 7).forEach { col ->
                    val d = gridStart.plusDays((row * 7 + col).toLong())
                    val inMonth = d.month == month
                    val isToday = d == today
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .border(0.5.dp, FocusLine.copy(alpha = 0.5f))
                            .clickable { onDayTap(d) }
                            .padding(2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier.size(22.dp).clip(CircleShape).background(if (isToday) LimeAccent else Color.Transparent),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                d.dayOfMonth.toString(),
                                color = when {
                                    isToday -> Color.Black
                                    inMonth -> PaperNote
                                    else -> MutedText.copy(alpha = 0.5f)
                                },
                                fontSize = 12.sp,
                                fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                        val dayItems = byDay[d].orEmpty().filter { !it.dim }.sortedBy { it.startMin }
                        dayItems.take(3).forEach { ev ->
                            Text(
                                ev.title,
                                color = Color.White,
                                fontSize = 9.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 1.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(ev.color.copy(alpha = if (inMonth) 0.9f else 0.4f))
                                    .padding(horizontal = 2.dp),
                            )
                        }
                        if (dayItems.size > 3) {
                            Text("+${dayItems.size - 3}", color = MutedText, fontSize = 9.sp)
                        }
                    }
                }
            }
        }
    }
}
