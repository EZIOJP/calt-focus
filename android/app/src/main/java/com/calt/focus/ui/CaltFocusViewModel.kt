package com.calt.focus.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.calt.focus.capture.EventCaptureParser
import com.calt.focus.capture.EventCategory
import com.calt.focus.capture.TimelineEvent
import com.calt.focus.capture.TimelineEventStore
import com.calt.focus.brain.BrainActions
import com.calt.focus.brain.CaltBrain
import com.calt.focus.data.AppUsageRow
import com.calt.focus.data.CaltHubClient
import com.calt.focus.data.Destination
import com.calt.focus.data.FocusNow
import com.calt.focus.data.HubConfig
import com.calt.focus.data.PcBible
import com.calt.focus.data.LifeDay
import com.calt.focus.data.NutriMeal
import com.calt.focus.data.NoteFile
import com.calt.focus.data.NoteFormat
import com.calt.focus.data.PlanBlock
import com.calt.focus.data.QuickFood
import com.calt.focus.data.TodoItem
import com.calt.focus.system.AssistantReminders
import com.calt.focus.system.NutriNotifier
import com.calt.focus.system.PersonalVault
import com.calt.focus.system.ScreenTimeTracker
import com.calt.focus.ui.theme.CaltThemes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.UUID

data class CaltUiState(
    val destination: Destination = Destination.Dashboard,
    val hubConfig: HubConfig = HubConfig(),
    val hubReachable: Boolean = false,
    val hubStatus: String = "Checking Calt Focus Hub…",
    val syncing: Boolean = false,
    val blocks: List<PlanBlock> = emptyList(),
    /** Dated PC plan blocks across the coming week, for the calendar. */
    val weekBlocks: List<PlanBlock> = emptyList(),
    val focusNow: FocusNow? = null,
    val pcBible: PcBible? = null,
    val screenSummary: com.calt.focus.data.ScreenSummary? = null,
    val combinedGoals: com.calt.focus.data.CombinedGoals? = null,
    val lifeHistory: List<LifeDay> = CaltHubClient.fallbackLifeHistory(),
    val meals: List<NutriMeal> = emptyList(),
    val todos: List<TodoItem> = emptyList(),
    val usageRows: List<AppUsageRow> = emptyList(),
    val hasUsagePermission: Boolean = false,
    val hasNotificationPermission: Boolean = false,
    val hasNotificationListenerAccess: Boolean = false,
    val hasSmsAccess: Boolean = false,
    val hasHealthConnectAccess: Boolean = false,
    val healthConnectStatus: String = "",
    val healthSnapshot: com.calt.focus.capture.HealthSnapshot = com.calt.focus.capture.HealthSnapshot(),
    val gmailConnected: Boolean = false,
    val gmailLastSync: Long = 0L,
    val gmailEmail: String = "",
    val gmailMessagesTotal: Int = 0,
    val gmailVerifiedMs: Long = 0L,
    val gmailError: String = "",
    val gmailLane: String = "",
    val gmailQueued: Int = 0,
    val gmailNextMs: Long = 0L,
    val unmatched: List<com.calt.focus.capture.UnmatchedNotice> = emptyList(),
    val messageReminders: List<com.calt.focus.capture.MessageReminderSuggestion> = emptyList(),
    val monthlyBudget: com.calt.focus.data.MonthlyBudget = com.calt.focus.data.MonthlyBudget(),
    val lastDriveBackupMs: Long = 0L,
    val lastDriveBackupBytes: Int = 0,
    val sharedBreakRules: com.calt.focus.system.SharedBreakRules = com.calt.focus.system.SharedBreakRules(),
    val sharedGamingRules: com.calt.focus.system.SharedGamingRules = com.calt.focus.system.SharedGamingRules(),
    val timelineEvents: List<TimelineEvent> = emptyList(),
    val softSpliceEnabled: Boolean = true,
    val nutriRemindersArmed: Boolean = true,
    val vaultEnabled: Boolean = false,
    val vaultUnlocked: Boolean = true,
    val themePresetId: String = "focus-shell",
    val themeDark: Boolean = true,
    val backgroundStyle: String = "solid",
    val bgIntensity: Float = 1.0f,
    val contourStyle: com.calt.focus.ui.theme.ContourStyle = com.calt.focus.ui.theme.ContourStyle(),
    val navMode: String = "matrix", // "matrix" | "sidebar"
    val morningBible: Boolean = false,
    val afternoonBible: Boolean = false,
    val eveningBible: Boolean = false,
    val planConfirmed: Boolean = false,
    val journalText: String = "",
    val quizzesAnswered: Int = 0,
    val quizzesCorrect: Int = 0,
    val activeNoteIndex: Int = 0,
    val noteFiles: List<NoteFile> = emptyList(),
    val openNotePath: String = "",
    val openNoteExt: String = "",
    val openNoteText: String = "",
    val openNoteBase64: String = "",
    val openTopicId: String = "",
    val noteStatus: String = "",
    val lastActionMessage: String = "",
    val brainBusy: Boolean = false,
    val brainAnswer: String = "",
    val brainModelReady: Boolean = false,
    val brainInboxPending: Int = 0,
    val brainFindings: List<com.calt.focus.capture.BrainFinding> = emptyList(),
    val reviewCards: List<com.calt.focus.capture.ReviewCard> = emptyList(),
    val inputLog: List<com.calt.focus.capture.InputEntry> = emptyList(),
    val reviewNote: String = "Rules classify mail and messages as they arrive.",
) {
    fun currentBlock(nowMinutes: Int): PlanBlock? =
        blocks.firstOrNull { nowMinutes in it.startMinutes until it.endMinutes }

    fun nextBlock(nowMinutes: Int): PlanBlock? =
        blocks.firstOrNull { it.startMinutes > nowMinutes } ?: blocks.firstOrNull()

    val totalScreenHoursToday: Float
        get() = (usageRows.sumOf { it.minutesToday } / 60f)

    val distractionMinutesToday: Int
        get() = usageRows.filter { it.isDistraction }.sumOf { it.minutesToday }

    val totalKcalToday: Int
        get() = meals.sumOf { it.kcal }

    val totalProteinToday: Float
        get() = meals.sumOf { it.proteinG.toDouble() }.toFloat()
}

class CaltFocusViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("calt_focus_prefs", Context.MODE_PRIVATE)
    private val vaultOn: Boolean = run {
        PersonalVault.attach(app)
        PersonalVault.isEnabled(app)
    }
    init {
        val today = LocalDate.now().toString()
        if (prefs.getString("bible_day", "") != today) {
            prefs.edit()
                .putString("bible_day", today)
                .putBoolean("bible_morning", false)
                .putBoolean("bible_afternoon", false)
                .putBoolean("bible_evening", false)
                .apply()
        }
        // :8765 belongs to the watch receiver on the PC; the phone hub moved to :8767.
        val savedUrl = prefs.getString("hub_url", null)
        if (savedUrl != null && savedUrl.trimEnd('/').endsWith(":8765")) {
            prefs.edit().putString("hub_url", savedUrl.trimEnd('/').removeSuffix(":8765") + ":8767").apply()
        }
    }
    private val _ui = MutableStateFlow(
        CaltUiState(
            hubConfig = HubConfig(
                baseUrl = prefs.getString("hub_url", HubConfig().baseUrl) ?: HubConfig().baseUrl,
                localBaseUrl = prefs.getString("hub_local_url", HubConfig().localBaseUrl) ?: HubConfig().localBaseUrl,
                ingestKey = if (vaultOn) "" else prefs.getString("hub_key", "calt-local-wearables") ?: "calt-local-wearables",
            ),
            softSpliceEnabled = prefs.getBoolean("soft_splice", true),
            nutriRemindersArmed = prefs.getBoolean("nutri_armed", true),
            todos = if (vaultOn) emptyList() else loadTodos(prefs),
            vaultEnabled = vaultOn,
            vaultUnlocked = !vaultOn,
            themePresetId = CaltThemes.byId(prefs.getString("theme_preset", "focus-shell") ?: "focus-shell").id,
            themeDark = prefs.getBoolean("theme_dark", true),
            backgroundStyle = prefs.getString("bg_style", "solid")
                ?.takeIf { bg -> CaltThemes.backgrounds.any { it.first == bg } } ?: "solid",
            bgIntensity = prefs.getFloat("bg_intensity", 1.0f).coerceIn(0.2f, 1.8f),
            contourStyle = com.calt.focus.ui.theme.ContourStyle(
                enabled = prefs.getBoolean("contour_enabled", true),
                font = prefs.getString("contour_font", "calligraphy") ?: "calligraphy",
                palette = prefs.getString("contour_palette", "gold") ?: "gold",
                coreFill = prefs.getString("contour_core", "ink") ?: "ink",
                scale = prefs.getFloat("contour_scale", 1.0f).coerceIn(0.65f, 1.4f),
                thickness = prefs.getFloat("contour_thickness", 1.0f).coerceIn(0.55f, 1.6f),
            ),
            navMode = prefs.getString("nav_mode", "matrix")
                ?.let { if (it == "sidebar") "sidebar" else "matrix" } ?: "matrix",
            morningBible = prefs.getBoolean("bible_morning", false),
            afternoonBible = prefs.getBoolean("bible_afternoon", false),
            eveningBible = prefs.getBoolean("bible_evening", false),
            planConfirmed = prefs.getBoolean("plan_confirmed", false),
            journalText = prefs.getString("journal_text", "") ?: "",
            monthlyBudget = loadBudget(prefs),
            lastDriveBackupMs = com.calt.focus.system.DriveBackup.lastBackupMillis(app),
            lastDriveBackupBytes = com.calt.focus.system.DriveBackup.lastBackupBytes(app),
            sharedBreakRules = com.calt.focus.system.SharedRulesStore.loadBreak(app),
            sharedGamingRules = com.calt.focus.system.SharedRulesStore.loadGaming(app),
        )
    )
    val ui: StateFlow<CaltUiState> = _ui.asStateFlow()

    init {
        CaltHubClient.cacheDir = java.io.File(app.filesDir, "hub_cache")
        if (com.calt.focus.selflog.LocationTrail.isOn(app)) com.calt.focus.selflog.LocationTrail.schedule(app)
        com.calt.focus.capture.GmailReceipts.ensureScheduled(app)
        refreshPermissionsAndUsage()
        if (_ui.value.nutriRemindersArmed) {
            NutriNotifier.scheduleDailyReminders(app)
        }
        if (!vaultOn) syncWithHub()
        syncHealthConnect()
    }

    fun syncHealthConnect() {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val granted = com.calt.focus.capture.HealthConnectSync.hasPermissions(app)
            if (!granted) {
                _ui.update {
                    it.copy(
                        hasHealthConnectAccess = false,
                        healthConnectStatus = if (com.calt.focus.capture.HealthConnectSync.isAvailable(app)) {
                            "Connect Zepp via Health Connect (Sleep, Steps, HR)"
                        } else {
                            "Health Connect unavailable"
                        },
                    )
                }
                return@launch
            }
            val snap = com.calt.focus.capture.HealthConnectSync.readLast7Days(app)
            _ui.update { state ->
                val merged = overlayHealthDays(state.lifeHistory, snap.days)
                val prev = state.healthSnapshot
                val combined = snap.copy(
                    stressScore = snap.stressScore ?: prev.stressScore,
                    readinessScore = snap.readinessScore ?: prev.readinessScore,
                    paiScore = snap.paiScore ?: prev.paiScore,
                    sleepScore = snap.sleepScore ?: prev.sleepScore,
                    restingHrBpm = snap.restingHrBpm ?: prev.restingHrBpm,
                    hrvMs = snap.hrvMs ?: prev.hrvMs,
                    spo2Pct = snap.spo2Pct ?: prev.spo2Pct,
                    latestHrBpm = snap.latestHrBpm ?: prev.latestHrBpm,
                )
                state.copy(
                    hasHealthConnectAccess = true,
                    healthConnectStatus = snap.status,
                    healthSnapshot = combined,
                    lifeHistory = merged,
                )
            }
        }
    }

    /**
     * Single source of truth for Zepp-derived fields (sleep, steps).
     * Health Connect (phone, direct from Zepp) wins whenever it has a value for that day.
     * The PC hub only fills days/fields Health Connect doesn't cover, and every day is keyed by MM-dd
     * so the same date can never appear twice.
     */
    private fun resolveShortDate(mmdd: String, today: LocalDate): LocalDate {
        val parts = mmdd.takeLast(5).split("-")
        val m = parts.getOrNull(0)?.toIntOrNull() ?: return today
        val d = parts.getOrNull(1)?.toIntOrNull() ?: return today
        val candidate = runCatching { LocalDate.of(today.year, m, d) }.getOrNull() ?: return today
        return if (candidate.isAfter(today.plusDays(1))) candidate.minusYears(1) else candidate
    }

    private fun overlayHealthDays(history: List<LifeDay>, hcDays: List<LifeDay>): List<LifeDay> {
        val byKey = linkedMapOf<String, LifeDay>()
        history.forEach { byKey[it.date.takeLast(5)] = it.copy(date = it.date.takeLast(5)) }
        hcDays.forEach { hc ->
            val key = hc.date.takeLast(5)
            val prev = byKey[key]
            val hcHasData = hc.sleepHours > 0f || hc.steps > 0
            byKey[key] = if (prev == null) {
                hc.copy(date = key)
            } else {
                prev.copy(
                    date = key,
                    sleepHours = if (hc.sleepHours > 0f) hc.sleepHours else prev.sleepHours,
                    steps = if (hc.steps > 0) hc.steps else prev.steps,
                    source = if (hcHasData) "health_connect" else prev.source,
                )
            }
        }
        val today = LocalDate.now()
        return byKey.values
            .sortedBy { resolveShortDate(it.date, today) }
            .takeLast(30)
    }


    fun setThemePreset(id: String) {
        val preset = CaltThemes.byId(id)
        val dark = if (preset.preferDark) true else _ui.value.themeDark
        prefs.edit()
            .putString("theme_preset", preset.id)
            .putBoolean("theme_dark", dark)
            .apply()
        _ui.update {
            it.copy(
                themePresetId = preset.id,
                themeDark = dark,
            )
        }
    }

    fun setThemeDark(dark: Boolean) {
        if (_ui.value.themePresetId.let { CaltThemes.byId(it).preferDark } && !dark) return
        prefs.edit().putBoolean("theme_dark", dark).apply()
        _ui.update { it.copy(themeDark = dark) }
    }

    fun setBackgroundStyle(style: String) {
        prefs.edit().putString("bg_style", style).apply()
        _ui.update { it.copy(backgroundStyle = style) }
    }

    fun setBgIntensity(intensity: Float) {
        val v = intensity.coerceIn(0.2f, 1.8f)
        prefs.edit().putFloat("bg_intensity", v).apply()
        _ui.update { it.copy(bgIntensity = v) }
    }

    fun setContourStyle(style: com.calt.focus.ui.theme.ContourStyle) {
        val clean = style.copy(
            scale = style.scale.coerceIn(0.65f, 1.4f),
            thickness = style.thickness.coerceIn(0.55f, 1.6f),
        )
        prefs.edit()
            .putBoolean("contour_enabled", clean.enabled)
            .putString("contour_font", clean.font)
            .putString("contour_palette", clean.palette)
            .putString("contour_core", clean.coreFill)
            .putFloat("contour_scale", clean.scale)
            .putFloat("contour_thickness", clean.thickness)
            .apply()
        _ui.update { it.copy(contourStyle = clean) }
    }

    fun setNavMode(mode: String) {
        val clean = if (mode == "sidebar") "sidebar" else "matrix"
        prefs.edit().putString("nav_mode", clean).apply()
        _ui.update { it.copy(navMode = clean) }
    }

    fun navigate(dest: Destination) {
        _ui.update { it.copy(destination = dest) }
        if (dest == Destination.Notes) refreshNoteLibrary()
        if (dest == Destination.LocalAi) openLocalAi()
    }

    fun markBible(slot: String, done: Boolean) {
        val key = when (slot) {
            "afternoon" -> "bible_afternoon"
            "evening" -> "bible_evening"
            else -> "bible_morning"
        }
        prefs.edit().putBoolean(key, done).apply()
        _ui.update {
            when (slot) {
                "afternoon" -> it.copy(afternoonBible = done)
                "evening" -> it.copy(eveningBible = done)
                else -> it.copy(morningBible = done)
            }
        }
        if (!_ui.value.hubReachable) return
        viewModelScope.launch {
            val err = CaltHubClient.markBibleOnPc(_ui.value.hubConfig, slot, done)
            val msg = if (err == null) "Bible $slot marked on the PC too" else "Saved on phone · PC: $err"
            val now = CaltHubClient.fetchFocusNow(_ui.value.hubConfig)
            _ui.update { it.copy(lastActionMessage = msg, focusNow = now ?: it.focusNow) }
        }
    }

    fun refreshFocusNow() {
        if (!_ui.value.hubReachable) return
        viewModelScope.launch {
            val now = CaltHubClient.fetchFocusNow(_ui.value.hubConfig)
            com.calt.focus.system.AppBlocker.updateFocusState(getApplication(), now, _ui.value.blocks)
            _ui.update { it.copy(focusNow = now ?: it.focusNow) }
        }
    }

    private fun pushPhoneDay() {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val s = _ui.value
            val unlocks = withContext(Dispatchers.IO) {
                ScreenTimeTracker.dailyUnlocks(ctx, 1).lastOrNull()?.second ?: 0
            }
            val today = LocalDate.now()
            val spend = com.calt.focus.capture.SpendLedger.total(s.timelineEvents, today, today)
            val monthStart = today.withDayOfMonth(1)
            val monthSpend = com.calt.focus.capture.SpendLedger.total(s.timelineEvents, monthStart, today)
            val byCat = s.timelineEvents
                .filter { e ->
                    val d = java.time.Instant.ofEpochMilli(e.startTimeMillis).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                    (e.amountInr ?: 0.0) > 0.0 && !d.isBefore(monthStart) && !d.isAfter(today)
                }
                .groupBy { it.category.name }
                .mapValues { (_, list) -> list.sumOf { it.amountInr ?: 0.0 } }
            CaltHubClient.pushPhoneDay(
                config = s.hubConfig,
                screenMinutes = s.usageRows.sumOf { it.minutesToday },
                distractionMinutes = s.distractionMinutesToday,
                unlocks = unlocks,
                topApps = s.usageRows.sortedByDescending { it.minutesToday }.map { it.label to it.minutesToday },
                spendInr = spend,
                bible = mapOf(
                    "morning" to s.morningBible,
                    "afternoon" to s.afternoonBible,
                    "evening" to s.eveningBible,
                ),
                monthSpendInr = monthSpend,
                budgetTotalInr = s.monthlyBudget.totalInr,
                spendByCategoryInr = byCat,
                recentEvents = s.timelineEvents
                    .filter { (it.amountInr ?: 0.0) > 0.0 }
                    .sortedByDescending { it.startTimeMillis },
                // Sealed data never leaves the phone in clear text when the Personal Vault is on.
                todos = if (com.calt.focus.system.PersonalVault.isEnabled(ctx)) null else s.todos,
                journal = if (com.calt.focus.system.PersonalVault.isEnabled(ctx)) null else s.journalText,
            )
        }
    }

    fun confirmPlan(confirmed: Boolean) {
        prefs.edit().putBoolean("plan_confirmed", confirmed).apply()
        _ui.update { it.copy(planConfirmed = confirmed) }
    }

    fun updateJournal(text: String) {
        prefs.edit().putString("journal_text", text).apply()
        _ui.update { it.copy(journalText = text) }
    }

    fun refreshNoteLibrary() {
        viewModelScope.launch {
            val cfg = _ui.value.hubConfig
            val files = CaltHubClient.fetchNoteTree(cfg)
            _ui.update {
                it.copy(
                    noteFiles = files ?: it.noteFiles,
                    noteStatus = if (files == null) {
                        "Notes need the Calt hub. Restart it, then sync."
                    } else {
                        "${files.size} notes · caching offline…"
                    },
                )
            }
            if (files != null && files.isNotEmpty()) {
                var cached = 0
                for (f in files) {
                    if (CaltHubClient.isNoteCached(cfg, f.path) || CaltHubClient.fetchNoteFile(cfg, f.path) != null) {
                        cached++
                    }
                }
                _ui.update { it.copy(noteStatus = "$cached of ${files.size} notes cached offline") }
            }
        }
    }

    fun openNote(path: String) {
        viewModelScope.launch {
            _ui.update { it.copy(noteStatus = "Opening $path", openTopicId = "") }
            val payload = CaltHubClient.fetchNoteFile(_ui.value.hubConfig, path)
            if (payload == null || payload.optBoolean("ok", true).not()) {
                _ui.update { it.copy(noteStatus = payload?.optString("detail") ?: "Could not open note") }
                return@launch
            }
            val ext = payload.optString("ext", "")
            val text = payload.optString("text", "")
            val first = if (ext == "md" || ext == "txt" || ext == "ipynb") {
                NoteFormat.topics(text).firstOrNull()?.id.orEmpty()
            } else {
                ""
            }
            _ui.update {
                it.copy(
                    openNotePath = path,
                    openNoteExt = ext,
                    openNoteText = text,
                    openNoteBase64 = payload.optString("base64", ""),
                    openTopicId = first,
                    noteStatus = path,
                )
            }
        }
    }

    fun selectTopic(id: String) {
        _ui.update { it.copy(openTopicId = id) }
    }

    fun refreshPermissionsAndUsage() {
        val ctx = getApplication<Application>()
        viewModelScope.launch { refreshPermissionsNow(ctx) }
        refreshFocusNow()
    }

    fun addManualSpend(title: String, amount: Double, category: EventCategory) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) {
                TimelineEventStore.record(
                    ctx,
                    TimelineEvent(
                        category = category,
                        title = title,
                        amountInr = amount,
                        source = com.calt.focus.capture.IngestionSource.MANUAL,
                    ),
                )
            }
            _ui.update { it.copy(timelineEvents = list, lastActionMessage = "Added ₹${"%.0f".format(amount)} · $title") }
        }
    }

    fun onSmsPermissionResult(granted: Boolean) {
        val ctx = getApplication<Application>()
        if (!granted) {
            _ui.update {
                it.copy(lastActionMessage = "SMS access was not given. If Android blocked it: App info → ⋮ → Allow restricted settings.")
            }
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(lastActionMessage = "Reading bank SMS from the last 90 days…") }
            val n = withContext(Dispatchers.IO) { com.calt.focus.capture.BankSms.backfill(ctx) }
            val list = withContext(Dispatchers.IO) { TimelineEventStore.loadAll(ctx) }
            _ui.update {
                it.copy(hasSmsAccess = true, timelineEvents = list, lastActionMessage = "Found $n bank debits")
            }
        }
    }

    /** Adds Scaler job mail to the to-do list. Returns null when there is nothing new or the vault is locked. */
    private fun mergeGmailJobs(ctx: Context): List<TodoItem>? {
        val jobs = com.calt.focus.capture.GmailReceipts.pendingJobs(ctx)
        if (jobs.isEmpty()) return null
        if (PersonalVault.isActive() && !PersonalVault.isUnlocked()) return null
        val existing = _ui.value.todos
        val fresh = jobs.filter { job -> existing.none { it.id == job.id || it.title.equals(job.title, true) } }
        val next = if (fresh.isEmpty()) existing else fresh.map { TodoItem(it.id, it.title, false, it.atMillis) } + existing
        if (fresh.isNotEmpty()) {
            saveTodos(next)
            fresh.forEach { com.calt.focus.system.AssistantReminders.schedule(ctx, it.id, it.title, it.atMillis) }
        }
        com.calt.focus.capture.GmailReceipts.ackJobs(ctx, jobs.map { it.id })
        return next
    }

    private fun gmailSyncNote(email: String, res: com.calt.focus.capture.GmailReceipts.SyncResult): String {
        val who = email.ifBlank { "Gmail" }
        val where = when (res.lane) {
            "Caught up" -> "caught up"
            "" -> "Scaler jobs first"
            else -> "${res.lane} first"
        }
        val bits = buildList {
            if (res.jobs > 0) add("${res.jobs} job reminder${if (res.jobs == 1) "" else "s"}")
            if (res.added > 0) add("${res.added} order${if (res.added == 1) "" else "s"}")
        }
        val found = if (bits.isEmpty()) "" else " · " + bits.joinToString(", ")
        val left = if (res.queued > 0) " · ${res.queued} left, continues on its own" else " · continues on its own"
        return "Verified $who · $where$found$left"
    }

    /** Called when Google sign-in fails or is cancelled; saves the reason so the Spend card shows it. */
    fun onGmailFailure(message: String) {
        val ctx = getApplication<Application>()
        com.calt.focus.capture.GmailReceipts.recordError(ctx, message)
        _ui.update { it.copy(gmailError = message, lastActionMessage = message) }
    }

    /** Called with a Gmail access token after the sign-in screen. */
    fun onGmailToken(token: String?) {
        val ctx = getApplication<Application>()
        if (token == null) {
            onGmailFailure("Gmail sign-in did not return a token. Tap Connect again.")
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(lastActionMessage = "Verifying Gmail & reading order receipts…") }
            val res = withContext(Dispatchers.IO) { com.calt.focus.capture.GmailReceipts.sync(ctx, token) }
            val st = withContext(Dispatchers.IO) { com.calt.focus.capture.GmailReceipts.status(ctx) }
            val list = withContext(Dispatchers.IO) { TimelineEventStore.loadAll(ctx) }
            val jobs = mergeGmailJobs(ctx)
            _ui.update {
                it.copy(
                    timelineEvents = list,
                    gmailConnected = st.connected,
                    gmailLastSync = st.lastSyncMs,
                    gmailEmail = st.email,
                    gmailMessagesTotal = st.messagesTotal,
                    gmailVerifiedMs = st.verifiedAtMs,
                    gmailError = st.lastError,
                    gmailLane = st.lane,
                    gmailQueued = st.queued,
                    gmailNextMs = st.nextSyncMs,
                    todos = if (jobs == null) it.todos else jobs,
                    lastActionMessage = res.error ?: gmailSyncNote(st.email, res),
                )
            }
        }
    }

    /** Starts CALT Focus on the PC through the hub over Tailscale. */
    fun startPcDesktop() {
        viewModelScope.launch {
            _ui.update { it.copy(lastActionMessage = "Asking your PC to open CALT Focus…") }
            val msg = CaltHubClient.startPcDesktop(_ui.value.hubConfig)
            _ui.update {
                it.copy(lastActionMessage = msg ?: "Could not reach the PC hub. Check Tailscale is on for both devices.")
            }
        }
    }

    /** Sends a remote control command (lock, sleep, volume, media) to the PC over Tailscale. */
    fun sendPcControl(action: String) {
        viewModelScope.launch {
            val msg = CaltHubClient.sendPcControl(_ui.value.hubConfig, action)
            _ui.update {
                it.copy(lastActionMessage = msg ?: "Could not reach PC hub. Check Tailscale.")
            }
        }
    }

    /** Pushes the phone's current clipboard (text or copied image) to the PC clipboard. */
    fun pushClipboardToPc() {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            _ui.update { it.copy(lastActionMessage = "Sending clipboard to PC…") }
            val msg = com.calt.focus.system.CaltClipboardBridge.pushCurrentClipboard(ctx, _ui.value.hubConfig)
            _ui.update { it.copy(lastActionMessage = msg) }
        }
    }

    /** Pushes a picked image URI to the PC's Windows clipboard (Ctrl+V ready). */
    fun pushClipboardImageToPc(uri: android.net.Uri) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            _ui.update { it.copy(lastActionMessage = "Sending image to PC clipboard…") }
            val msg = com.calt.focus.system.CaltClipboardBridge.pushImageUri(ctx, uri, _ui.value.hubConfig)
            _ui.update { it.copy(lastActionMessage = msg) }
        }
    }

    /** Pulls the PC's clipboard text and copies it to the phone clipboard. */
    fun pullClipboardFromPc() {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val (text, err) = CaltHubClient.pullPcClipboard(_ui.value.hubConfig)
            if (err != null) {
                _ui.update { it.copy(lastActionMessage = err) }
                return@launch
            }
            if (text.isNullOrEmpty()) {
                _ui.update { it.copy(lastActionMessage = "PC clipboard is empty.") }
                return@launch
            }
            val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("PC Clipboard", text))
            val preview = text.replace('\n', ' ').trim().take(48)
            _ui.update { it.copy(lastActionMessage = "Copied from PC: $preview") }
        }
    }

    fun syncBlockerProfilesToPc() {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val payload = com.calt.focus.system.AppBlocker.exportProfilesJson(ctx)
            val ok = CaltHubClient.pushBlockerProfiles(_ui.value.hubConfig, payload)
            if (ok) {
                _ui.update { it.copy(lastActionMessage = "App blocker profiles synced to PC") }
            }
        }
    }

    fun clearUnmatched() {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            withContext(Dispatchers.IO) { com.calt.focus.capture.UnmatchedNotices.clear(ctx) }
            _ui.update { it.copy(unmatched = emptyList()) }
        }
    }

    fun addTimedReminder(title: String, atMillis: Long) {
        val clean = title.trim()
        if (clean.isBlank()) return
        val ctx = getApplication<Application>()
        val id = "rem_${System.currentTimeMillis()}"
        val item = TodoItem(id = id, title = clean, done = false, remindAtMillis = atMillis)
        val next = listOf(item) + _ui.value.todos
        _ui.update { it.copy(todos = next, lastActionMessage = "Reminder set: $clean") }
        saveTodos(next)
        com.calt.focus.system.AssistantReminders.schedule(ctx, id, clean, atMillis)
    }

    fun acceptMessageReminder(id: String) {
        val ctx = getApplication<Application>()
        val found = _ui.value.messageReminders.firstOrNull { it.id == id } ?: return
        addTimedReminder(found.title, found.remindAtMillis)
        viewModelScope.launch {
            val rest = withContext(Dispatchers.IO) { com.calt.focus.capture.MessageReminders.dismiss(ctx, id) }
            _ui.update { it.copy(messageReminders = rest) }
        }
    }

    fun dismissMessageReminder(id: String) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val rest = withContext(Dispatchers.IO) { com.calt.focus.capture.MessageReminders.dismiss(ctx, id) }
            _ui.update { it.copy(messageReminders = rest) }
        }
    }

    fun scanMessageReminders() {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val added = withContext(Dispatchers.IO) { com.calt.focus.capture.MessageReminders.scanRecentSms(ctx, 7) }
            val list = withContext(Dispatchers.IO) { com.calt.focus.capture.MessageReminders.load(ctx) }
            _ui.update {
                it.copy(
                    messageReminders = list,
                    lastActionMessage = if (added > 0) "Found $added reminders from recent messages" else "No new message reminders found",
                )
            }
        }
    }

    fun runDriveBackup(passphrase: String, restore: Boolean) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            _ui.update { it.copy(lastActionMessage = if (restore) "Restoring encrypted backup & rules from PC…" else "Encrypting & saving backup + rules to PC…") }
            val cfg = _ui.value.hubConfig
            val res = withContext(Dispatchers.IO) {
                if (restore) com.calt.focus.system.DriveBackup.restoreFromHub(ctx, cfg, passphrase)
                else com.calt.focus.system.DriveBackup.backupToHub(ctx, cfg, passphrase)
            }
            if (restore && res.ok) {
                refreshPermissionsNow(ctx)
                _ui.update {
                    it.copy(
                        monthlyBudget = loadBudget(prefs),
                        journalText = prefs.getString("journal_text", "") ?: "",
                        sharedBreakRules = com.calt.focus.system.SharedRulesStore.loadBreak(ctx),
                        sharedGamingRules = com.calt.focus.system.SharedRulesStore.loadGaming(ctx),
                        lastActionMessage = res.message,
                    )
                }
            } else {
                _ui.update {
                    it.copy(
                        lastDriveBackupMs = com.calt.focus.system.DriveBackup.lastBackupMillis(ctx),
                        lastDriveBackupBytes = com.calt.focus.system.DriveBackup.lastBackupBytes(ctx),
                        sharedBreakRules = com.calt.focus.system.SharedRulesStore.loadBreak(ctx),
                        sharedGamingRules = com.calt.focus.system.SharedRulesStore.loadGaming(ctx),
                        lastActionMessage = res.message,
                    )
                }
            }
        }
    }

    fun syncDriveRules(passphrase: String) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            _ui.update { it.copy(lastActionMessage = "Syncing Break & Gaming rules with PC…") }
            val res = withContext(Dispatchers.IO) {
                val t = com.calt.focus.system.DriveBackup.target(_ui.value.hubConfig)
                    ?: return@withContext com.calt.focus.system.DriveBackup.Result(false,
                        "PC hub not reachable. Check Tailscale or Wi-Fi.")
                com.calt.focus.system.DriveBackup.syncRulesWithHub(ctx, t, passphrase)
            }
            _ui.update {
                it.copy(
                    sharedBreakRules = com.calt.focus.system.SharedRulesStore.loadBreak(ctx),
                    sharedGamingRules = com.calt.focus.system.SharedRulesStore.loadGaming(ctx),
                    lastActionMessage = res.message,
                )
            }
        }
    }

    fun updateSharedBreakRules(rules: com.calt.focus.system.SharedBreakRules) {
        val ctx = getApplication<Application>()
        com.calt.focus.system.SharedRulesStore.saveBreak(ctx, rules, bumpTimestamp = true)
        _ui.update {
            it.copy(
                sharedBreakRules = com.calt.focus.system.SharedRulesStore.loadBreak(ctx),
                lastActionMessage = "Break rules saved (${rules.workMinutes}m work / ${rules.breakMinutes}m break). Tap Sync rules to push to PC.",
            )
        }
    }

    fun updateSharedGamingRules(rules: com.calt.focus.system.SharedGamingRules) {
        val ctx = getApplication<Application>()
        com.calt.focus.system.SharedRulesStore.saveGaming(ctx, rules, bumpTimestamp = true)
        _ui.update {
            it.copy(
                sharedGamingRules = com.calt.focus.system.SharedRulesStore.loadGaming(ctx),
                lastActionMessage = "Gaming rules saved (cap ${rules.preStudyGameCapMin}m). Tap Sync rules to push to PC.",
            )
        }
    }

    fun saveMonthlyBudget(budget: com.calt.focus.data.MonthlyBudget) {
        val edit = prefs.edit().putFloat("budget_total_inr", budget.totalInr.toFloat())
        EventCategory.entries.forEach { c ->
            val cap = budget.categoryCaps[c] ?: 0.0
            edit.putFloat("budget_cap_${c.name}", cap.toFloat())
        }
        edit.apply()
        _ui.update {
            it.copy(
                monthlyBudget = budget,
                lastActionMessage = if (budget.totalInr > 0) "Monthly budget set to ₹${"%.0f".format(budget.totalInr)}" else "Monthly budget cleared",
            )
        }
    }

    private fun loadBudget(p: android.content.SharedPreferences): com.calt.focus.data.MonthlyBudget {
        val total = p.getFloat("budget_total_inr", 0f).toDouble()
        val caps = buildMap {
            EventCategory.entries.forEach { c ->
                val v = p.getFloat("budget_cap_${c.name}", 0f).toDouble()
                if (v > 0) put(c, v)
            }
        }
        return com.calt.focus.data.MonthlyBudget(totalInr = total, categoryCaps = caps)
    }

    fun recategorizeSpend(ids: List<String>, category: EventCategory) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) { TimelineEventStore.updateCategory(ctx, ids, category) }
            _ui.update { it.copy(timelineEvents = list, lastActionMessage = "Moved to ${category.label}") }
        }
    }

    fun toggleSpendExcluded(ids: List<String>, excluded: Boolean) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) { TimelineEventStore.setExcluded(ctx, ids, excluded) }
            _ui.update {
                it.copy(
                    timelineEvents = list,
                    lastActionMessage = if (excluded) "Excluded from budget (Split)" else "Included in budget",
                )
            }
        }
    }

    fun removeTimelineEvents(ids: List<String>) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            var list = _ui.value.timelineEvents
            withContext(Dispatchers.IO) { ids.forEach { list = TimelineEventStore.remove(ctx, it) } }
            _ui.update { it.copy(timelineEvents = list) }
        }
    }

    /** Edits a parsed spend's title and amount from the Tracker page. */
    fun renameTimelineEvent(id: String, title: String, amountInr: Double?) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) { TimelineEventStore.rename(ctx, id, title, amountInr) }
            _ui.update { it.copy(timelineEvents = list, lastActionMessage = "Saved") }
        }
    }

    /** Removes a line from the Local AI / Tracker log. Does not delete the spend itself. */
    fun removeReviewCard(id: String) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val cards = withContext(Dispatchers.IO) {
                com.calt.focus.capture.ReviewFeed.remove(ctx, id)
                com.calt.focus.capture.ReviewFeed.cards(ctx)
            }
            _ui.update { it.copy(reviewCards = cards) }
        }
    }

    fun removeTimelineEvent(id: String) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) { TimelineEventStore.remove(ctx, id) }
            _ui.update { it.copy(timelineEvents = list) }
        }
    }

    fun downloadAllNotes() {
        viewModelScope.launch {
            val files = _ui.value.noteFiles
            if (files.isEmpty()) {
                _ui.update { it.copy(noteStatus = "Connect to the hub once to list notes, then save them.") }
                return@launch
            }
            var saved = 0
            files.forEachIndexed { i, f ->
                _ui.update { it.copy(noteStatus = "Saving ${i + 1} of ${files.size} for offline…") }
                if (CaltHubClient.fetchNoteFile(_ui.value.hubConfig, f.path) != null) saved++
            }
            _ui.update { it.copy(noteStatus = "$saved of ${files.size} notes available offline") }
        }
    }

    private suspend fun refreshPermissionsNow(ctx: Application) {
        val hasNotif = NutriNotifier.hasNotificationPermission(ctx)
        val hasUsage = withContext(Dispatchers.IO) { ScreenTimeTracker.hasUsagePermission(ctx) }
        val hasListener = withContext(Dispatchers.IO) { TimelineEventStore.hasNotificationListenerAccess(ctx) }
        val hasSms = com.calt.focus.capture.BankSms.hasPermission(ctx)
        if (hasSms && System.currentTimeMillis() - com.calt.focus.capture.BankSms.lastScanMillis(ctx) > 30 * 60 * 1000L) {
            withContext(Dispatchers.IO) { com.calt.focus.capture.BankSms.backfill(ctx) }
        }
        val captured = withContext(Dispatchers.IO) { TimelineEventStore.loadAll(ctx) }
        val unmatchedNow = withContext(Dispatchers.IO) { com.calt.focus.capture.UnmatchedNotices.load(ctx) }
        val msgReminders = withContext(Dispatchers.IO) { com.calt.focus.capture.MessageReminders.load(ctx) }
        val rows = if (hasUsage) withContext(Dispatchers.IO) { ScreenTimeTracker.readTodayUsage(ctx) } else emptyList()
        val gSt = com.calt.focus.capture.GmailReceipts.status(ctx)
        val jobs = mergeGmailJobs(ctx)
        _ui.update { state ->
            val today = LocalDate.now().toString().takeLast(5)
            val screenH = rows.sumOf { it.minutesToday } / 60f
            val updatedHistory = state.lifeHistory.toMutableList()
            val idx = updatedHistory.indexOfFirst { it.date == today }
            if (idx >= 0) {
                updatedHistory[idx] = updatedHistory[idx].copy(
                    screenHours = screenH,
                    mealsCount = state.meals.size,
                )
            } else {
                updatedHistory.add(
                    LifeDay(
                        date = today,
                        sleepHours = 0f,
                        studyMinutes = 0,
                        steps = 0,
                        screenHours = screenH,
                        mealsCount = state.meals.size,
                        source = "android_live",
                    )
                )
            }
                state.copy(
                hasUsagePermission = hasUsage,
                hasNotificationPermission = hasNotif,
                hasNotificationListenerAccess = hasListener,
                hasSmsAccess = hasSms,
                gmailConnected = gSt.connected,
                gmailLastSync = gSt.lastSyncMs,
                gmailEmail = gSt.email,
                gmailMessagesTotal = gSt.messagesTotal,
                gmailVerifiedMs = gSt.verifiedAtMs,
                gmailError = gSt.lastError,
                gmailLane = gSt.lane,
                gmailQueued = gSt.queued,
                gmailNextMs = gSt.nextSyncMs,
                todos = jobs ?: state.todos,
                unmatched = unmatchedNow,
                messageReminders = msgReminders,
                timelineEvents = captured,
                usageRows = rows,
                lifeHistory = updatedHistory,
            )
        }
    }

    fun syncWithHub() {
        syncHealthConnect()
        viewModelScope.launch {
            _ui.update { it.copy(syncing = true) }
            val result = CaltHubClient.syncAll(_ui.value.hubConfig)
            val remoteTodos = CaltHubClient.fetchTodos(_ui.value.hubConfig)
            _ui.update { state ->
                val history = state.lifeHistory.toMutableList()
                if (result.todayLife != null) {
                    val shortDate = result.todayLife.date.takeLast(5)
                    val pcTodayH = (result.screenSummary?.pcMinutes ?: 0) / 60f
                    val merged = result.todayLife.copy(
                        date = shortDate,
                        screenHours = maxOf(result.todayLife.screenHours, state.totalScreenHoursToday),
                        pcScreenHours = pcTodayH,
                        mealsCount = maxOf(result.todayLife.mealsCount, state.meals.size),
                    )
                    val idx = history.indexOfFirst { it.date == shortDate }
                    if (idx >= 0) history[idx] = merged else history.add(merged)
                }
                result.screenSummary?.history?.forEach { pt ->
                    val sd = pt.date.takeLast(5)
                    val idx = history.indexOfFirst { it.date == sd }
                    if (idx >= 0) {
                        history[idx] = history[idx].copy(
                            pcScreenHours = pt.pcHours,
                            screenHours = maxOf(history[idx].screenHours, pt.phoneHours),
                        )
                    } else if (pt.pcHours > 0f || pt.phoneHours > 0f) {
                        history.add(
                            LifeDay(
                                date = sd,
                                sleepHours = 0f,
                                studyMinutes = 0,
                                steps = 0,
                                screenHours = pt.phoneHours,
                                mealsCount = 0,
                                source = "screen_summary",
                                pcScreenHours = pt.pcHours,
                            )
                        )
                    }
                }
                val todayIso = LocalDate.now().toString()
                val pcBible = result.pcBible?.takeIf { it.day == todayIso }
                // A slot finished on either device counts as finished on both.
                val morning = state.morningBible || pcBible?.morning?.done == true
                val afternoon = state.afternoonBible || pcBible?.afternoon?.done == true
                val evening = state.eveningBible || pcBible?.evening?.done == true
                prefs.edit()
                    .putBoolean("bible_morning", morning)
                    .putBoolean("bible_afternoon", afternoon)
                    .putBoolean("bible_evening", evening)
                    .apply()
                state.copy(
                    syncing = false,
                    hubReachable = result.reachable,
                    hubStatus = result.statusMessage,
                    blocks = result.blocks
                        .filter { it.date.isBlank() || it.date == todayIso },
                    weekBlocks = result.blocks.filter { it.date.isNotBlank() },
                    focusNow = result.focusNow,
                    pcBible = pcBible ?: state.pcBible,
                    screenSummary = result.screenSummary ?: state.screenSummary,
                    combinedGoals = result.combinedGoals ?: state.combinedGoals,
                    morningBible = morning,
                    afternoonBible = afternoon,
                    eveningBible = evening,
                    meals = if (result.meals.isNotEmpty()) result.meals else state.meals,
                    todos = remoteTodos ?: state.todos,
                    lifeHistory = overlayHealthDays(history, state.healthSnapshot.days),
                    healthSnapshot = result.bodyVitals?.let { bv ->
                        val cur = state.healthSnapshot
                        cur.copy(
                            latestHrBpm = cur.latestHrBpm ?: bv.hrLast,
                            restingHrBpm = cur.restingHrBpm ?: bv.restingHr,
                            hrvMs = cur.hrvMs ?: bv.hrvMs,
                            spo2Pct = cur.spo2Pct ?: bv.spo2Pct,
                            stressScore = bv.stressScore ?: cur.stressScore,
                            readinessScore = bv.readinessScore ?: cur.readinessScore,
                            paiScore = bv.paiScore ?: cur.paiScore,
                            sleepScore = bv.sleepScore ?: cur.sleepScore,
                        )
                    } ?: state.healthSnapshot,
                ).also { next ->
                    if (remoteTodos != null) saveTodos(next.todos)
                }
            }
            com.calt.focus.system.AppBlocker.updateFocusState(getApplication(), result.focusNow, result.blocks)
            val appCtx = getApplication<Application>()
            val curState = _ui.value
            val prof = result.focusNow?.blockerProfile?.ifBlank { null }
                ?: result.focusNow?.effective
                ?: com.calt.focus.system.AppBlocker.currentMode(appCtx).first
            val headline = result.focusNow?.blockTitle?.ifBlank { null }
                ?: result.focusNow?.reason
                ?: "Open day board"
            val until = result.focusNow?.blockEndClock.orEmpty()
            val bibleDone = listOf(curState.morningBible, curState.afternoonBible, curState.eveningBible).count { it }
            com.calt.focus.system.CaltFocusWidget.updateState(
                appCtx,
                prof,
                headline,
                curState.combinedGoals?.score,
                bibleDone,
                com.calt.focus.system.AppBlocker.isEnabled(appCtx),
            )
            com.calt.focus.system.FocusPillNotifier.sync(appCtx, prof, headline, until)
            com.calt.focus.system.CaltDayWidget.updateBlocks(appCtx, curState.blocks)
            if (result.reachable) {
                val remoteProfs = CaltHubClient.fetchBlockerProfiles(_ui.value.hubConfig)
                if (remoteProfs != null && (remoteProfs.optJSONObject("profiles")?.length() ?: 0) > 0) {
                    com.calt.focus.system.AppBlocker.importProfilesJson(getApplication(), remoteProfs)
                } else {
                    CaltHubClient.pushBlockerProfiles(
                        _ui.value.hubConfig,
                        com.calt.focus.system.AppBlocker.exportProfilesJson(getApplication()),
                    )
                }
                pushPhoneDay()
                val s = _ui.value
                val pc = s.pcBible
                if (pc != null) {
                    listOf(
                        "morning" to (s.morningBible && pc.morning?.done == false),
                        "afternoon" to (s.afternoonBible && pc.afternoon?.done == false),
                        "evening" to (s.eveningBible && pc.evening?.done == false),
                    ).filter { it.second }.forEach { (slot, _) ->
                        CaltHubClient.markBibleOnPc(s.hubConfig, slot, true)
                    }
                }
            }
        }
    }

    fun updateHubConfig(baseUrl: String, localBaseUrl: String, ingestKey: String) {
        val cleanUrl = baseUrl.trim().ifEmpty { HubConfig().baseUrl }
        val cleanLocal = localBaseUrl.trim()
        val cleanKey = ingestKey.trim().ifEmpty { "calt-local-wearables" }
        val edit = prefs.edit()
            .putString("hub_url", cleanUrl)
            .putString("hub_local_url", cleanLocal)
        if (PersonalVault.isActive() && PersonalVault.isUnlocked()) {
            val sealed = PersonalVault.seal(cleanKey)
            if (sealed != null) edit.remove("hub_key").putString("hub_key_sealed", sealed)
        } else {
            edit.putString("hub_key", cleanKey).remove("hub_key_sealed")
        }
        edit.apply()
        CaltHubClient.resetActiveBase()
        _ui.update { it.copy(hubConfig = HubConfig(cleanUrl, cleanLocal, cleanKey)) }
        syncWithHub()
    }

    fun toggleSoftSplice(enabled: Boolean) {
        prefs.edit().putBoolean("soft_splice", enabled).apply()
        _ui.update { it.copy(softSpliceEnabled = enabled) }
    }

    fun toggleNutriReminders(enabled: Boolean) {
        prefs.edit().putBoolean("nutri_armed", enabled).apply()
        if (enabled) NutriNotifier.scheduleDailyReminders(getApplication())
        _ui.update {
            it.copy(
                nutriRemindersArmed = enabled,
                lastActionMessage = if (enabled) "NutriNode meal alarms scheduled" else "NutriNode reminders paused",
            )
        }
    }

    fun sendTestMealPing() {
        NutriNotifier.showMealReminder(getApplication(), currentMealSlotName())
        _ui.update { it.copy(lastActionMessage = "Sent ${currentMealSlotName()} notification") }
    }

    fun logQuickFood(food: QuickFood, grams: Int = 100) {
        val factor = grams / 100f
        val meal = NutriMeal(
            id = UUID.randomUUID().toString(),
            mealType = currentMealSlotName(),
            foodName = food.name,
            grams = grams,
            kcal = (food.kcalPer100g * factor).toInt(),
            proteinG = food.proteinPer100g * factor,
            loggedAt = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")),
        )
        _ui.update { state ->
            val updatedMeals = listOf(meal) + state.meals
            val updatedHistory = state.lifeHistory.mapIndexed { i, day ->
                if (i == state.lifeHistory.lastIndex) day.copy(mealsCount = updatedMeals.size) else day
            }
            state.copy(
                meals = updatedMeals,
                lifeHistory = updatedHistory,
                lastActionMessage = "Logged ${meal.foodName} (${meal.kcal} kcal)",
            )
        }
        viewModelScope.launch {
            val ok = CaltHubClient.postMeal(_ui.value.hubConfig, meal)
            if (ok) {
                _ui.update { it.copy(lastActionMessage = "Logged ${meal.foodName} & synced to Hub") }
            }
        }
    }

    fun deleteMeal(meal: NutriMeal) {
        _ui.update { state ->
            state.copy(
                meals = state.meals.filterNot { it.id == meal.id },
                lastActionMessage = "Removed ${meal.foodName}",
            )
        }
        viewModelScope.launch {
            CaltHubClient.deleteMeal(_ui.value.hubConfig, meal.id)
        }
    }

    fun answerMicroQuiz(correct: Boolean) {
        _ui.update { state ->
            state.copy(
                quizzesAnswered = state.quizzesAnswered + 1,
                quizzesCorrect = state.quizzesCorrect + if (correct) 1 else 0,
                activeNoteIndex = (state.activeNoteIndex + 1) % CaltHubClient.defaultNotes.size,
                lastActionMessage = if (correct) "Nice! Recall saved." else "Kept the note in rotation.",
            )
        }
    }

    fun addTodo(title: String, remindClock: String) {
        val remindAt = parseTodayClock(remindClock)
        val item = TodoItem(
            id = java.util.UUID.randomUUID().toString(),
            title = title,
            remindAtMillis = remindAt,
        )
        val next = listOf(item) + _ui.value.todos
        _ui.update { it.copy(todos = next, lastActionMessage = if (remindAt != null) "Reminder set" else "Added") }
        saveTodos(next)
        if (remindAt != null) {
            AssistantReminders.schedule(getApplication(), item.id, item.title, remindAt)
        }
        viewModelScope.launch { CaltHubClient.pushTodos(_ui.value.hubConfig, next) }
    }

    fun toggleTodo(item: TodoItem) {
        val next = _ui.value.todos.map { if (it.id == item.id) it.copy(done = !it.done) else it }
        _ui.update { it.copy(todos = next) }
        saveTodos(next)
        viewModelScope.launch { CaltHubClient.pushTodos(_ui.value.hubConfig, next) }
    }

    init {
        _ui.update {
            it.copy(
                brainModelReady = CaltBrain.modelReady(app),
                brainInboxPending = com.calt.focus.capture.BrainInbox.queueSize(app),
                brainFindings = com.calt.focus.capture.BrainInbox.findings(app),
                reviewCards = com.calt.focus.capture.ReviewFeed.cards(app),
                inputLog = com.calt.focus.capture.InputLog.entries(app),
            )
        }
        if (com.calt.focus.brain.AiSwitch.ON_DEVICE_AI) startReviewLoop()
    }

    private fun startReviewLoop() {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            while (isActive) {
                delay(25_000)
                if (_ui.value.brainBusy) continue
                val pending = withContext(Dispatchers.IO) { com.calt.focus.capture.BrainInbox.queueSize(ctx) }
                val ready = CaltBrain.modelReady(ctx)
                if (pending == 0 || !ready) {
                    val cards = withContext(Dispatchers.IO) { com.calt.focus.capture.ReviewFeed.cards(ctx) }
                    _ui.update { it.copy(reviewCards = cards, brainInboxPending = pending) }
                    continue
                }
                _ui.update { it.copy(brainBusy = true, reviewNote = "AI is reading one message…") }
                val added = runCatching { com.calt.focus.capture.BrainInbox.processNext(ctx, 1) }.getOrDefault(0)
                publishReview(ctx, if (added > 0) "AI suggested something. You can add or skip it." else "AI skipped that one. The next check is automatic.")
            }
        }
    }

    private suspend fun publishReview(ctx: Context, note: String, clearBusy: Boolean = true) {
        val cards = withContext(Dispatchers.IO) { com.calt.focus.capture.ReviewFeed.cards(ctx) }
        val findings = withContext(Dispatchers.IO) { com.calt.focus.capture.BrainInbox.findings(ctx) }
        val pending = withContext(Dispatchers.IO) { com.calt.focus.capture.BrainInbox.queueSize(ctx) }
        val inputs = withContext(Dispatchers.IO) { com.calt.focus.capture.InputLog.entries(ctx) }
        _ui.update {
            it.copy(
                brainBusy = if (clearBusy) false else it.brainBusy,
                reviewCards = cards,
                inputLog = inputs,
                reviewNote = note,
                brainFindings = findings,
                brainInboxPending = pending,
            )
        }
    }

    private fun openLocalAi() {
        val ctx = getApplication<Application>()
        if (_ui.value.brainBusy) {
            viewModelScope.launch { publishReview(ctx, _ui.value.reviewNote, clearBusy = false) }
            return
        }
        viewModelScope.launch {
            publishReview(ctx, _ui.value.reviewNote, clearBusy = false)
            if (com.calt.focus.brain.AiSwitch.ON_DEVICE_AI && _ui.value.brainInboxPending > 0 && CaltBrain.modelReady(ctx)) checkReview()
        }
    }

    /** Reads a few waiting messages with the on-device model, one at a time. */
    fun checkReview() {
        val ctx = getApplication<Application>()
        if (_ui.value.brainBusy) return
        if (!CaltBrain.modelReady(ctx)) {
            _ui.update { it.copy(reviewNote = "Rules are still classifying. Import the model on Planner so AI can check the rest.") }
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(brainBusy = true, reviewNote = "AI is reading…") }
            var added = 0
            var looked = 0
            while (looked < 3) {
                val left = withContext(Dispatchers.IO) { com.calt.focus.capture.BrainInbox.queueSize(ctx) }
                if (left == 0) break
                looked += 1
                _ui.update { it.copy(reviewNote = "AI is reading message $looked…") }
                added += runCatching { com.calt.focus.capture.BrainInbox.processNext(ctx, 1) }.getOrDefault(0)
                val cards = withContext(Dispatchers.IO) { com.calt.focus.capture.ReviewFeed.cards(ctx) }
                _ui.update { it.copy(reviewCards = cards) }
                if (looked < 3) delay(1_200)
            }
            val note = when {
                looked == 0 -> "Nothing is waiting. New mail and messages show up here on their own."
                added > 0 -> "AI suggested $added item(s). Add the ones you want."
                else -> "AI checked $looked message(s) and skipped them."
            }
            publishReview(ctx, note)
        }
    }

    fun acceptReview(id: String) {
        val card = _ui.value.reviewCards.firstOrNull { it.id == id } ?: return
        when (card.action) {
            "brain" -> acceptBrainFinding(card.ref)
            "message" -> {
                acceptMessageReminder(card.ref)
                val ctx = getApplication<Application>()
                viewModelScope.launch {
                    withContext(Dispatchers.IO) { com.calt.focus.capture.ReviewFeed.markAdded(ctx, id) }
                    publishReview(ctx, "Added.")
                }
            }
        }
    }

    fun skipReview(id: String) {
        val ctx = getApplication<Application>()
        val card = _ui.value.reviewCards.firstOrNull { it.id == id } ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                if (card.action == "brain") com.calt.focus.capture.BrainInbox.dismiss(ctx, card.ref)
                if (card.action == "message") com.calt.focus.capture.MessageReminders.dismiss(ctx, card.ref)
                com.calt.focus.capture.ReviewFeed.remove(ctx, id)
            }
            val reminders = withContext(Dispatchers.IO) { com.calt.focus.capture.MessageReminders.load(ctx) }
            publishReview(ctx, "Skipped.")
            _ui.update { it.copy(messageReminders = reminders) }
        }
    }

    /** Runs the bundled labeled accuracy test (public Indian SMS benchmark + hand-written cases). */
    fun brainRunBench(quick: Boolean) {
        val ctx = getApplication<Application>()
        if (_ui.value.brainBusy) return
        if (!CaltBrain.modelReady(ctx)) {
            _ui.update { it.copy(brainAnswer = "Import the brain model first to run the test.") }
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(brainBusy = true, brainAnswer = "Testing 0…") }
            val report = runCatching {
                com.calt.focus.brain.BrainBench.run(ctx, if (quick) 21 else Int.MAX_VALUE) { progress ->
                    _ui.update { it.copy(brainAnswer = progress) }
                }
            }.getOrElse { com.calt.focus.brain.BrainBench.Report("Test failed: ${it.message}", 0, 0) }
            _ui.update { it.copy(brainBusy = false, brainAnswer = report.summary) }
        }
    }

    /** Checks the next few incoming items (notifications the rules missed) with the on-device brain. */
    fun brainScanInbox() {
        val ctx = getApplication<Application>()
        if (_ui.value.brainBusy) return
        if (!CaltBrain.modelReady(ctx)) {
            _ui.update { it.copy(brainAnswer = "Import the brain model first to check incoming items.") }
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(brainBusy = true, brainAnswer = "Checking incoming items on your phone…") }
            val added = runCatching { com.calt.focus.capture.BrainInbox.processNext(ctx, 4) }.getOrDefault(0)
            val (findings, pending, cards) = withContext(Dispatchers.IO) {
                Triple(
                    com.calt.focus.capture.BrainInbox.findings(ctx),
                    com.calt.focus.capture.BrainInbox.queueSize(ctx),
                    com.calt.focus.capture.ReviewFeed.cards(ctx),
                )
            }
            _ui.update {
                it.copy(
                    brainBusy = false,
                    brainFindings = findings,
                    brainInboxPending = pending,
                    reviewCards = cards,
                    brainAnswer = if (added > 0) "Found $added item(s) worth adding." else "Nothing new worth adding in this batch.",
                )
            }
        }
    }

    /** Adds a brain finding the user accepted: a spend entry or a timed reminder. */
    fun acceptBrainFinding(id: String) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val finding = withContext(Dispatchers.IO) { com.calt.focus.capture.BrainInbox.take(ctx, id) } ?: return@launch
            when (finding.kind) {
                "SPEND" -> {
                    val list = withContext(Dispatchers.IO) {
                        com.calt.focus.capture.TimelineEventStore.record(
                            ctx,
                            com.calt.focus.capture.TimelineEvent(
                                category = com.calt.focus.capture.SpendCategorizer.classify(finding.title),
                                title = finding.title,
                                amountInr = finding.amountInr,
                                startTimeMillis = finding.createdAtMillis,
                                source = com.calt.focus.capture.IngestionSource.NOTIFICATION,
                                metadata = buildMap {
                                    put("via", "ai")
                                    if (finding.detail.isNotBlank()) put("summary", finding.detail)
                                },
                            ),
                        )
                    }
                    _ui.update { it.copy(timelineEvents = list, lastActionMessage = "Logged spend: ${finding.title}") }
                }
                "REMINDER" -> addTimedReminder(finding.title, finding.remindAtMillis)
                "CLASS" -> addTimedReminder("Class · ${finding.title}", finding.remindAtMillis)
            }
            withContext(Dispatchers.IO) { com.calt.focus.capture.ReviewFeed.markAdded(ctx, finding.id) }
            publishReview(ctx, "Added.")
        }
    }

    fun dismissBrainFinding(id: String) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val findings = withContext(Dispatchers.IO) {
                com.calt.focus.capture.BrainInbox.dismiss(ctx, id)
                com.calt.focus.capture.BrainInbox.findings(ctx)
            }
            _ui.update { it.copy(brainFindings = findings) }
        }
    }

    /** Asks the on-device CALT brain. The model may call tools; results come back as text. */
    fun brainAsk(prompt: String) {
        val clean = prompt.trim()
        if (clean.isBlank() || _ui.value.brainBusy) return
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            _ui.update { it.copy(brainBusy = true, brainAnswer = "Thinking on your phone…") }
            val answer = runCatching { CaltBrain.ask(ctx, clean, brainActions) }
                .getOrElse { "Brain error: ${it.message ?: it.javaClass.simpleName}" }
            _ui.update { it.copy(brainBusy = false, brainAnswer = answer.ifBlank { "No answer" }) }
        }
    }

    /** Copies the model the user picked into the app's models folder. */
    fun brainImportModel(uri: android.net.Uri) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            _ui.update { it.copy(brainBusy = true, brainAnswer = "Copying model…") }
            val res = CaltBrain.importModel(ctx, uri)
            _ui.update {
                it.copy(
                    brainBusy = false,
                    brainModelReady = res.isSuccess,
                    brainAnswer = res.fold(
                        onSuccess = { bytes -> "Model imported (${bytes / 1_000_000} MB). Ask CALT anything." },
                        onFailure = { e -> "Import failed: ${e.message}" },
                    ),
                )
            }
        }
    }

    private val brainPcActions = setOf("lock", "media_play_pause", "media_next", "media_prev", "vol_up", "vol_down")

    private val brainActions = object : BrainActions {
        override suspend fun addTodo(title: String, remindAt: String): String {
            val clean = title.trim()
            if (clean.isBlank()) return "Nothing added: the title was empty."
            withContext(Dispatchers.Main) { this@CaltFocusViewModel.addTodo(clean, remindAt.trim()) }
            return if (remindAt.isBlank()) "Added to-do: $clean" else "Added to-do: $clean at ${remindAt.trim()}"
        }

        override suspend fun listTodos(): String {
            val open = _ui.value.todos.filter { !it.done }
            return if (open.isEmpty()) "No open to-dos." else open.take(12).joinToString("; ") { it.title }
        }

        override suspend fun todayBlocks(): String {
            val blocks = _ui.value.blocks
            return if (blocks.isEmpty()) {
                "No timetable blocks today."
            } else {
                blocks.joinToString("; ") { "${it.startClock}-${it.endClock} ${it.title} (${it.status})" }
            }
        }

        override suspend fun pcControl(action: String): String {
            // The model sometimes says "volume_up" or "play"; map those onto the hub's action names.
            val normalized = when (action.trim().lowercase()) {
                "volume_up", "volume up", "up", "louder" -> "vol_up"
                "volume_down", "volume down", "down", "quieter" -> "vol_down"
                "play", "pause", "play_pause", "play/pause" -> "media_play_pause"
                "next", "skip" -> "media_next"
                "previous", "prev", "back" -> "media_prev"
                else -> action.trim().lowercase()
            }
            if (normalized !in brainPcActions) return "That PC action is not allowed from the brain."
            return CaltHubClient.sendPcControl(_ui.value.hubConfig, normalized) ?: "PC hub unreachable."
        }

        override suspend fun startPc(): String =
            CaltHubClient.startPcDesktop(_ui.value.hubConfig) ?: "PC hub unreachable."

        override suspend fun classifyExpense(description: String): String =
            com.calt.focus.capture.SpendCategorizer.classify(description).label
    }

    private fun parseTodayClock(raw: String): Long? {
        val parts = raw.split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        val cal = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, h)
            set(java.util.Calendar.MINUTE, m)
            set(java.util.Calendar.SECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) add(java.util.Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis
    }

    private fun saveTodos(items: List<TodoItem>) {
        val json = todosToJson(items)
        val edit = prefs.edit()
        if (PersonalVault.isActive() && PersonalVault.isUnlocked()) {
            val sealed = PersonalVault.seal(json) ?: return
            edit.putString("todos_sealed", sealed).remove("todos_json")
        } else if (!PersonalVault.isActive()) {
            edit.putString("todos_json", json).remove("todos_sealed")
        }
        edit.apply()
    }

    private fun todosToJson(items: List<TodoItem>): String {
        val arr = org.json.JSONArray()
        items.forEach { item ->
            arr.put(
                org.json.JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("done", item.done)
                    if (item.remindAtMillis != null) put("remindAtMillis", item.remindAtMillis)
                }
            )
        }
        return arr.toString()
    }

    private fun loadTodos(source: android.content.SharedPreferences): List<TodoItem> {
        val sealed = source.getString("todos_sealed", null)
        val raw = if (!sealed.isNullOrBlank()) {
            PersonalVault.open(sealed) ?: return emptyList()
        } else {
            source.getString("todos_json", null) ?: return emptyList()
        }
        return parseTodoJson(raw)
    }

    private fun parseTodoJson(raw: String): List<TodoItem> {
        return try {
            val arr = org.json.JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val title = o.optString("title", "").trim()
                if (title.isEmpty()) return@mapNotNull null
                TodoItem(
                    id = o.optString("id", "todo-$i"),
                    title = title,
                    done = o.optBoolean("done", false),
                    remindAtMillis = if (o.has("remindAtMillis") && !o.isNull("remindAtMillis")) {
                        o.optLong("remindAtMillis")
                    } else {
                        null
                    },
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun enablePersonalVault(passphrase: String) {
        if (_ui.value.vaultEnabled) return
        val chars = passphrase.toCharArray()
        if (!PersonalVault.enable(getApplication(), chars)) {
            _ui.update { it.copy(lastActionMessage = "Passphrase needs at least 8 characters") }
            return
        }
        val sealedKey = PersonalVault.seal(_ui.value.hubConfig.ingestKey)
        if (sealedKey != null) {
            prefs.edit().remove("hub_key").putString("hub_key_sealed", sealedKey).apply()
        }
        saveTodos(_ui.value.todos)
        TimelineEventStore.reseal(getApplication())
        val items = _ui.value.todos
        val config = _ui.value.hubConfig
        _ui.update {
            it.copy(
                vaultEnabled = true,
                vaultUnlocked = true,
                lastActionMessage = "Personal encryption is on. Lock the app when you step away.",
            )
        }
        viewModelScope.launch { CaltHubClient.pushTodos(config, items) }
    }

    fun unlockPersonalVault(passphrase: String) {
        val chars = passphrase.toCharArray()
        if (!PersonalVault.unlock(getApplication(), chars)) {
            _ui.update { it.copy(lastActionMessage = "Wrong passphrase") }
            return
        }
        val sealedKey = prefs.getString("hub_key_sealed", null)
        val hubKey = sealedKey?.let { PersonalVault.open(it) }
            ?: prefs.getString("hub_key", "calt-local-wearables")
            ?: "calt-local-wearables"
        _ui.update {
            it.copy(
                vaultUnlocked = true,
                hubConfig = it.hubConfig.copy(ingestKey = hubKey),
                todos = loadTodos(prefs),
                lastActionMessage = "Unlocked",
            )
        }
        refreshPermissionsAndUsage()
        syncWithHub()
    }

    fun lockPersonalVault() {
        if (!_ui.value.vaultEnabled) return
        PersonalVault.lock()
        _ui.update {
            it.copy(
                vaultUnlocked = false,
                todos = emptyList(),
                timelineEvents = emptyList(),
                hubConfig = it.hubConfig.copy(ingestKey = ""),
                lastActionMessage = "",
            )
        }
    }

    fun disablePersonalVault() {
        if (!_ui.value.vaultEnabled || !_ui.value.vaultUnlocked) return
        prefs.edit()
            .putString("hub_key", _ui.value.hubConfig.ingestKey)
            .remove("hub_key_sealed")
            .putString("todos_json", todosToJson(_ui.value.todos))
            .remove("todos_sealed")
            .apply()
        TimelineEventStore.releaseToPlain(getApplication())
        PersonalVault.disable(getApplication())
        val items = _ui.value.todos
        val config = _ui.value.hubConfig
        _ui.update {
            it.copy(
                vaultEnabled = false,
                vaultUnlocked = true,
                lastActionMessage = "Encryption is off. This phone stores those notes in readable form again.",
            )
        }
        viewModelScope.launch { CaltHubClient.pushTodos(config, items) }
    }

    fun nextNoteCard() {
        _ui.update { state ->
            state.copy(activeNoteIndex = (state.activeNoteIndex + 1) % CaltHubClient.defaultNotes.size)
        }
    }

    fun simulateCapturedEvent(category: EventCategory) {
        val ctx = getApplication<Application>()
        val parsed = when (category) {
            EventCategory.PAYMENT -> EventCaptureParser.parseNotification(
                packageName = "com.google.android.apps.nbu.paisa.user",
                title = "Google Pay",
                text = "Paid ₹240 to Campus Cafe via UPI",
            )
            EventCategory.FOOD_ORDER -> EventCaptureParser.parseNotification(
                packageName = "in.swiggy.android",
                title = "Swiggy",
                text = "Order placed for ₹340 · Paneer Bowl is being prepared",
            )
            EventCategory.TRAIN_JOURNEY -> EventCaptureParser.parseNotification(
                packageName = "cris.org.in.prs.ima",
                title = "IRCTC Rail Connect",
                text = "PNR: 4829103847 Train: 12723 Telangana Exp ₹785 confirmed",
            )
            else -> null
        } ?: return
        val updated = TimelineEventStore.record(ctx, parsed)
        _ui.update { it.copy(timelineEvents = updated, lastActionMessage = "Captured ${parsed.title}") }
    }

    private fun currentMealSlotName(): String {
        val h = LocalTime.now().hour
        return when {
            h < 11 -> "Breakfast"
            h < 15 -> "Lunch"
            h < 19 -> "Snack"
            else -> "Dinner"
        }
    }
}
