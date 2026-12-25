package com.calt.focus.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calt.focus.capture.SpendLedger
import com.calt.focus.data.Destination
import com.calt.focus.data.TodoItem
import com.calt.focus.ui.CaltUiState
import com.calt.focus.ui.theme.FocusLine
import com.calt.focus.ui.theme.FocusTeal
import com.calt.focus.ui.theme.InkBg
import com.calt.focus.ui.theme.LimeAccent
import com.calt.focus.ui.theme.MutedText
import com.calt.focus.ui.theme.PaperNote
import com.calt.focus.ui.theme.SurfaceCard
import com.calt.focus.ui.theme.SurfaceElevated
import com.calt.focus.ui.theme.WarmSand
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val headerDateFmt = DateTimeFormatter.ofPattern("EEE d MMM", Locale.US)
private val reminderTimeFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

private fun fmtInr(v: Double): String = "₹" + "%,.0f".format(Locale.US, v)

@Composable
fun DashboardScreen(
    state: CaltUiState,
    contentPadding: PaddingValues,
    onSync: () -> Unit,
    onAddTodo: (String, String) -> Unit,
    onToggleTodo: (TodoItem) -> Unit,
    onAddReminder: (String, Long) -> Unit = { _, _ -> },
    onAcceptMessageReminder: (String) -> Unit = {},
    onDismissMessageReminder: (String) -> Unit = {},
    onScanMessageReminders: () -> Unit = {},
    onNavigate: (Destination) -> Unit = {},
) {
    val todayDate = LocalDate.now()
    val now = LocalTime.now()
    val nowMinutes = now.hour * 60 + now.minute
    val current = state.currentBlock(nowMinutes)
    val past = state.blocks.lastOrNull { it.endMinutes <= nowMinutes }
    val next = state.blocks.firstOrNull { it.startMinutes > nowMinutes }
    val pc = state.focusNow

    val mode = when {
        pc != null -> when (pc.effective) {
            "focus" -> "FOCUS"
            "free" -> "FREE"
            "bible" -> "BIBLE"
            else -> "OPEN"
        }
        current?.category == "study" || current?.category == "spiritual" -> "STUDY"
        current?.category == "food" || current?.category == "personal" -> "FREE"
        nowMinutes >= 20 * 60 + 15 -> "BEDTIME"
        else -> "OPEN"
    }
    val modeColor = when (mode) {
        "FREE" -> LimeAccent
        "FOCUS", "STUDY", "BIBLE" -> FocusTeal
        "BEDTIME" -> WarmSand
        else -> PaperNote
    }

    val activeTitle = pc?.blockTitle ?: current?.title ?: next?.title ?: "No block scheduled"
    val activeMeta = when {
        pc?.blockTitle != null -> listOfNotNull(
            pc.blockEndClock?.let { "Until $it" },
            "PC · ${pc.reason}",
        ).joinToString(" · ")
        current != null -> {
            val leftMin = (current.endMinutes - nowMinutes).coerceAtLeast(0)
            val leftStr = if (leftMin >= 60) "${leftMin / 60}h ${leftMin % 60}m left" else "${leftMin}m left"
            "${current.startClock} – ${current.endClock} · $leftStr"
        }
        next != null -> "Starts at ${next.startClock} · ${next.category}"
        state.planConfirmed -> "Day plan confirmed"
        else -> "Plan open · confirm on PC"
    }
    val blockProgress = if (current != null && current.endMinutes > current.startMinutes) {
        ((nowMinutes - current.startMinutes).toFloat() / (current.endMinutes - current.startMinutes)).coerceIn(0f, 1f)
    } else {
        null
    }

    val todayShort = todayDate.toString().takeLast(5)
    val todayLife = state.lifeHistory.firstOrNull { it.date.takeLast(5) == todayShort }
    val trackedMin = todayLife?.studyMinutes ?: 0
    val trackedLabel = if (trackedMin <= 0) "—" else if (trackedMin < 60) "${trackedMin}m" else "${trackedMin / 60}h ${trackedMin % 60}m"
    val sleepLabel = if (todayLife == null || todayLife.sleepHours <= 0f) "—" else String.format(Locale.US, "%.1fh", todayLife.sleepHours)

    val spendSnap = remember(state.timelineEvents) {
        val counted = SpendLedger.items(state.timelineEvents).filterNot { it.excluded }
        val monthStart = todayDate.withDayOfMonth(1)
        val todaySpend = counted.filter { it.day == todayDate }.sumOf { it.amount }
        val monthSpend = counted.filter { !it.day.isBefore(monthStart) }.sumOf { it.amount }
        todaySpend to monthSpend
    }

    val bibleChecks = listOf(state.morningBible, state.afternoonBible, state.eveningBible)
    val bibleDone = bibleChecks.count { it }

    val done = state.todos.count { it.done }
    val total = state.todos.size
    val todoFrac = if (total == 0) 0f else done / total.toFloat()

    var draft by remember { mutableStateOf("") }
    var showWrap by remember { mutableStateOf(false) }
    var showAddReminder by remember { mutableStateOf(false) }

    if (showWrap) {
        DailyWrapDialog(state = state, onDismiss = { showWrap = false })
    }
    if (showAddReminder) {
        AddReminderDialog(
            onDismiss = { showAddReminder = false },
            onSave = { title, atMs ->
                onAddReminder(title, atMs)
                showAddReminder = false
            },
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = contentPadding.calculateTopPadding()),
        contentPadding = PaddingValues(
            start = 14.dp,
            end = 14.dp,
            top = 2.dp,
            bottom = contentPadding.calculateBottomPadding() + 28.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Compact Top Status & Action Bar
        pc?.readingGoal?.takeIf { it.day == todayDate.toString() }?.let { goal ->
            item(key = "reading-goal") {
                Column(Modifier.padding(vertical = 8.dp)) {
                    Text("Reading · ${goal.minutes} / ${goal.targetMinutes} min")
                    Text(
                        when {
                            goal.met -> "Goal met on desktop"
                            goal.timerRunning -> "Desktop reading timer running"
                            else -> "Start the reading timer on desktop"
                        },
                    )
                }
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(SurfaceCard)
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(modeColor))
                    Text(
                        mode,
                        color = PaperNote,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                    )
                    Text(
                        todayDate.format(headerDateFmt).uppercase(Locale.US),
                        color = MutedText,
                        fontSize = 11.sp,
                    )
                }
                Spacer(Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ActionPill("Wrap", PaperNote, onClick = { showWrap = true })
                    ActionPill(
                        if (state.syncing) "Syncing…" else "Sync",
                        LimeAccent,
                        onClick = onSync,
                    )
                }
            }
        }

        // 2. Signature 24h LifeClock
        item {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                LifeClock(state.blocks)
            }
        }

        // 3. Now / Schedule Focus Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth().clickable { onNavigate(Destination.Timetable) },
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (current != null || pc?.blockTitle != null) "NOW" else "UP NEXT",
                            color = LimeAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.2.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "Tracked $trackedLabel",
                            color = MutedText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = activeTitle,
                            color = PaperNote,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = activeMeta,
                            color = MutedText,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    if (blockProgress != null) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(FocusLine),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth(blockProgress.coerceIn(0.03f, 1f))
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(modeColor),
                            )
                        }
                    }

                    // Previous & Next compact strip
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ScheduleMiniPill(
                            role = "PAST",
                            title = past?.title ?: "—",
                            time = past?.let { "${it.startClock}–${it.endClock}" } ?: "",
                            modifier = Modifier.weight(1f),
                        )
                        ScheduleMiniPill(
                            role = "NEXT",
                            title = next?.title ?: "—",
                            time = next?.let { "${it.startClock}–${it.endClock}" } ?: "",
                            highlight = next != null,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        // 4. Today at a Glance (2x2 Interactive Tiles)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HomeGlanceTile(
                        label = "SPEND TODAY",
                        value = fmtInr(spendSnap.first),
                        sub = "${fmtInr(spendSnap.second)} this month",
                        accent = LimeAccent,
                        modifier = Modifier.weight(1f),
                        onClick = { onNavigate(Destination.Spend) },
                    )
                    HomeGlanceTile(
                        label = "SLEEP",
                        value = sleepLabel,
                        sub = if (trackedMin > 0) "$trackedLabel study today" else "Goal 8.0h",
                        accent = PaperNote,
                        modifier = Modifier.weight(1f),
                        onClick = { onNavigate(Destination.DataFrame3D) },
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HomeGlanceTile(
                        label = "MEALS",
                        value = "${state.meals.size}",
                        sub = if (state.meals.isEmpty()) "Tap to log meal" else "logged today",
                        accent = PaperNote,
                        modifier = Modifier.weight(1f),
                        onClick = { onNavigate(Destination.NutriNode) },
                    )
                    Card(
                        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1f).clickable { onNavigate(Destination.Bible) },
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "BIBLE",
                                color = MutedText,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.9.sp,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    "$bibleDone/3",
                                    color = if (bibleDone == 3) LimeAccent else PaperNote,
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    listOf("M", "A", "E").forEachIndexed { idx, letter ->
                                        val ok = bibleChecks[idx]
                                        Box(
                                            modifier = Modifier
                                                .size(20.dp)
                                                .clip(CircleShape)
                                                .background(if (ok) LimeAccent else SurfaceElevated),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                letter,
                                                color = if (ok) InkBg else MutedText,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                }
                            }
                            Text(
                                if (bibleDone == 3) "All 3 done today" else "Morning · Noon · Eve",
                                color = MutedText,
                                fontSize = 11.sp,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        // 5. Combined PC + Phone Goals Ring (shown when PC hub reports it)
        state.combinedGoals?.let { g ->
            item {
                val overCap = g.distractionOver
                val ringSweep by animateFloatAsState(
                    targetValue = (g.score.coerceIn(0, 100) / 100f) * 360f,
                    label = "goalRing",
                )
                val ringColor = if (overCap) WarmSand else LimeAccent
                Card(
                    colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().clickable { onNavigate(Destination.DataFrame3D) },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (overCap) Color(0xFF451A03).copy(alpha = 0.45f) else Color.Transparent)
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
                            Canvas(Modifier.fillMaxSize()) {
                                val stroke = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
                                drawArc(
                                    color = FocusLine,
                                    startAngle = -90f,
                                    sweepAngle = 360f,
                                    useCenter = false,
                                    style = stroke,
                                )
                                drawArc(
                                    color = ringColor,
                                    startAngle = -90f,
                                    sweepAngle = ringSweep,
                                    useCenter = false,
                                    style = stroke,
                                )
                            }
                            Text("${g.score}", color = PaperNote, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "PC + PHONE GOALS",
                                color = ringColor,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 1.sp,
                            )
                            Text(
                                "Focus ${g.focusMinutes}/${g.focusGoalMinutes}m · Distraction ${g.combinedDistractionMinutes}/${g.distractionCapMinutes}m",
                                color = PaperNote.copy(alpha = 0.88f),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (overCap) {
                            Text("OVER", color = Color(0xFFF87171), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // 6. Tasks & Reminders Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Tasks & Reminders",
                                color = PaperNote,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                if (total == 0) "Nothing queued" else "$done of $total done",
                                color = MutedText,
                                fontSize = 11.sp,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ActionPill("+ Remind", LimeAccent, onClick = { showAddReminder = true })
                            ActionPill("Scan SMS", MutedText, onClick = onScanMessageReminders)
                        }
                    }

                    if (total > 0) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(FocusLine),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth(todoFrac.coerceIn(0f, 1f))
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(LimeAccent),
                            )
                        }
                    }

                    if (state.todos.isEmpty()) {
                        Text(
                            "Add a quick task below or tap + Remind for a timed alarm.",
                            color = MutedText,
                            fontSize = 12.sp,
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            state.todos.forEach { todo ->
                                val haptic = LocalHapticFeedback.current
                                val remClock = todo.remindAtMillis?.let {
                                    Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(reminderTimeFmt)
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(SurfaceElevated)
                                        .clickable {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onToggleTodo(todo)
                                        }
                                        .padding(horizontal = 11.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(18.dp)
                                            .clip(RoundedCornerShape(5.dp))
                                            .border(
                                                1.5.dp,
                                                if (todo.done) LimeAccent else MutedText.copy(alpha = 0.5f),
                                                RoundedCornerShape(5.dp),
                                            )
                                            .background(if (todo.done) LimeAccent else Color.Transparent),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (todo.done) {
                                            Text("✓", color = InkBg, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    Text(
                                        todo.title,
                                        color = if (todo.done) MutedText else PaperNote,
                                        fontSize = 13.sp,
                                        textDecoration = if (todo.done) TextDecoration.LineThrough else TextDecoration.None,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (remClock != null && !todo.done) {
                                        Text(
                                            remClock,
                                            color = LimeAccent,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Inline quick-add bar
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BasicTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            singleLine = true,
                            textStyle = TextStyle(color = PaperNote, fontSize = 13.sp),
                            cursorBrush = SolidColor(LimeAccent),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(SurfaceElevated)
                                .border(1.dp, FocusLine, RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            decorationBox = { inner ->
                                if (draft.isEmpty()) Text("Add a task…", color = MutedText, fontSize = 13.sp)
                                inner()
                            },
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (draft.isNotBlank()) LimeAccent else SurfaceElevated)
                                .clickable {
                                    if (draft.isNotBlank()) {
                                        onAddTodo(draft.trim(), "")
                                        draft = ""
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Text(
                                "Add",
                                color = if (draft.isNotBlank()) InkBg else MutedText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }

        // 7. Message-based Reminder Suggestions (when available)
        if (state.messageReminders.isNotEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "SUGGESTED FROM MESSAGES (${state.messageReminders.size})",
                                color = LimeAccent,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 1.sp,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "Rules →",
                                color = MutedText,
                                fontSize = 11.sp,
                                modifier = Modifier.clickable { onNavigate(Destination.LocalAi) },
                            )
                        }
                        state.messageReminders.take(5).forEach { sug ->
                            val whenStr = Instant.ofEpochMilli(sug.remindAtMillis)
                                .atZone(ZoneId.systemDefault())
                                .format(DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.US))
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(SurfaceElevated)
                                    .padding(horizontal = 11.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        sug.title,
                                        color = PaperNote,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text("${sug.source} · $whenStr", color = MutedText, fontSize = 10.sp)
                                }
                                Text(
                                    "Set",
                                    color = LimeAccent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clickable { onAcceptMessageReminder(sug.id) }
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                )
                                Text(
                                    "×",
                                    color = MutedText,
                                    fontSize = 15.sp,
                                    modifier = Modifier
                                        .clickable { onDismissMessageReminder(sug.id) }
                                        .padding(horizontal = 4.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionPill(label: String, color: Color, onClick: () -> Unit) {
    Text(
        text = label,
        color = color,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(SurfaceCard)
            .clickable { onClick() }
            .padding(horizontal = 11.dp, vertical = 6.dp),
    )
}

@Composable
private fun ScheduleMiniPill(
    role: String,
    title: String,
    time: String,
    modifier: Modifier = Modifier,
    highlight: Boolean = false,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(SurfaceElevated)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            role,
            color = if (highlight) LimeAccent else MutedText,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.9.sp,
        )
        Text(
            title,
            color = PaperNote,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (time.isNotEmpty()) {
            Text(time, color = MutedText, fontSize = 10.sp)
        }
    }
}

@Composable
private fun HomeGlanceTile(
    label: String,
    value: String,
    sub: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.clickable { onClick() },
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                label,
                color = MutedText,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.9.sp,
            )
            Text(
                value,
                color = accent,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Text(
                sub,
                color = MutedText,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AddReminderDialog(
    onDismiss: () -> Unit,
    onSave: (String, Long) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var preset by remember { mutableStateOf(0) } // 0=+15m, 1=+1h, 2=Tonight 9PM, 3=Tomorrow 9AM, 4=Custom HH:mm
    var customClock by remember { mutableStateOf("21:00") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceCard,
        title = { Text("Add Reminder", color = PaperNote, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Remind me to…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                val labels = listOf("In 15m", "In 1h", "Tonight 9 PM", "Tomorrow 9 AM", "Custom HH:mm")
                labels.chunked(2).forEachIndexed { rowIdx, pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pair.forEachIndexed { colIdx, lbl ->
                            val idx = rowIdx * 2 + colIdx
                            FilterChip(
                                selected = preset == idx,
                                onClick = { preset = idx },
                                label = { Text(lbl, fontSize = 11.sp) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                if (preset == 4) {
                    OutlinedTextField(
                        value = customClock,
                        onValueChange = { customClock = it.filter { ch -> ch.isDigit() || ch == ':' }.take(5) },
                        label = { Text("Time (24h, e.g. 18:30)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = MutedText) } },
        confirmButton = {
            TextButton(
                onClick = {
                    if (title.isBlank()) return@TextButton
                    val zone = ZoneId.systemDefault()
                    val now = LocalDateTime.now(zone)
                    val target = when (preset) {
                        0 -> now.plusMinutes(15)
                        1 -> now.plusHours(1)
                        2 -> LocalDate.now(zone).atTime(21, 0).let { if (it.isBefore(now)) it.plusDays(1) else it }
                        3 -> LocalDate.now(zone).plusDays(1).atTime(9, 0)
                        else -> {
                            val parts = customClock.split(":")
                            val h = (parts.getOrNull(0)?.toIntOrNull() ?: 21).coerceIn(0, 23)
                            val m = (parts.getOrNull(1)?.toIntOrNull() ?: 0).coerceIn(0, 59)
                            LocalDate.now(zone).atTime(h, m).let { if (it.isBefore(now)) it.plusDays(1) else it }
                        }
                    }
                    onSave(title.trim(), target.atZone(zone).toInstant().toEpochMilli())
                },
            ) { Text("Set", color = LimeAccent) }
        },
    )
}
