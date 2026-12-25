package com.calt.focus.ui.screens

import android.app.Activity
import android.content.ClipboardManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import com.calt.focus.system.AppBlocker
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.calt.focus.ui.CaltUiState
import com.calt.focus.ui.theme.LimeAccent
import com.calt.focus.ui.theme.MutedText
import com.calt.focus.ui.theme.SurfaceCard
import com.calt.focus.ui.theme.CaltThemes

@Composable
fun HubSettingsScreen(
    state: CaltUiState,
    contentPadding: PaddingValues,
    onSaveHub: (String, String, String) -> Unit,
    onRequestUsageAccess: () -> Unit,
    onRequestNotifications: () -> Unit,
    onEnableVault: (String) -> Unit,
    onDisableVault: () -> Unit,
    onLockVault: () -> Unit,
    onSelectPreset: (String) -> Unit,
    onThemeDark: (Boolean) -> Unit,
    onSelectBackground: (String) -> Unit,
    onBgIntensity: (Float) -> Unit,
    onContourStyle: (com.calt.focus.ui.theme.ContourStyle) -> Unit,
    onNavMode: (String) -> Unit,
    onDriveBackup: (String, Boolean) -> Unit,
    onDriveSyncRules: (String) -> Unit = { _ -> },
    onUpdateBreakRules: (com.calt.focus.system.SharedBreakRules) -> Unit = {},
    onUpdateGamingRules: (com.calt.focus.system.SharedGamingRules) -> Unit = {},
    onStartPc: () -> Unit = {},
    onPcControl: (String) -> Unit = {},
    onPushClipboard: () -> Unit = {},
    onPushClipboardImage: (Uri) -> Unit = {},
    onPullClipboard: () -> Unit = {},
    onSyncBlockerProfiles: () -> Unit = {},
    onSyncHealthConnect: () -> Unit = {},
) {
    var url by remember(state.hubConfig.baseUrl) { mutableStateOf(state.hubConfig.baseUrl) }
    var localUrl by remember(state.hubConfig.localBaseUrl) { mutableStateOf(state.hubConfig.localBaseUrl) }
    var key by remember(state.hubConfig.ingestKey) { mutableStateOf(state.hubConfig.ingestKey) }
    var passphrase by remember { mutableStateOf("") }
    var drivePass by remember { mutableStateOf("") }
    val ctx = LocalContext.current
    val activity = ctx as? Activity
    var qrStatus by remember { mutableStateOf("") }
    fun scanPairQr() {
        val scanner = GmsBarcodeScanning.getClient(ctx)
        scanner.startScan()
            .addOnSuccessListener { barcode ->
                val raw = barcode.rawValue.orEmpty()
                val uri = runCatching { Uri.parse(raw) }.getOrNull()
                val parsedUrl = uri?.getQueryParameter("url").orEmpty()
                val parsedKey = uri?.getQueryParameter("key").orEmpty()
                if (parsedUrl.startsWith("http")) {
                    url = parsedUrl
                    if (parsedKey.isNotBlank()) key = parsedKey
                    onSaveHub(parsedUrl, localUrl, parsedKey.ifBlank { key })
                    qrStatus = "Paired with $parsedUrl"
                } else {
                    qrStatus = "Not a CALT Focus pairing QR"
                }
            }
            .addOnFailureListener { qrStatus = "QR scan failed: ${it.localizedMessage ?: "cancelled"}" }
    }
    // Backups go to the PC hub over Tailscale/Wi-Fi: no Google account or sign-in involved.
    fun startDrive(mode: String) {
        val p = drivePass
        drivePass = ""
        when (mode) {
            "rules" -> onDriveSyncRules(p)
            "restore" -> onDriveBackup(p, true)
            else -> onDriveBackup(p, false)
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = contentPadding.calculateTopPadding()),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 2.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            SetupHealthCard(
                state = state,
                blockerReady = AppBlocker.ready(ctx),
                onRequestUsage = onRequestUsageAccess,
                onRequestNotif = onRequestNotifications,
                onSetupBlocker = { AppBlocker.setup(ctx) },
                onScanQr = { scanPairQr() },
            )
        }
        item(key = "leg-camera") { LegCameraCard(state.hubConfig.baseUrl) }
        item(key = "scale-log") { ScaleLogCard(state.hubConfig) }
        item {
            val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
                if (uri != null) onPushClipboardImage(uri)
            }
            PcRemoteCard(
                onStartPc = onStartPc,
                onPcControl = onPcControl,
                onPushClipboard = onPushClipboard,
                onPushPhoto = {
                    photoPicker.launch(
                        androidx.activity.result.PickVisualMediaRequest(
                            ActivityResultContracts.PickVisualMedia.ImageOnly,
                        ),
                    )
                },
                onPullClipboard = onPullClipboard,
            )
        }
        item {
            AppearanceCard(
                state = state,
                onSelectPreset = onSelectPreset,
                onThemeDark = onThemeDark,
                onSelectBackground = onSelectBackground,
                onBgIntensity = onBgIntensity,
                onContourStyle = onContourStyle,
                onNavMode = onNavMode,
            )
        }
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Calt Focus Hub Connection", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Tries Local Wi-Fi first (works even with Tailscale off), then automatically falls back to Tailscale when away from home.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedText,
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = localUrl,
                        onValueChange = { localUrl = it },
                        label = { Text("Local Wi-Fi URL (auto-tried first)") },
                        placeholder = { Text("http://192.168.0.110:8767") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text("Tailscale / Fallback URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = key,
                        onValueChange = { key = it },
                        label = { Text("Wearable / Hub Key") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { onSaveHub(url, localUrl, key) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Save & Test")
                        }
                        OutlinedButton(
                            onClick = { scanPairQr() },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Scan PC QR")
                        }
                    }
                    if (qrStatus.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(qrStatus, style = MaterialTheme.typography.bodySmall, color = LimeAccent)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        state.hubStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.hubReachable) LimeAccent else MutedText,
                    )
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Personal encryption", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (state.vaultEnabled) {
                            "On. To-dos, the hub key, and auto-log are sealed with your passphrase. The hub stores the to-do list as a blob it cannot read. Timetable, meals, and life files on the PC stay readable by Calt Focus, because that program uses them."
                        } else {
                            "Off. Turn this on so a copy of your to-dos, hub key, and auto-log is useless without the passphrase. The passphrase is never saved."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedText,
                    )
                    Spacer(Modifier.height(12.dp))
                    if (!state.vaultEnabled) {
                        OutlinedTextField(
                            value = passphrase,
                            onValueChange = { passphrase = it },
                            label = { Text("Passphrase, 8+ characters") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                onEnableVault(passphrase)
                                passphrase = ""
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Turn on encryption") }
                    } else {
                        Button(onClick = onLockVault, modifier = Modifier.fillMaxWidth()) {
                            Text("Lock now")
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = onDisableVault, modifier = Modifier.fillMaxWidth()) {
                            Text("Turn off encryption")
                        }
                    }
                    if (state.lastActionMessage.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(state.lastActionMessage, color = LimeAccent, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Android Permissions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = onRequestUsageAccess, modifier = Modifier.fillMaxWidth()) {
                        Text(if (state.hasUsagePermission) "Usage Access: Granted" else "Grant Usage Access (Screen Time)")
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = onRequestNotifications, modifier = Modifier.fillMaxWidth()) {
                        Text(if (state.hasNotificationPermission) "Notifications: Granted" else "Allow Notifications (NutriNode)")
                    }
                    Spacer(Modifier.height(8.dp))
                    val hcLauncher = rememberLauncherForActivityResult(
                        androidx.health.connect.client.PermissionController.createRequestPermissionResultContract(),
                    ) { _ ->
                        onSyncHealthConnect()
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = {
                                if (com.calt.focus.capture.HealthConnectSync.isAvailable(ctx)) {
                                    hcLauncher.launch(com.calt.focus.capture.HealthConnectSync.permissions)
                                } else {
                                    com.calt.focus.capture.HealthConnectSync.openHealthConnectSettings(ctx)
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (state.hasHealthConnectAccess) "Zepp Read Access" else "Accept Zepp Data (HC)", fontSize = 12.sp)
                        }
                        if (state.hasHealthConnectAccess) {
                            OutlinedButton(
                                onClick = onSyncHealthConnect,
                            ) {
                                Text("Sync", fontSize = 12.sp)
                            }
                        }
                        OutlinedButton(
                            onClick = { com.calt.focus.capture.HealthConnectSync.openHealthConnectSettings(ctx) },
                        ) {
                            Text("HC", fontSize = 12.sp)
                        }
                    }
                    if (state.healthConnectStatus.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            state.healthConnectStatus,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.hasHealthConnectAccess) LimeAccent else MutedText,
                        )
                    }
                    if (!state.hasUsagePermission || !state.hasNotificationListenerAccess) {
                        val ctx = androidx.compose.ui.platform.LocalContext.current
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Switch greyed out or \"Restricted setting\"? Android blocks this for apps not installed from " +
                                "the Play Store. Open App info, tap ⋮ (top right), choose \"Allow restricted settings\", " +
                                "then come back and tap the button above again.",
                            color = MutedText,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = { com.calt.focus.system.ScreenTimeTracker.openAppInfo(ctx) },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Open App info") }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Hub address on a real phone: use your PC's Tailscale or Wi-Fi IP, e.g. http://100.x.x.x:8767. " +
                            "10.0.2.2 only works in the emulator. Everything synced is cached for offline use.",
                        color = MutedText,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Encrypted PC Backup",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "Saved only on your PC over Tailscale or Wi-Fi, no cloud account. Encrypted with your passphrase " +
                            "before it leaves the phone (spend, orders, budget, journal, Bible, trail + Break & Gaming rules).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedText,
                    )
                    if (state.lastDriveBackupMs > 0) {
                        val whenStr = Instant.ofEpochMilli(state.lastDriveBackupMs).atZone(ZoneId.systemDefault())
                            .format(DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.US))
                        val kb = (state.lastDriveBackupBytes / 1024).coerceAtLeast(1)
                        Text("Last backup: $whenStr ($kb KB)", color = LimeAccent, style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedTextField(
                        value = drivePass,
                        onValueChange = { drivePass = it },
                        label = { Text("Backup passphrase (min 6 chars)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { startDrive("backup") },
                            enabled = drivePass.length >= 6,
                            modifier = Modifier.weight(1f),
                        ) { Text("Back up") }
                        OutlinedButton(
                            onClick = { startDrive("rules") },
                            enabled = drivePass.length >= 6,
                            modifier = Modifier.weight(1f),
                        ) { Text("Sync rules") }
                        OutlinedButton(
                            onClick = { startDrive("restore") },
                            enabled = drivePass.length >= 6,
                            modifier = Modifier.weight(1f),
                        ) { Text("Restore") }
                    }
                }
            }
        }

        item {
            val br = state.sharedBreakRules
            val gr = state.sharedGamingRules
            Card(
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Break & Gaming Rules (PC ↔ Phone)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "Shared with Windows CALT Focus via your PC. Work ${br.workMinutes}m / Break ${br.breakMinutes}m · " +
                            "Pre-study gaming cap ${gr.preStudyGameCapMin}m (used ${gr.preStudyGameUsedMin}m today).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedText,
                    )
                    Text("Work / Break cadence", style = MaterialTheme.typography.labelMedium, color = MutedText)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf(25 to 5, 45 to 8, 60 to 10, 90 to 15).forEach { (w, b) ->
                            FilterChip(
                                selected = br.workMinutes == w && br.breakMinutes == b,
                                onClick = { onUpdateBreakRules(br.copy(workMinutes = w, breakMinutes = b)) },
                                label = { Text("${w}/${b}m", fontSize = 11.sp) },
                            )
                        }
                    }
                    Text("Pre-study gaming cap (after Plan)", style = MaterialTheme.typography.labelMedium, color = MutedText)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf(0, 15, 30, 45, 60).forEach { cap ->
                            FilterChip(
                                selected = gr.preStudyGameCapMin == cap,
                                onClick = { onUpdateGamingRules(gr.copy(preStudyGameCapMin = cap)) },
                                label = { Text("${cap}m", fontSize = 11.sp) },
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Require Plan before gaming", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = gr.planFirstRequired,
                            onCheckedChange = { onUpdateGamingRules(gr.copy(planFirstRequired = it)) },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Allow gaming timetable blocks", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = gr.allowGamingBlocks,
                            onCheckedChange = { onUpdateGamingRules(gr.copy(allowGamingBlocks = it)) },
                        )
                    }
                }
            }
        }

        item {
            AppBlockerCard(state = state, onSyncProfiles = onSyncBlockerProfiles)
        }
    }
}

@Composable
private fun PcRemoteCard(
    onStartPc: () -> Unit,
    onPcControl: (String) -> Unit,
    onPushClipboard: () -> Unit,
    onPushPhoto: () -> Unit,
    onPullClipboard: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    var confirmSleep by remember { mutableStateOf(false) }

    fun fire(action: String) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onPcControl(action)
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("PC Remote Controls", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "Whitelisted Tailscale controls — lock, sleep, audio/media, and clipboard bridge.",
                style = MaterialTheme.typography.bodySmall,
                color = MutedText,
            )

            // Power & app row
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onStartPc()
                    },
                    modifier = Modifier.weight(1.2f),
                ) { Text("Start CALT", fontSize = 12.sp) }
                OutlinedButton(
                    onClick = { fire("lock") },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null)
                    Text(" Lock", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = { confirmSleep = true },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Default.Bedtime, contentDescription = null)
                    Text(" Sleep", fontSize = 12.sp)
                }
            }

            // Media & volume strip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(onClick = { fire("media_prev") }) {
                    Icon(Icons.Default.SkipPrevious, contentDescription = "Previous track")
                }
                IconButton(onClick = { fire("media_play_pause") }) {
                    Icon(Icons.Default.PlayArrow, contentDescription = "Play or pause", tint = LimeAccent)
                }
                IconButton(onClick = { fire("media_next") }) {
                    Icon(Icons.Default.SkipNext, contentDescription = "Next track")
                }
                IconButton(onClick = { fire("vol_mute") }) {
                    Icon(Icons.AutoMirrored.Filled.VolumeOff, contentDescription = "Mute PC")
                }
                IconButton(onClick = { fire("vol_down") }) {
                    Icon(Icons.AutoMirrored.Filled.VolumeDown, contentDescription = "Volume down")
                }
                IconButton(onClick = { fire("vol_up") }) {
                    Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = "Volume up")
                }
            }

            // Clipboard bridge row (text + image)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onPushClipboard()
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Default.ContentPaste, contentDescription = null)
                    Text(" Clip → PC", fontSize = 11.sp)
                }
                OutlinedButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onPushPhoto()
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Photo → PC", fontSize = 11.sp)
                }
            }
            OutlinedButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onPullClipboard()
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Default.ContentCopy, contentDescription = null)
                Text(" PC → Phone", fontSize = 12.sp)
            }
        }
    }

    if (confirmSleep) {
        AlertDialog(
            onDismissRequest = { confirmSleep = false },
            title = { Text("Put PC to sleep?") },
            text = { Text("Your PC will enter sleep mode. You will need to wake it physically before Tailscale commands work again.") },
            confirmButton = {
                Button(onClick = {
                    confirmSleep = false
                    fire("sleep")
                }) { Text("Sleep PC") }
            },
            dismissButton = {
                TextButton(onClick = { confirmSleep = false }) { Text("Cancel") }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppearanceCard(
    state: CaltUiState,
    onSelectPreset: (String) -> Unit,
    onThemeDark: (Boolean) -> Unit,
    onSelectBackground: (String) -> Unit,
    onBgIntensity: (Float) -> Unit,
    onContourStyle: (com.calt.focus.ui.theme.ContourStyle) -> Unit,
    onNavMode: (String) -> Unit,
) {
    val preset = CaltThemes.byId(state.themePresetId)
    val cs = state.contourStyle
    Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Appearance", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "Pick dark/light mode, accent color, generative canvas background, and contour heading style.",
                style = MaterialTheme.typography.bodySmall,
                color = MutedText,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = state.themeDark, onClick = { onThemeDark(true) }, label = { Text("Dark") })
                FilterChip(
                    selected = !state.themeDark,
                    onClick = { onThemeDark(false) },
                    enabled = !preset.preferDark,
                    label = { Text(if (preset.preferDark) "Dark only" else "Light") },
                )
            }
            Text("NAVIGATION", color = MutedText, style = MaterialTheme.typography.labelSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.navMode == "matrix",
                    onClick = { onNavMode("matrix") },
                    label = { Text("2D Matrix (Title)") },
                )
                FilterChip(
                    selected = state.navMode == "sidebar",
                    onClick = { onNavMode("sidebar") },
                    label = { Text("Sidebar Drawer") },
                )
            }
            Text("ACCENT", color = MutedText, style = MaterialTheme.typography.labelSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CaltThemes.presets.forEach { item ->
                    FilterChip(
                        selected = state.themePresetId == item.id,
                        onClick = { onSelectPreset(item.id) },
                        label = { Text(item.label) },
                    )
                }
            }
            Text("BACKGROUND", color = MutedText, style = MaterialTheme.typography.labelSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CaltThemes.backgrounds.forEach { (id, label) ->
                    FilterChip(
                        selected = state.backgroundStyle == id,
                        onClick = { onSelectBackground(id) },
                        label = { Text(label) },
                    )
                }
            }
            if (state.backgroundStyle != "solid" && state.backgroundStyle != "minimal") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("BACKGROUND GLOW", color = MutedText, style = MaterialTheme.typography.labelSmall)
                    Text("${(state.bgIntensity * 100).toInt()}%", color = LimeAccent, style = MaterialTheme.typography.labelSmall)
                }
                Slider(
                    value = state.bgIntensity,
                    onValueChange = onBgIntensity,
                    valueRange = 0.2f..1.8f,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("CONTOUR HEADINGS", color = MutedText, style = MaterialTheme.typography.labelSmall)
                    Text(
                        "Applies sticker contour text to the sidebar and every screen title.",
                        color = MutedText,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(
                    checked = cs.enabled,
                    onCheckedChange = { onContourStyle(cs.copy(enabled = it)) },
                )
            }
            if (cs.enabled) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    com.calt.focus.ui.theme.ContourText(
                        text = "CALT Focus",
                        style = cs,
                        baseFontSp = 26f,
                    )
                }
                Text("FONT", color = MutedText, style = MaterialTheme.typography.labelSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    com.calt.focus.ui.theme.ContourOptions.fonts.forEach { (id, label) ->
                        FilterChip(
                            selected = cs.font == id,
                            onClick = { onContourStyle(cs.copy(font = id)) },
                            label = { Text(label) },
                        )
                    }
                }
                Text("RING PALETTE", color = MutedText, style = MaterialTheme.typography.labelSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    com.calt.focus.ui.theme.ContourOptions.palettes.forEach { (id, label) ->
                        FilterChip(
                            selected = cs.palette == id,
                            onClick = { onContourStyle(cs.copy(palette = id)) },
                            label = { Text(label) },
                        )
                    }
                }
                Text("CORE FILL", color = MutedText, style = MaterialTheme.typography.labelSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    com.calt.focus.ui.theme.ContourOptions.coreFills.forEach { (id, label) ->
                        FilterChip(
                            selected = cs.coreFill == id,
                            onClick = { onContourStyle(cs.copy(coreFill = id)) },
                            label = { Text(label) },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("CONTOUR SIZE", color = MutedText, style = MaterialTheme.typography.labelSmall)
                    Text(String.format(java.util.Locale.US, "%.2f×", cs.scale), color = LimeAccent, style = MaterialTheme.typography.labelSmall)
                }
                Slider(
                    value = cs.scale,
                    onValueChange = { onContourStyle(cs.copy(scale = it)) },
                    valueRange = 0.65f..1.40f,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("OUTLINE THICKNESS", color = MutedText, style = MaterialTheme.typography.labelSmall)
                    Text(String.format(java.util.Locale.US, "%.2f×", cs.thickness), color = LimeAccent, style = MaterialTheme.typography.labelSmall)
                }
                Slider(
                    value = cs.thickness,
                    onValueChange = { onContourStyle(cs.copy(thickness = it)) },
                    valueRange = 0.55f..1.60f,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SetupHealthCard(
    state: CaltUiState,
    blockerReady: Boolean,
    onRequestUsage: () -> Unit,
    onRequestNotif: () -> Unit,
    onSetupBlocker: () -> Unit,
    onScanQr: () -> Unit,
) {
    val ctx = LocalContext.current
    val checks = listOf(
        Triple("PC Hub", state.hubReachable, onScanQr),
        Triple("Zepp Health", state.hasHealthConnectAccess, { com.calt.focus.capture.HealthConnectSync.openHealthConnectSettings(ctx) }),
        Triple("Usage Access", state.hasUsagePermission, onRequestUsage),
        Triple("Notifications", state.hasNotificationPermission, onRequestNotif),
        Triple("Spend SMS/Notif", state.hasSmsAccess || state.hasNotificationListenerAccess, onRequestNotif),
        Triple("Gmail Verified", state.gmailEmail.isNotBlank(), {}),
        Triple("Blocker permissions", blockerReady, onSetupBlocker),
        Triple("PC Backup", state.lastDriveBackupMs > 0L, {}),
    )
    val ready = checks.count { it.second }
    Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Setup Health Check", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "$ready/${checks.size} ready",
                    color = if (ready == checks.size) LimeAccent else Color(0xFFF59E0B),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                checks.forEach { (label, ok, action) ->
                    FilterChip(
                        selected = ok,
                        onClick = action,
                        label = {
                            Text(
                                (if (ok) "✓ " else "• ") + label,
                                fontSize = 11.sp,
                                color = if (ok) LimeAccent else MutedText,
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun VaultLockScreen(
    message: String,
    onUnlock: (String) -> Unit,
) {
    var passphrase by remember { mutableStateOf("") }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("CALT Focus is locked", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "Your to-dos, hub key, and auto-log stay sealed until you enter the passphrase.",
            color = MutedText,
        )
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = passphrase,
            onValueChange = { passphrase = it },
            label = { Text("Passphrase") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = {
                onUnlock(passphrase)
                passphrase = ""
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Unlock") }
        if (message.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(message, color = LimeAccent)
        }
    }
}
