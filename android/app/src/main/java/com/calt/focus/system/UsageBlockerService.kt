package com.calt.focus.system

import android.app.*
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import com.calt.focus.MainActivity
import com.calt.focus.R
import com.calt.focus.data.CaltHubClient
import com.calt.focus.data.HubConfig
import com.calt.focus.ui.BlockOverlayActivity
import kotlinx.coroutines.*

/** User-visible monitor. No screenshots, accessibility events or app-history log. */
class UsageBlockerService : Service() {
    companion object {
        @androidx.annotation.VisibleForTesting
        @Volatile internal var rule: (android.content.Context, String) -> BlockerDecision = AppBlocker::evaluate
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var monitor: Job? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!AppBlocker.isEnabled(this) || !AppBlocker.ready(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (monitor?.isActive == true) return START_STICKY
        val channel = "focus_app_rules"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel, "App blocking", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        startForeground(3619, Notification.Builder(this, channel)
            .setSmallIcon(R.drawable.ic_calt_focus)
            .setContentTitle("CALT app rules are on")
            .setContentText("Checking app names against your schedule")
            .setContentIntent(open).setOngoing(true).build())
        AppBlocker.running.value = true
        scope.launch { syncProfile() }
        monitor = scope.launch {
            try { watch() } finally { stopSelf() }
        }
        return START_STICKY
    }

    // Do not wait for a network request in the foreground-app loop.
    private suspend fun syncProfile() {
        val power = getSystemService(PowerManager::class.java)
        val prefs = getSharedPreferences("calt_focus_prefs", MODE_PRIVATE)
        val defaults = HubConfig()
        while (currentCoroutineContext().isActive) {
            if (!power.isInteractive || PersonalVault.isEnabled(this)) {
                delay(15000)
                continue
            }
            val config = HubConfig(
                baseUrl = prefs.getString("hub_url", null) ?: defaults.baseUrl,
                localBaseUrl = prefs.getString("hub_local_url", null) ?: defaults.localBaseUrl,
                ingestKey = prefs.getString("hub_key", null) ?: defaults.ingestKey,
            )
            if (config.ingestKey.isNotBlank()) {
                val focus = CaltHubClient.fetchFocusNow(config)
                if (focus != null) AppBlocker.updateFocusState(this, focus, emptyList())
            }
            delay(60000)
        }
    }

    private suspend fun watch() {
        val usage = getSystemService(UsageStatsManager::class.java)
        val power = getSystemService(PowerManager::class.java)
        val lock = getSystemService(KeyguardManager::class.java)
        val event = UsageEvents.Event()
        var cursor = System.currentTimeMillis() - 3000
        var top = ""
        var lastLaunch = -3000L
        var checkAt = 0L
        while (currentCoroutineContext().isActive && AppBlocker.isEnabled(this)) {
            val now = System.currentTimeMillis()
            val tick = SystemClock.elapsedRealtime()
            if (tick >= checkAt) {
                if (!AppBlocker.ready(this)) return
                checkAt = tick + 3000
            }
            if (!power.isInteractive || lock.isKeyguardLocked) {
                top = ""
                cursor = now
                delay(1200)
                continue
            }
            // Replay a short overlap for delayed events. Always consider the last transition,
            // even if the new app isn't on any block list.
            if (now < cursor || now - cursor > 8000) {
                cursor = now - 3000
                top = ""
            }
            val events = try { usage.queryEvents(cursor, now) } catch (_: SecurityException) { return }
            cursor = now - 1500
            if (events == null) top = ""
            while (events != null && events.hasNextEvent()) {
                events.getNextEvent(event)
                @Suppress("DEPRECATION")
                when (event.eventType) {
                    UsageEvents.Event.MOVE_TO_FOREGROUND -> top = event.packageName.orEmpty()
                    UsageEvents.Event.MOVE_TO_BACKGROUND -> if (event.packageName == top) top = ""
                }
            }
            val decision = rule(this, top)
            if (decision.blocked && tick - lastLaunch > 1800 && AppBlocker.ready(this)) {
                lastLaunch = tick
                showBlock(top, decision)
            }
            delay(if (decision.mode == "free") 1150 else 550)
        }
    }

    private fun showBlock(pkg: String, decision: BlockerDecision) {
        val label = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
        val screen = Intent(this, BlockOverlayActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(BlockOverlayActivity.EXTRA_APP_LABEL, label)
            putExtra(BlockOverlayActivity.EXTRA_MODE, decision.mode)
            putExtra(BlockOverlayActivity.EXTRA_TITLE, decision.title)
            putExtra(BlockOverlayActivity.EXTRA_UNTIL, decision.until)
        }
        try { startActivity(screen) } catch (_: SecurityException) { stopSelf() }
    }

    override fun onDestroy() {
        AppBlocker.running.value = false
        scope.cancel()
        super.onDestroy()
    }
}
