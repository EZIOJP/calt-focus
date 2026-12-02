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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calt.focus.data.CaltHubClient
import com.calt.focus.system.AppBlocker
import com.calt.focus.ui.CaltUiState
import com.calt.focus.ui.theme.LimeAccent
import com.calt.focus.ui.theme.MutedText
import com.calt.focus.ui.theme.PaperInk
import com.calt.focus.ui.theme.PaperNote
import com.calt.focus.ui.theme.SurfaceCard
import com.calt.focus.ui.theme.SurfaceElevated

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppBlockerCard(
    state: CaltUiState,
    onSyncProfiles: () -> Unit = {},
) {
    val ctx = LocalContext.current
    var enabled by remember { mutableStateOf(AppBlocker.isEnabled(ctx)) }
    var pillOn by remember { mutableStateOf(com.calt.focus.system.FocusPillNotifier.isEnabled(ctx)) }
    var a11yOn by remember { mutableStateOf(AppBlocker.isAccessibilityEnabled(ctx)) }
    val activeProfile = (state.focusNow?.blockerProfile?.ifBlank { null }
        ?: AppBlocker.currentMode(ctx).first).lowercase()
    var editingProfile by remember { mutableStateOf(if (activeProfile in AppBlocker.profileNames) activeProfile else "focus") }
    var blocked by remember(editingProfile) { mutableStateOf(AppBlocker.blockedPackagesFor(ctx, editingProfile)) }
    var showPicker by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("") }
    val apps = remember(showPicker) {
        if (showPicker) AppBlocker.installedLaunchableApps(ctx) else emptyList()
    }
    val activeCount = AppBlocker.blockedPackagesFor(ctx, activeProfile).size
    val blockingNow = activeCount > 0 && activeProfile != "free"

    Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Android App Blocker", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Timetable profile: ${AppBlocker.profileLabel(activeProfile).uppercase()} · " +
                            if (blockingNow) "Blocking $activeCount apps" else "All apps unlocked",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (blockingNow && enabled && a11yOn) LimeAccent else MutedText,
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = {
                        enabled = it
                        AppBlocker.setEnabled(ctx, it)
                        a11yOn = AppBlocker.isAccessibilityEnabled(ctx)
                        onSyncProfiles()
                    },
                )
            }

            Text(
                "Profiles switch automatically with your PC timetable (Focus, Bible, Bedtime, Strict, Free) and sync with the PC hub. " +
                    "Uses Accessibility only to read the foreground app package name.",
                style = MaterialTheme.typography.bodySmall,
                color = MutedText,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Persistent Focus Pill", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text(
                        "Silent status-bar pill during Focus/Bible/Bedtime blocks (clears in Free mode).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedText,
                    )
                }
                Switch(
                    checked = pillOn,
                    onCheckedChange = {
                        pillOn = it
                        com.calt.focus.system.FocusPillNotifier.setEnabled(ctx, it)
                        if (it) {
                            val (p, t, u) = AppBlocker.currentMode(ctx)
                            com.calt.focus.system.FocusPillNotifier.sync(ctx, p, t, u)
                        }
                    },
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AppBlocker.profileNames.forEach { prof ->
                    val count = AppBlocker.blockedPackagesFor(ctx, prof).size
                    val isLive = prof == activeProfile
                    FilterChip(
                        selected = editingProfile == prof,
                        onClick = {
                            editingProfile = prof
                            blocked = AppBlocker.blockedPackagesFor(ctx, prof)
                        },
                        label = {
                            Text(
                                "${AppBlocker.profileLabel(prof)} ($count)${if (isLive) " •" else ""}",
                                fontSize = 11.sp,
                            )
                        },
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = {
                        AppBlocker.openAccessibilitySettings(ctx)
                        a11yOn = AppBlocker.isAccessibilityEnabled(ctx)
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (a11yOn) "Accessibility: On" else "Enable Accessibility", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = { AppBlocker.openAppInfo(ctx) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Allow restricted", fontSize = 12.sp)
                }
            }

            if (!a11yOn) {
                Text(
                    "If Android greys out the Accessibility switch, tap Allow restricted → ⋮ (top right) → Allow restricted settings, then enable CALT Focus App Blocker.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFF59E0B),
                )
            }

            OutlinedButton(
                onClick = { showPicker = !showPicker },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    if (showPicker) "Hide app list"
                    else "Edit ${AppBlocker.profileLabel(editingProfile)} blocked apps (${blocked.size})",
                )
            }

            if (showPicker) {
                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    label = { Text("Filter installed apps") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                val q = filter.trim().lowercase()
                val shown = apps.filter {
                    q.isEmpty() || it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
                }.take(40)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    shown.forEach { app ->
                        val isSel = app.packageName in blocked
                        FilterChip(
                            selected = isSel,
                            onClick = {
                                blocked = AppBlocker.togglePackage(ctx, editingProfile, app.packageName)
                                onSyncProfiles()
                            },
                            label = { Text(app.label, fontSize = 11.sp) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SoftFocusScreen(
    state: CaltUiState,
    contentPadding: PaddingValues,
    onToggleSplice: (Boolean) -> Unit,
    onAnswerQuiz: (Boolean) -> Unit,
    onNextNote: () -> Unit,
) {
    val note = CaltHubClient.defaultNotes[state.activeNoteIndex % CaltHubClient.defaultNotes.size]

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
            AppBlockerCard(state = state)
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = PaperNote),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        text = "${note.topic.uppercase()} · #${note.tag.uppercase()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = PaperInk.copy(alpha = 0.65f),
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = note.line,
                        style = MaterialTheme.typography.titleLarge,
                        color = PaperInk,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SurfaceElevated),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "MICRO-QUIZ (${state.quizzesCorrect}/${state.quizzesAnswered} right)",
                        style = MaterialTheme.typography.labelSmall,
                        color = LimeAccent,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = note.question,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(10.dp))
                    note.options.forEachIndexed { idx, opt ->
                        OutlinedButton(
                            onClick = { onAnswerQuiz(idx == note.correctIndex) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp),
                        ) {
                            Text(opt)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onNextNote, modifier = Modifier.fillMaxWidth()) {
                        Text("Skip to next note")
                    }
                    if (state.lastActionMessage.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            state.lastActionMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = LimeAccent,
                        )
                    }
                }
            }
        }
    }
}
