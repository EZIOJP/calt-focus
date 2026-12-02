package com.calt.focus.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.calt.focus.capture.EventCategory
import com.calt.focus.capture.TimelineEvent
import com.calt.focus.ui.CaltUiState
import com.calt.focus.ui.theme.EmberAccent
import com.calt.focus.ui.theme.LimeAccent
import com.calt.focus.ui.theme.MutedText
import com.calt.focus.ui.theme.SkyAccent
import com.calt.focus.ui.theme.SurfaceCard
import com.calt.focus.ui.theme.WarmSand
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutoLogScreen(
    state: CaltUiState,
    contentPadding: PaddingValues,
    onOpenListenerSettings: () -> Unit,
    onRefreshEvents: () -> Unit,
    onSimulateEvent: (EventCategory) -> Unit,
) {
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
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        "Automatic Calendar Capture",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Listens to Swiggy/Zomato, GPay/PhonePe/Paytm, and IRCTC/ixigo notifications with 10-minute deduplication — no READ_SMS needed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedText,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = onOpenListenerSettings) {
                            Text(
                                if (state.hasNotificationListenerAccess) "Listener Active" else "Enable Listener"
                            )
                        }
                        OutlinedButton(onClick = onRefreshEvents) {
                            Text("Refresh")
                        }
                    }
                }
            }
        }

        item {
            Text(
                "TEST PARSER & DEDUP ENGINE",
                style = MaterialTheme.typography.labelSmall,
                color = MutedText,
            )
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(
                    onClick = { onSimulateEvent(EventCategory.PAYMENT) },
                    label = { Text("+ Sample UPI ₹240") },
                )
                AssistChip(
                    onClick = { onSimulateEvent(EventCategory.FOOD_ORDER) },
                    label = { Text("+ Sample Swiggy ₹340") },
                )
                AssistChip(
                    onClick = { onSimulateEvent(EventCategory.TRAIN_JOURNEY) },
                    label = { Text("+ Sample IRCTC Train") },
                )
            }
        }

        if (state.timelineEvents.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "No captured payments, Swiggy orders, or train bookings yet. Enable Notification Access or tap a sample chip above.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MutedText,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else {
            items(state.timelineEvents, key = { it.id }) { ev ->
                CapturedEventCard(ev)
            }
        }
    }
}

@Composable
private fun CapturedEventCard(ev: TimelineEvent) {
    val accent = when (ev.category) {
        EventCategory.PAYMENT -> LimeAccent
        EventCategory.FOOD_ORDER -> WarmSand
        EventCategory.TRAIN_JOURNEY -> SkyAccent
        EventCategory.SHOPPING -> WarmSand
        else -> LimeAccent
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "${ev.category.label.uppercase()} · ${ev.clockLabel()} · ${ev.source.label}",
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                )
                Spacer(Modifier.height(2.dp))
                Text(ev.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                val meta = ev.metadata["pnr"]?.let { "PNR $it" }
                    ?: ev.metadata["summary"]?.take(64).orEmpty()
                if (meta.isNotBlank()) {
                    Text(meta, style = MaterialTheme.typography.bodySmall, color = MutedText)
                }
            }
            if (ev.amountInr != null) {
                Text(
                    text = String.format(Locale.US, "₹%.0f", ev.amountInr),
                    style = MaterialTheme.typography.titleMedium,
                    color = EmberAccent,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
