package com.calt.focus.capture

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class CaltNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val body = if (bigText.length > text.length) bigText else text

        val isMessage = pkg in MessageReminders.allowedPackages
        val isSpend = pkg in EventCaptureParser.allowedPackages
        if (!isMessage && !isSpend) return

        var reminder: MessageReminderSuggestion? = null
        if (isMessage) {
            reminder = MessageReminders.inspectNotification(applicationContext, pkg, title, body, sbn.postTime)
            // Rules found no reminder here: queue it for the on-device brain (checked only when the user asks).
            val label = MessageReminders.allowedPackages[pkg].orEmpty()
            if (MessageReminders.parse(title, body, label, sbn.postTime) == null) {
                BrainInbox.enqueue(applicationContext, label, title, body, sbn.postTime)
            }
        }

        // Spend/order allowlist only for timeline events.
        var spendRule: String? = null
        if (isSpend) {
            val event = EventCaptureParser.parseNotification(
                packageName = pkg,
                title = title,
                text = body,
                postedAtMillis = sbn.postTime,
            )
            if (event == null) {
                UnmatchedNotices.add(applicationContext, pkg, title, body)
                BrainInbox.enqueue(applicationContext, "Spend app", title, body, sbn.postTime)
            } else {
                TimelineEventStore.record(applicationContext, event)
                val source = event.metadata["brand"]?.takeIf { it.isNotBlank() } ?: "Notification"
                ReviewFeed.fromEvent(applicationContext, event, source)
                spendRule = "Payment or order notification rule"
            }
        }

        val kinds = buildList {
            if (spendRule != null) add("SPEND")
            if (reminder != null) add(MessageReminders.kindOf(reminder))
        }
        InputLog.record(
            ctx = applicationContext,
            channel = "Notification · " + (MessageReminders.allowedPackages[pkg] ?: pkg.substringAfterLast('.')),
            sender = title.ifBlank { pkg },
            text = body,
            atMillis = sbn.postTime,
            kinds = kinds,
            reason = InputLog.reasonFor(spend = spendRule, reminder = if (reminder != null) "Reminder rule" else null),
        )
    }
}
