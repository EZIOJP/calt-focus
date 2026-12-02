package com.calt.focus.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calt.focus.capture.InputEntry
import com.calt.focus.capture.ReviewCard
import com.calt.focus.capture.TimelineEvent
import com.calt.focus.data.Destination
import com.calt.focus.ui.CaltUiState
import com.calt.focus.ui.theme.FocusLine
import com.calt.focus.ui.theme.LimeAccent
import com.calt.focus.ui.theme.MutedText
import com.calt.focus.ui.theme.PaperNote
import com.calt.focus.ui.theme.SurfaceCard
import com.calt.focus.ui.theme.SurfaceElevated
import com.calt.focus.ui.theme.WarmSand
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class RulesTab(val label: String) {
    INPUTS("Inputs"),
    SPENDS("Edit Spends"),
    SUMMARY("Summary"),
}

private enum class RuleFilter(val label: String) {
    ALL("All"),
    SPEND("To Spend"),
    PLANNER("To Planner"),
    NOT_MATCHED("Not matched"),
}

/**
 * Unified Rules & Tracker page:
 * - Inputs: every SMS, allowed app notification and Gmail mail read by rules, its verdict and destination page.
 * - Edit Spends: every parsed spend event, tappable to edit title/amount or delete.
 * - Summary: monthly parsed totals, source counts, top categories, and classified log.
 */
@Composable
fun LocalAiScreen(
    state: CaltUiState,
    contentPadding: PaddingValues,
    onCheck: () -> Unit,
    onAccept: (String) -> Unit,
    onSkip: (String) -> Unit,
    onOpen: (Destination) -> Unit,
    onSaveEvent: (String, String, Double?) -> Unit = { _, _, _ -> },
    onDeleteEvent: (String) -> Unit = {},
    onDeleteCard: (String) -> Unit = {},
) {
    val log = state.inputLog
    val events = state.timelineEvents
    val cards = state.reviewCards
    // AI suggestions from earlier runs are hidden while the on-device AI is off.
    val waiting = cards.filter {
        it.pending && (com.calt.focus.brain.AiSwitch.ON_DEVICE_AI || it.via != "ai")
    }

    var activeTab by remember { mutableStateOf(RulesTab.INPUTS) }
    var filter by remember { mutableStateOf(RuleFilter.ALL) }
    var spendQuery by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<TimelineEvent?>(null) }

    val shownInputs = log.filter { entry ->
        when (filter) {
            RuleFilter.ALL -> true
            RuleFilter.SPEND -> "Spend" in entry.pages
            RuleFilter.PLANNER -> "Planner" in entry.pages
            RuleFilter.NOT_MATCHED -> entry.kinds.isEmpty()
        }
    }

    val monthStart = LocalDate.now().withDayOfMonth(1)
    val thisMonth = remember(events) {
        events.filter { ev ->
            Instant.ofEpochMilli(ev.startTimeMillis).atZone(ZoneId.systemDefault()).toLocalDate() >= monthStart
        }
    }
    val monthTotal = remember(thisMonth) { thisMonth.sumOf { it.amountInr ?: 0.0 } }
    val bySource = remember(events) { events.groupingBy { it.source.label }.eachCount() }
    val byCategory = remember(thisMonth) {
        thisMonth.groupBy { it.category.label }
            .mapValues { (_, v) -> v.sumOf { it.amountInr ?: 0.0 } }
            .toList()
            .sortedByDescending { it.second }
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
        // Compact Hero Header
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Every SMS, allowed notification and Gmail mail read by rules appears here before landing on Spend or Planner.",
                        color = MutedText,
                        fontSize = 12.sp,
                    )
                    Text(countsLine(log), color = PaperNote, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(gmailLine(state), color = MutedText, fontSize = 11.sp, modifier = Modifier.weight(1f))
                        Text("Rules only", color = LimeAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                    if (com.calt.focus.brain.AiSwitch.ON_DEVICE_AI) {
                        Button(
                            onClick = onCheck,
                            enabled = !state.brainBusy && state.brainModelReady && state.brainInboxPending > 0,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (state.brainBusy) "Reading…" else "Check waiting")
                        }
                    }
                }
            }
        }

        // Segmented Tabs: Inputs | Edit Spends | Summary
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(SurfaceCard)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                RulesTab.entries.forEach { tab ->
                    val selected = activeTab == tab
                    val suffix = when (tab) {
                        RulesTab.INPUTS -> if (log.isNotEmpty()) " (${log.size})" else ""
                        RulesTab.SPENDS -> if (events.isNotEmpty()) " (${events.size})" else ""
                        RulesTab.SUMMARY -> ""
                    }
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
                            tab.label + suffix,
                            color = if (selected) PaperNote else MutedText,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        when (activeTab) {
            RulesTab.INPUTS -> {
                if (waiting.isNotEmpty()) {
                    item { SectionLabel("WAITING FOR YOU (${waiting.size})") }
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column {
                                waiting.forEachIndexed { index, card ->
                                    ReviewRow(card, onAccept, onSkip)
                                    if (index != waiting.lastIndex) {
                                        HorizontalDivider(color = FocusLine)
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        RuleFilter.entries.forEach { option ->
                            FilterChip(
                                selected = filter == option,
                                onClick = { filter = option },
                                label = { Text(option.label, fontSize = 12.sp) },
                            )
                        }
                    }
                }

                when {
                    log.isEmpty() -> item {
                        Text(
                            "No inputs yet. Bank SMS, allowed app notifications and Gmail mail appear here as they arrive.",
                            color = MutedText,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                    shownInputs.isEmpty() -> item {
                        Text(
                            "Nothing in this filter yet.",
                            color = MutedText,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                    else -> items(shownInputs, key = { it.id }) { entry ->
                        InputLogRow(entry, onOpen)
                    }
                }
            }

            RulesTab.SPENDS -> {
                item {
                    OutlinedTextField(
                        value = spendQuery,
                        onValueChange = { spendQuery = it },
                        placeholder = { Text("Search parsed spends to edit or delete…", fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                val q = spendQuery.trim().lowercase(Locale.US)
                val filteredEvents = events.filter { ev ->
                    q.isEmpty() ||
                        ev.title.lowercase(Locale.US).contains(q) ||
                        ev.source.label.lowercase(Locale.US).contains(q) ||
                        ev.category.label.lowercase(Locale.US).contains(q)
                }.take(200)

                if (filteredEvents.isEmpty()) {
                    item {
                        Text(
                            if (events.isEmpty()) "No spends parsed yet." else "No matching parsed spends.",
                            color = MutedText,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                } else {
                    items(filteredEvents, key = { it.id }) { ev ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().clickable { editing = ev },
                        ) {
                            Column(
                                Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        (ev.amountInr?.let { "₹${"%,.0f".format(Locale.US, it)} · " } ?: "") + ev.title,
                                        color = PaperNote,
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        if (ev.metadata["via"] == "ai") "AI" else "Rule",
                                        color = if (ev.metadata["via"] == "ai") LimeAccent else WarmSand,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                                Text(
                                    "${ev.source.label} · ${ev.category.label} · ${ev.clockLabel()}" +
                                        if (ev.metadata["edited"] == "true") " · edited" else "",
                                    color = MutedText,
                                    fontSize = 11.sp,
                                )
                            }
                        }
                    }
                }
            }

            RulesTab.SUMMARY -> {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("PARSED THIS MONTH", color = MutedText, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
                            Text("₹${"%,.0f".format(Locale.US, monthTotal)}", color = PaperNote, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "${thisMonth.size} events this month · ${events.size} stored total",
                                color = MutedText,
                                fontSize = 12.sp,
                            )
                            if (bySource.isNotEmpty()) {
                                Text(
                                    "Sources: " + bySource.entries.joinToString(" · ") { "${it.key} ${it.value}" },
                                    color = LimeAccent,
                                    fontSize = 11.sp,
                                )
                            }
                            if (byCategory.isNotEmpty()) {
                                HorizontalDivider(color = FocusLine)
                                byCategory.take(6).forEach { (label, total) ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(label, color = PaperNote, fontSize = 13.sp)
                                        Text("₹${"%,.0f".format(Locale.US, total)}", color = LimeAccent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                            }
                        }
                    }
                }

                if (cards.isNotEmpty()) {
                    item { SectionLabel("CLASSIFIED LOG (${cards.size})") }
                    items(cards.take(80), key = { "c-${it.id}" }) { card ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(card.title, color = PaperNote, fontWeight = FontWeight.Medium, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${card.kind.lowercase().replaceFirstChar { it.uppercase() }} · ${card.source} · ${if (card.pending) "waiting" else "added"}",
                                        color = MutedText,
                                        fontSize = 11.sp,
                                    )
                                }
                                Text(
                                    if (card.via == "ai") "AI" else "Rule",
                                    color = if (card.via == "ai") LimeAccent else WarmSand,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                TextButton(onClick = { onDeleteCard(card.id) }) { Text("Delete", fontSize = 12.sp) }
                            }
                        }
                    }
                }
            }
        }
    }

    editing?.let { ev ->
        EditParsedSpendDialog(
            event = ev,
            onDismiss = { editing = null },
            onSave = { title, amount ->
                onSaveEvent(ev.id, title, amount)
                editing = null
            },
            onDelete = {
                onDeleteEvent(ev.id)
                editing = null
            },
        )
    }
}

private fun countsLine(log: List<InputEntry>): String {
    val spend = log.count { "Spend" in it.pages }
    val planner = log.count { "Planner" in it.pages }
    val notMatched = log.count { it.kinds.isEmpty() }
    return "${log.size} read · $spend to Spend · $planner to Planner · $notMatched not matched"
}

private fun gmailLine(state: CaltUiState): String = when {
    state.gmailEmail.isBlank() -> "Gmail connects from Spend, then syncs on its own"
    state.gmailLane.isBlank() -> "Gmail linked"
    else -> "Gmail · ${state.gmailLane}"
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        color = MutedText,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.8.sp,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}

@Composable
private fun InputLogRow(entry: InputEntry, onOpen: (Destination) -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    entry.sender,
                    color = PaperNote,
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(timeLabel(entry.atMillis), color = MutedText, fontSize = 11.sp)
            }
            Text("${entry.channel} · ${entry.reason}", color = MutedText, fontSize = 11.sp)
            if (entry.text.isNotBlank()) {
                Text(
                    entry.text,
                    color = PaperNote,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (entry.pages.isEmpty()) {
                    Text(
                        "Not routed · no rule matched",
                        color = MutedText,
                        fontSize = 11.sp,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Text(
                        "→ " + entry.pages.joinToString(" + "),
                        color = LimeAccent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    entry.pages.forEach { page ->
                        TextButton(onClick = { onOpen(destinationFor(page)) }) {
                            Text("Open $page", fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

private fun destinationFor(page: String): Destination = when (page) {
    "Spend" -> Destination.Spend
    else -> Destination.Assistant
}

private fun timeLabel(atMillis: Long): String =
    Instant.ofEpochMilli(atMillis)
        .atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("dd MMM · HH:mm", Locale.US))

@Composable
private fun ReviewRow(
    card: ReviewCard,
    onAccept: (String) -> Unit,
    onSkip: (String) -> Unit,
) {
    Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val amount = card.amountInr?.let { "₹${"%.0f".format(it)} · " }.orEmpty()
                Text(
                    amount + card.title,
                    color = PaperNote,
                    fontWeight = FontWeight.Medium,
                    style = MaterialTheme.typography.bodyMedium,
                )
                val kind = when (card.kind) {
                    "SPEND" -> "Spend"
                    "CLASS" -> "Class"
                    else -> "Reminder"
                }
                val whenLabel = if (card.remindAtMillis > 0L) " · " + timeLabel(card.remindAtMillis).takeLast(5) else ""
                Text("$kind · ${card.source}$whenLabel", color = MutedText, fontSize = 11.sp)
                if (card.detail.isNotBlank()) {
                    Text(card.detail, color = MutedText, fontSize = 11.sp)
                }
            }
            Text(
                if (card.via == "ai") "✦" else "Rule",
                color = if (card.via == "ai") LimeAccent else WarmSand,
                fontSize = if (card.via == "ai") 18.sp else 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onAccept(card.id) }) {
                Text(
                    when (card.kind) {
                        "SPEND" -> "Log spend"
                        "CLASS" -> "Add class"
                        else -> "Add reminder"
                    },
                )
            }
            OutlinedButton(onClick = { onSkip(card.id) }) { Text("Skip") }
        }
    }
}

@Composable
private fun EditParsedSpendDialog(
    event: TimelineEvent,
    onDismiss: () -> Unit,
    onSave: (String, Double?) -> Unit,
    onDelete: () -> Unit,
) {
    var title by remember(event.id) { mutableStateOf(event.title) }
    var amount by remember(event.id) { mutableStateOf(event.amountInr?.let { "%.0f".format(it) }.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceCard,
        title = { Text("Edit parsed spend", color = PaperNote, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it.filter { c -> c.isDigit() || c == '.' } },
                    label = { Text("Amount (₹, blank = none)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(title, amount.toDoubleOrNull()) }) { Text("Save") }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = onDelete) { Text("Delete", color = Color(0xFFE05252)) }
                TextButton(onClick = onDismiss) { Text("Cancel", color = MutedText) }
            }
        },
    )
}
