package com.calt.focus.system

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import com.calt.focus.ui.BlockOverlayActivity

/**
 * Opt-in AccessibilityService that inspects ONLY the foreground package name
 * on TYPE_WINDOW_STATE_CHANGED events (canRetrieveWindowContent=false: never
 * reads screen text, notifications, or passwords).
 */
class CaltBlockerService : AccessibilityService() {
    private var lastPkg: String = ""
    private var lastTriggerMs: Long = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString()?.trim().orEmpty()
        if (pkg.isBlank() || pkg == packageName) return

        val now = System.currentTimeMillis()
        if (pkg == lastPkg && now - lastTriggerMs < 1200L) return

        val decision = AppBlocker.evaluate(this, pkg)
        if (!decision.blocked) return

        lastPkg = pkg
        lastTriggerMs = now

        val label = runCatching {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        }.getOrDefault(pkg)

        val intent = Intent(this, BlockOverlayActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(BlockOverlayActivity.EXTRA_APP_LABEL, label)
            putExtra(BlockOverlayActivity.EXTRA_MODE, decision.mode)
            putExtra(BlockOverlayActivity.EXTRA_TITLE, decision.title)
            putExtra(BlockOverlayActivity.EXTRA_UNTIL, decision.until)
        }
        startActivity(intent)
    }

    override fun onInterrupt() {
        // No-op
    }
}
