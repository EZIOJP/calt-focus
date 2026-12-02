package com.calt.focus.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calt.focus.capture.ReviewCard
import com.calt.focus.capture.TimelineEvent
import com.calt.focus.ui.CaltUiState
import com.calt.focus.ui.theme.FocusLine
import com.calt.focus.ui.theme.LimeAccent
import com.calt.focus.ui.theme.MutedText
import com.calt.focus.ui.theme.PaperNote
import com.calt.focus.ui.theme.SurfaceCard
import com.calt.focus.ui.theme.WarmSand
import java.time.LocalDate
import java.time.ZoneId

/** Every item the phone parsed, with its source and whether a rule or the AI produced it. */
@Composable
fun TrackerScreen(
    state: CaltUiState,
    contentPadding: PaddingValues,
    onSaveEvent: (String, String, Double?) -> Unit,
    onDeleteEvent: (String) -> Unit,
    onDeleteCard: (String) -> Unit,
) {
    val events = state.timelineEvents
    val cards = state.reviewCards
    val monthStart = LocalDate.now().withDayOfMonth(1)
    val thisMonth = events.filter { ev ->
        java.time.Instant.ofEpochMilli(ev.startTimeMillis).atZone(ZoneId.systemDefault()).toLocalDate() >= monthStart
    }
    val monthTotal = thisMonth.sumOf { it.amountInr ?: 0.0 }
    val aiCount = events.count { viaOf(it) == "AI" } + cards.count { it.via == "ai" }
    val ruleCount = events.count { viaOf(it) == "Rule" } + cards.count { it.via == "rule" }
    val bySource = events.groupingBy { it.source.label }.eachCount()
    val byCategory = thisMonth.groupBy { it.category.label }
        .mapValues { (_, v) -> v.sumOf { it.amountInr ?: 0.0 } }
        .toList()
        .sortedByDescending { it.second }
    var editing by remember { mutableStateOf<TimelineEvent?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(contentPadding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("This month", color = MutedText, fontSize = 11.sp)
                    Text("₹${"%.0f".format(monthTotal)}", color = PaperNote, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${thisMonth.size} spends · ${events.size} total · $ruleCount by rule · $aiCount by AI",
                        color = MutedText,
                        fontSize = 12.sp,
                    )
                    if (bySource.isNotEmpty()) {
                        Text(
                            "Sources: " + bySource.entries.joinToString(" · ") { "${it.key} ${it.value}" },
                            color = MutedText,
                            fontSize = 11.sp,
                        )
                    }
                    if (byCategory.isNotEmpty()) {
                        HorizontalDivider(color = FocusLine)
                        byCategory.take(5).forEach { (label, total) ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(label, color = PaperNote, fontSize = 12.sp)
                                Text("₹${"%.0f".format(total)}", color = LimeAccent, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }

        item {
            Text("Spends (tap to edit)", color = MutedText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        if (events.isEmpty()) {
            item { Text("No spends parsed yet.", color = MutedText, fontSize = 12.sp) }
        } else {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        events.take(200).forEachIndexed { index, ev ->
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { editing = ev }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        (ev.amountInr?.let { "₹${"%.0f".format(it)} · " } ?: "") + ev.title,
                                        color = PaperNote,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        viaOf(ev),
                                        color = if (viaOf(ev) == "AI") LimeAccent else WarmSand,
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
                            if (index != minOf(events.size, 200) - 1) HorizontalDivider(color = FocusLine)
                        }
                    }
                }
            }
        }

        item {
            Text("Classified log (${cards.size})", color = MutedText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        if (cards.isNotEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        cards.take(100).forEachIndexed { index, card ->
                            LogRow(card, onDeleteCard)
                            if (index != minOf(cards.size, 100) - 1) HorizontalDivider(color = FocusLine)
                        }
                    }
                }
            }
        }
    }

    editing?.let { ev ->
        EditSpendDialog(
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

@Composable
private fun LogRow(card: ReviewCard, onDelete: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(card.title, color = PaperNote, fontWeight = FontWeight.Medium, fontSize = 13.sp)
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
        TextButton(onClick = { onDelete(card.id) }) { Text("Delete", fontSize = 12.sp) }
    }
}

@Composable
private fun EditSpendDialog(
    event: TimelineEvent,
    onDismiss: () -> Unit,
    onSave: (String, Double?) -> Unit,
    onDelete: () -> Unit,
) {
    var title by remember(event.id) { mutableStateOf(event.title) }
    var amount by remember(event.id) { mutableStateOf(event.amountInr?.let { "%.0f".format(it) }.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit spend") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true)
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it.filter { c -> c.isDigit() || c == '.' } },
                    label = { Text("Amount (₹, blank = none)") },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(title, amount.toDoubleOrNull()) }) { Text("Save") }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onDelete) { Text("Delete") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

private fun viaOf(ev: TimelineEvent): String = if (ev.metadata["via"] == "ai") "AI" else "Rule"
