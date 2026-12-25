package com.calt.focus

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlin.math.hypot
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.calt.focus.data.Destination
import com.calt.focus.system.ScreenTimeTracker
import com.calt.focus.ui.CaltFocusViewModel
import com.calt.focus.ui.screens.AnalyticsScreen
import com.calt.focus.ui.screens.AssistantScreen
import com.calt.focus.ui.screens.LocalAiScreen
import com.calt.focus.ui.screens.BibleScreen
import com.calt.focus.ui.screens.DashboardScreen
import com.calt.focus.ui.screens.FigureVoiceHub
import com.calt.focus.ui.screens.HubSettingsScreen
import com.calt.focus.ui.screens.JournalScreen
import com.calt.focus.ui.screens.NotesScreen
import com.calt.focus.ui.screens.SelfLogScreen
import com.calt.focus.ui.screens.SpendScreen
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Timeline
import com.calt.focus.ui.screens.VaultLockScreen
import com.calt.focus.ui.screens.NutriNodeScreen
import com.calt.focus.ui.screens.TimetableScreen
import com.calt.focus.ui.theme.CaltFocusTheme
import com.calt.focus.ui.theme.LimeAccent
import com.calt.focus.ui.theme.MutedText
import com.calt.focus.ui.theme.SurfaceCard
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import com.calt.focus.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onResume() {
        super.onResume()
        com.calt.focus.system.AppBlocker.reconcile(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: CaltFocusViewModel = viewModel()
            val state by vm.ui.collectAsState()
            CaltFocusTheme(
                presetId = state.themePresetId,
                dark = state.themeDark,
                backgroundStyle = state.backgroundStyle,
                bgIntensity = state.bgIntensity,
            ) {
                CaltFocusApp(vm)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaltFocusApp(vm: CaltFocusViewModel = viewModel()) {
    val state by vm.ui.collectAsState()
    SideEffect { FigureVoiceHub.config = state.hubConfig }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        vm.refreshPermissionsAndUsage()
    }

    val requestNotifications = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            vm.refreshPermissionsAndUsage()
        }
    }

    val requestUsage = {
        ScreenTimeTracker.openUsageSettings(context)
    }

    var booted by remember { mutableStateOf(false) }
    val splashAlpha = remember { Animatable(0f) }
    val splashScale = remember { Animatable(0.82f) }
    LaunchedEffect(Unit) {
        launch { splashAlpha.animateTo(1f, tween(220)) }
        splashScale.animateTo(1f, tween(320))
        delay(80)
        booted = true
    }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        // Permissions are granted in system Settings / Health Connect; re-read whenever the app comes back.
        vm.refreshPermissionsAndUsage()
        vm.syncHealthConnect()
        onPauseOrDispose { }
    }
    if (!booted) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .scale(splashScale.value)
                    .graphicsLayer { alpha = splashAlpha.value },
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_calt_focus),
                    contentDescription = "CALT Focus",
                    modifier = Modifier.height(96.dp),
                )
                Spacer(Modifier.height(12.dp))
                Text("CALT Focus", fontWeight = FontWeight.SemiBold, color = LimeAccent)
            }
        }
        return
    }

    if (state.vaultEnabled && !state.vaultUnlocked) {
        VaultLockScreen(
            message = state.lastActionMessage,
            onUnlock = vm::unlockPersonalVault,
        )
        return
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = state.navMode == "sidebar",
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = SurfaceCard,
            ) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 24.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 20.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        com.calt.focus.ui.theme.ContourText(
                            text = "CALT Focus",
                            style = state.contourStyle,
                            baseFontSp = 30f,
                        )
                    }
                    HorizontalDivider(color = com.calt.focus.ui.theme.FocusLine)
                    Spacer(Modifier.height(8.dp))
                    Destination.entries.groupBy { it.section }.forEach { (section, items) ->
                        Text(
                            text = section.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MutedText,
                            letterSpacing = 1.2.sp,
                            modifier = Modifier.padding(horizontal = 28.dp, vertical = 8.dp),
                        )
                        items.forEach { dest ->
                            NavigationDrawerItem(
                                label = { Text(dest.label, fontWeight = FontWeight.Medium) },
                                selected = state.destination == dest,
                                onClick = {
                                    vm.navigate(dest)
                                    scope.launch { drawerState.close() }
                                },
                                icon = { Icon(iconFor(dest), contentDescription = dest.label) },
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
            }
        },
    ) {
        var noteReaderOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
        androidx.compose.runtime.LaunchedEffect(state.destination) {
            if (state.destination != Destination.Notes) noteReaderOpen = false
        }
        val destinations = androidx.compose.runtime.remember { Destination.entries }
        var matrixOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
        var matrixTapMode by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
        var hoveredIndex by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(-1) }
        var gridBounds by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(Rect.Zero) }
        var titleCoords by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<LayoutCoordinates?>(null) }
        val haptics = LocalHapticFeedback.current
        val density = LocalDensity.current
        val dragStartPx = with(density) { 10.dp.toPx() }

        Box(Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
            topBar = {
                if (!(state.destination == Destination.Notes && noteReaderOpen)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 0.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (state.navMode == "sidebar") {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(SurfaceCard.copy(alpha = 0.72f))
                                    .clickable { scope.launch { drawerState.open() } },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Default.Menu,
                                    contentDescription = "Open sidebar",
                                    tint = com.calt.focus.ui.theme.PaperNote,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .onGloballyPositioned { titleCoords = it }
                                .then(
                                    if (state.navMode == "matrix") {
                                        Modifier.pointerInput(state.destination) {
                                            awaitEachGesture {
                                                val down = awaitFirstDown(requireUnconsumed = false)
                                                val startPos = down.position
                                                var dragging = false
                                                var lastHovered = -1
                                                val holdJob = scope.launch {
                                                    kotlinx.coroutines.delay(130)
                                                    if (!dragging) {
                                                        dragging = true
                                                        matrixTapMode = false
                                                        hoveredIndex = -1
                                                        matrixOpen = true
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    }
                                                }
                                                try {
                                                    while (true) {
                                                        val event = awaitPointerEvent()
                                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                                        if (!change.pressed) {
                                                            change.consume()
                                                            break
                                                        }
                                                        val dist = hypot(
                                                            change.position.x - startPos.x,
                                                            change.position.y - startPos.y,
                                                        )
                                                        if (!dragging && dist > dragStartPx) {
                                                            dragging = true
                                                            holdJob.cancel()
                                                            matrixTapMode = false
                                                            hoveredIndex = -1
                                                            matrixOpen = true
                                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        }
                                                        if (dragging) {
                                                            change.consume()
                                                            val coords = titleCoords
                                                            val gb = gridBounds
                                                            val nextHover = if (coords != null && !gb.isEmpty) {
                                                                val rootPt = coords.localToRoot(change.position)
                                                                if (gb.contains(rootPt)) {
                                                                    val col = (((rootPt.x - gb.left) / gb.width) * 3f)
                                                                        .toInt().coerceIn(0, 2)
                                                                    val row = (((rootPt.y - gb.top) / gb.height) * 4f)
                                                                        .toInt().coerceIn(0, 3)
                                                                    (row * 3 + col).takeIf { it in destinations.indices } ?: -1
                                                                } else {
                                                                    -1
                                                                }
                                                            } else {
                                                                -1
                                                            }
                                                            if (nextHover != lastHovered) {
                                                                lastHovered = nextHover
                                                                hoveredIndex = nextHover
                                                                if (nextHover >= 0) {
                                                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                }
                                                            }
                                                        }
                                                    }
                                                } finally {
                                                    holdJob.cancel()
                                                    if (dragging) {
                                                        matrixOpen = false
                                                        val pick = destinations.getOrNull(lastHovered)
                                                        hoveredIndex = -1
                                                        if (pick != null && pick != state.destination) {
                                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            vm.navigate(pick)
                                                        }
                                                    } else {
                                                        // Quick tap on the Contour title opens the 2D Matrix in tap-to-pick mode
                                                        hoveredIndex = -1
                                                        matrixTapMode = true
                                                        matrixOpen = true
                                                    }
                                                }
                                            }
                                        }
                                    } else {
                                        Modifier
                                    },
                                ),
                            contentAlignment = if (state.navMode == "matrix") Alignment.Center else Alignment.CenterStart,
                        ) {
                            com.calt.focus.ui.theme.ContourText(
                                text = state.destination.label,
                                style = state.contourStyle,
                                baseFontSp = 22f,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (state.hubReachable) LimeAccent else MutedText.copy(alpha = 0.4f)),
                        )
                    }
                }
            },
        ) { innerPadding ->
            when (state.destination) {
                Destination.Dashboard -> DashboardScreen(
                    state = state,
                    contentPadding = innerPadding,
                    onSync = vm::syncWithHub,
                    onAddTodo = vm::addTodo,
                    onToggleTodo = vm::toggleTodo,
                    onAddReminder = vm::addTimedReminder,
                    onAcceptMessageReminder = vm::acceptMessageReminder,
                    onDismissMessageReminder = vm::dismissMessageReminder,
                    onScanMessageReminders = vm::scanMessageReminders,
                    onNavigate = vm::navigate,
                )
                Destination.Timetable -> TimetableScreen(
                    state = state,
                    contentPadding = innerPadding,
                    onSync = vm::syncWithHub,
                )
                Destination.Assistant -> AssistantScreen(
                    state = state,
                    contentPadding = innerPadding,
                    onAdd = vm::addTodo,
                    onToggle = vm::toggleTodo,
                    onBrainAsk = vm::brainAsk,
                    onBrainImport = vm::brainImportModel,
                    onBrainScanInbox = vm::brainScanInbox,
                    onBrainAccept = vm::acceptBrainFinding,
                    onBrainDismiss = vm::dismissBrainFinding,
                    onBrainBench = vm::brainRunBench,
                )
                Destination.DataFrame3D -> AnalyticsScreen(
                    state = state,
                    contentPadding = innerPadding,
                )
                Destination.NutriNode -> NutriNodeScreen(
                    state = state,
                    contentPadding = innerPadding,
                    onToggleReminders = vm::toggleNutriReminders,
                    onRequestNotifications = requestNotifications,
                    onTestPing = vm::sendTestMealPing,
                    onLogFood = vm::logQuickFood,
                    onDeleteMeal = vm::deleteMeal,
                )
                Destination.Bible -> BibleScreen(
                    state = state,
                    contentPadding = innerPadding,
                    onMark = vm::markBible,
                )
                Destination.Journal -> JournalScreen(
                    text = state.journalText,
                    contentPadding = innerPadding,
                    onChange = vm::updateJournal,
                )
                Destination.SelfLog -> SelfLogScreen(
                    contentPadding = innerPadding,
                    onNavigate = vm::navigate,
                )
                Destination.LocalAi -> LocalAiScreen(
                    state = state,
                    contentPadding = innerPadding,
                    onCheck = vm::checkReview,
                    onAccept = vm::acceptReview,
                    onSkip = vm::skipReview,
                    onOpen = vm::navigate,
                    onSaveEvent = vm::renameTimelineEvent,
                    onDeleteEvent = vm::removeTimelineEvent,
                    onDeleteCard = vm::removeReviewCard,
                )
                Destination.Spend -> SpendScreen(
                    state = state,
                    contentPadding = innerPadding,
                    onOpenAccess = { com.calt.focus.capture.TimelineEventStore.openNotificationListenerSettings(context) },
                    onOpenAppInfo = { ScreenTimeTracker.openAppInfo(context) },
                    onAdd = vm::addManualSpend,
                    onRemove = vm::removeTimelineEvents,
                    onSmsResult = vm::onSmsPermissionResult,
                    onGmailToken = vm::onGmailToken,
                    onGmailFailure = vm::onGmailFailure,
                    onClearUnmatched = vm::clearUnmatched,
                    onSaveBudget = vm::saveMonthlyBudget,
                    onRecategorize = vm::recategorizeSpend,
                    onToggleExcluded = vm::toggleSpendExcluded,
                    onOpenRules = { vm.navigate(Destination.LocalAi) },
                )
                Destination.Notes -> NotesScreen(
                    state = state,
                    contentPadding = innerPadding,
                    onOpen = vm::openNote,
                    onSelectTopic = vm::selectTopic,
                    onAnswer = vm::answerMicroQuiz,
                    onDownloadAll = vm::downloadAllNotes,
                    onRefresh = vm::refreshNoteLibrary,
                    onReadingChanged = { noteReaderOpen = it },
                )
                Destination.Settings -> HubSettingsScreen(
                    state = state,
                    contentPadding = innerPadding,
                    onSaveHub = vm::updateHubConfig,
                    onRequestUsageAccess = requestUsage,
                    onRequestNotifications = requestNotifications,
                    onEnableVault = vm::enablePersonalVault,
                    onDisableVault = vm::disablePersonalVault,
                    onLockVault = vm::lockPersonalVault,
                    onSelectPreset = vm::setThemePreset,
                    onThemeDark = vm::setThemeDark,
                    onSelectBackground = vm::setBackgroundStyle,
                    onBgIntensity = vm::setBgIntensity,
                    onContourStyle = vm::setContourStyle,
                    onNavMode = vm::setNavMode,
                            onDriveBackup = vm::runDriveBackup,
                            onDriveSyncRules = vm::syncDriveRules,
                            onUpdateBreakRules = vm::updateSharedBreakRules,
                            onUpdateGamingRules = vm::updateSharedGamingRules,
                            onStartPc = vm::startPcDesktop,
                            onPcControl = vm::sendPcControl,
                            onPushClipboard = vm::pushClipboardToPc,
                            onPushClipboardImage = vm::pushClipboardImageToPc,
                            onPullClipboard = vm::pullClipboardFromPc,
                            onSyncBlockerProfiles = vm::syncBlockerProfilesToPc,
                    onSyncHealthConnect = vm::syncHealthConnect,
                )
            }
        }
        if (state.navMode == "matrix") {
            com.calt.focus.ui.NavMatrixOverlay(
                visible = matrixOpen,
                destinations = destinations,
                currentDestination = state.destination,
                hoveredIndex = hoveredIndex,
                interactiveTap = matrixTapMode,
                iconFor = ::iconFor,
                onGridBounds = { gridBounds = it },
                onSelect = { dest ->
                    matrixOpen = false
                    matrixTapMode = false
                    hoveredIndex = -1
                    vm.navigate(dest)
                },
                onDismiss = {
                    matrixOpen = false
                    matrixTapMode = false
                    hoveredIndex = -1
                },
            )
        }
        }
    }
}

private fun iconFor(dest: Destination) = when (dest) {
    Destination.Dashboard -> Icons.Default.Home
    Destination.Timetable -> Icons.Default.CalendarMonth
    Destination.Assistant -> Icons.Default.Checklist
    Destination.DataFrame3D -> Icons.Default.Insights
    Destination.NutriNode -> Icons.Default.Favorite
    Destination.Bible -> Icons.Default.MenuBook
    Destination.Journal -> Icons.Default.Edit
    Destination.SelfLog -> Icons.Default.Timeline
    Destination.Spend -> Icons.Default.AccountBalanceWallet
    Destination.LocalAi -> Icons.Default.AutoAwesome
    Destination.Notes -> Icons.Default.Article
    Destination.Settings -> Icons.Default.Settings
}
