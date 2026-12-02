package com.calt.focus.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class PlannerFilter(val label: String) {
    ACTIVE("Active"),
    DONE("Done"),
    ALL("All"),
}

private val plannerTimeFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

@Composable
fun AssistantScreen(
    state: CaltUiState,
    contentPadding: PaddingValues,
    onAdd: (String, String) -> Unit,
    onToggle: (TodoItem) -> Unit,
    onBrainAsk: (String) -> Unit = {},
    onBrainImport: (Uri) -> Unit = {},
    onBrainScanInbox: () -> Unit = {},
    onBrainAccept: (String) -> Unit = {},
    onBrainDismiss: (String) -> Unit = {},
    onBrainBench: (Boolean) -> Unit = {},
) {
    var filter by remember { mutableStateOf(PlannerFilter.ACTIVE) }
    var showAddDialog by remember { mutableStateOf(false) }

    val now = LocalTime.now()
    val nowMin = now.hour * 60 + now.minute
    val blocksDone = state.blocks.count { it.endMinutes <= nowMin }
    val todosDone = state.todos.count { it.done }
    val todosActive = state.todos.count { !it.done }
    val mealsTarget = 4

    val shownTodos = remember(state.todos, filter) {
        when (filter) {
            PlannerFilter.ACTIVE -> state.todos.filter { !it.done }
            PlannerFilter.DONE -> state.todos.filter { it.done }
            PlannerFilter.ALL -> state.todos
        }
    }

    if (showAddDialog) {
        AddPlannerTaskDialog(
            onDismiss = { showAddDialog = false },
            onAdd = { title, time ->
                onAdd(title, time)
                showAddDialog = false
            },
        )
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = contentPadding.calculateTopPadding()),
            contentPadding = PaddingValues(
                start = 14.dp,
                end = 14.dp,
                top = 8.dp,
                bottom = contentPadding.calculateBottomPadding() + 84.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Hero Today's Progress Card
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "TODAY'S PLAN",
                                    color = MutedText,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 1.1.sp,
                                )
                                Text(
                                    if (todosActive == 0) "All tasks clear" else "$todosActive active task${if (todosActive == 1) "" else "s"}",
                                    color = PaperNote,
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Text(
                                if (state.hubReachable) "Hub synced" else "Offline",
                                color = if (state.hubReachable) LimeAccent else MutedText,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(SurfaceElevated)
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }

                        PlannerProgressBar(
                            label = "Tasks",
                            done = todosDone,
                            total = state.todos.size,
                            color = LimeAccent,
                        )
                        PlannerProgressBar(
                            label = "Timetable blocks",
                            done = blocksDone,
                            total = state.blocks.size,
                            color = FocusTeal,
                        )
                        PlannerProgressBar(
                            label = "Meals logged",
                            done = state.meals.size.coerceAtMost(mealsTarget),
                            total = mealsTarget,
                            color = Color(0xFF34D399),
                        )

                        if (state.lastActionMessage.isNotBlank()) {
                            Text(state.lastActionMessage, color = LimeAccent, fontSize = 11.sp)
                        }
                    }
                }
            }

            if (com.calt.focus.brain.AiSwitch.ON_DEVICE_AI) {
                item {
                    BrainPanel(
                        state = state,
                        onAsk = onBrainAsk,
                        onImport = onBrainImport,
                        onScanInbox = onBrainScanInbox,
                        onAccept = onBrainAccept,
                        onDismiss = onBrainDismiss,
                        onBench = onBrainBench,
                    )
                }
            }

            // 2. Segmented Filter Bar (Active | Done | All)
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(SurfaceCard)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PlannerFilter.entries.forEach { tab ->
                        val selected = filter == tab
                        val count = when (tab) {
                            PlannerFilter.ACTIVE -> todosActive
                            PlannerFilter.DONE -> todosDone
                            PlannerFilter.ALL -> state.todos.size
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) SurfaceElevated else Color.Transparent)
                                .clickable { filter = tab }
                                .padding(vertical = 9.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "${tab.label} ($count)",
                                color = if (selected) PaperNote else MutedText,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            )
                        }
                    }
                }
            }

            // 3. Task List
            if (shownTodos.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                when (filter) {
                                    PlannerFilter.ACTIVE -> "No active tasks"
                                    PlannerFilter.DONE -> "Nothing completed yet"
                                    PlannerFilter.ALL -> "Your planner is empty"
                                },
                                color = PaperNote,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                "Tap + to add a task or timed reminder. Accepted job mail and message reminders also land here.",
                                color = MutedText,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
            } else {
                items(shownTodos, key = { it.id }) { todo ->
                    val haptic = LocalHapticFeedback.current
                    val remTime = todo.remindAtMillis?.let {
                        Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(plannerTimeFmt)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(SurfaceCard)
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onToggle(todo)
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .border(
                                    1.5.dp,
                                    if (todo.done) LimeAccent else MutedText.copy(alpha = 0.5f),
                                    RoundedCornerShape(6.dp),
                                )
                                .background(if (todo.done) LimeAccent else Color.Transparent),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (todo.done) {
                                Text("✓", color = InkBg, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                todo.title,
                                color = if (todo.done) MutedText else PaperNote,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                textDecoration = if (todo.done) TextDecoration.LineThrough else TextDecoration.None,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (remTime != null) {
                                Text(
                                    "Reminder · $remTime",
                                    color = if (todo.done) MutedText else LimeAccent,
                                    fontSize = 11.sp,
                                )
                            }
                        }
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = { showAddDialog = true },
            containerColor = LimeAccent,
            contentColor = InkBg,
            shape = CircleShape,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = contentPadding.calculateBottomPadding() + 18.dp),
        ) {
            Icon(Icons.Default.Add, contentDescription = "Add task")
        }
    }
}

@Composable
private fun PlannerProgressBar(label: String, done: Int, total: Int, color: Color) {
    val frac = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = PaperNote, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(
                if (total <= 0) "—" else "$done / $total",
                color = MutedText,
                fontSize = 12.sp,
            )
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
                    .fillMaxWidth(frac)
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(color),
            )
        }
    }
}

@Composable
private fun AddPlannerTaskDialog(
    onDismiss: () -> Unit,
    onAdd: (String, String) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var time by remember { mutableStateOf("") }
    val presets = listOf("None" to "", "09:00" to "09:00", "18:00" to "18:00", "21:00" to "21:00")

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceCard,
        title = { Text("Add task", color = PaperNote, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("What needs to get done?") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Quick reminder time", color = MutedText, fontSize = 11.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    presets.forEach { (lbl, value) ->
                        FilterChip(
                            selected = time == value,
                            onClick = { time = value },
                            label = { Text(lbl, fontSize = 11.sp) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                OutlinedTextField(
                    value = time,
                    onValueChange = { time = it.filter { c -> c.isDigit() || c == ':' }.take(5) },
                    label = { Text("Custom HH:mm (optional)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = MutedText) } },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank(),
                onClick = { onAdd(title.trim(), time.trim()) },
            ) { Text("Add", color = LimeAccent) }
        },
    )
}

@Composable
private fun BrainPanel(
    state: CaltUiState,
    onAsk: (String) -> Unit,
    onImport: (Uri) -> Unit,
    onScanInbox: () -> Unit,
    onAccept: (String) -> Unit,
    onDismiss: (String) -> Unit,
    onBench: (Boolean) -> Unit,
) {
    var prompt by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImport(uri)
    }
    Card(colors = CardDefaults.cardColors(containerColor = SurfaceCard), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("CALT brain", fontWeight = FontWeight.SemiBold)
            Text(
                if (state.brainModelReady) {
                    "On-device model ready. Works offline."
                } else {
                    "Import the CALT model file (qwen3-0.6b.litertlm) to turn the brain on."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MutedText,
            )
            if (!state.brainModelReady) {
                OutlinedButton(
                    onClick = { picker.launch(arrayOf("*/*")) },
                    enabled = !state.brainBusy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Import model file") }
            } else {
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = { Text("Tell CALT what to do") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = !state.brainBusy,
                )
                Button(
                    onClick = {
                        onAsk(prompt)
                        prompt = ""
                    },
                    enabled = prompt.isNotBlank() && !state.brainBusy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (state.brainBusy) "Thinking…" else "Ask CALT") }
            }
            if (state.brainAnswer.isNotBlank()) {
                Text(state.brainAnswer, color = LimeAccent, style = MaterialTheme.typography.bodyMedium)
            }
            if (state.brainModelReady) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (state.brainInboxPending > 0) "${state.brainInboxPending} waiting" else "None waiting",
                        color = MutedText,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = onScanInbox,
                        enabled = !state.brainBusy && state.brainInboxPending > 0,
                    ) { Text("Check") }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onBench(true) }, enabled = !state.brainBusy, modifier = Modifier.weight(1f)) { Text("Quick (21)") }
                    OutlinedButton(onClick = { onBench(false) }, enabled = !state.brainBusy, modifier = Modifier.weight(1f)) { Text("Full (105)") }
                }
            }
            state.brainFindings.forEach { f ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(f.title, color = PaperNote, modifier = Modifier.weight(1f))
                    TextButton(onClick = { onAccept(f.id) }) { Text("Add") }
                    TextButton(onClick = { onDismiss(f.id) }) { Text("Skip") }
                }
            }
        }
    }
}
