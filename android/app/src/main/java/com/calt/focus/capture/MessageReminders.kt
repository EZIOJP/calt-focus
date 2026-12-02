package com.calt.focus.capture

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

data class MessageReminderSuggestion(
    val id: String,
    val title: String,
    val sender: String,
    val source: String,
    val remindAtMillis: Long,
    val snippet: String,
    val receivedAtMillis: Long,
)

/**
 * On-device message reader that extracts actionable reminders (meetings, deadlines,
 * bills due, appointments, flights/trains, "remind me...") from SMS and messaging
 * notifications. Skips OTPs and promos. Nothing ever leaves the phone.
 */
object MessageReminders {
    private const val PREF = "calt_msg_reminders"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_LIST = "suggestions_json"
    private const val KEY_DISMISSED = "dismissed_ids"

    val allowedPackages = mapOf(
        "com.whatsapp" to "WhatsApp",
        "com.whatsapp.w4b" to "WhatsApp",
        "com.google.android.apps.messaging" to "Messages",
        "com.android.mms" to "Messages",
        "org.telegram.messenger" to "Telegram",
        "com.google.android.gm" to "Gmail",
        "com.microsoft.office.outlook" to "Outlook",
        "com.Slack" to "Slack",
        "com.discord" to "Discord",
    )

    private val skipNoise = Regex(
        """(?i)(\botp\b|one time password|verification code|login code|use code|promo|cashback|win up to|""" +
            """offer expires|unsubscribe|flat \d+% off|pre-?approved|loan offer|click here to claim|congratulations)""",
    )
    private val actionCue = Regex(
        """(?i)\b(remind(?:er)?|meeting|meet\b|call\b|appointment|interview|exam|viva|submit|submission|""" +
            """deadline|due\s+(?:on|by|date)|bill\s+due|pay\s+by|last\s+date|class|lecture|lab|tutorial|flight|train|boarding|check-?in|""" +
            """tomorrow\s+at|tonight\s+at|today\s+at|don'?t\s+forget)\b""",
    )
    private val inDurationRegex = Regex("""(?i)\bin\s+(\d{1,3})\s*(min(?:ute)?s?|hrs?|hours?)\b""")
    private val timeRegex = Regex("""(?i)\b(?:at|by|around|@)?\s*(\d{1,2})(?::(\d{2}))?\s*(am|pm)\b""")
    private val time24Regex = Regex("""(?i)\b(?:at|by|@)\s*([01]?\d|2[0-3]):([0-5]\d)\b""")

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun isEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ENABLED, true)

    fun setEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    /** Returns the parsed suggestion (or null when no reminder rule matched). */
    fun inspectNotification(
        ctx: Context,
        pkg: String,
        title: String,
        body: String,
        postTime: Long,
    ): MessageReminderSuggestion? {
        if (!isEnabled(ctx)) return null
        val source = allowedPackages[pkg] ?: return null
        val s = parse(sender = title, text = body, source = source, receivedAtMillis = postTime) ?: return null
        add(ctx, s)
        return s
    }

    /** Returns the parsed suggestion (or null when no reminder rule matched). */
    fun inspectSms(ctx: Context, sender: String, body: String, receivedAtMillis: Long): MessageReminderSuggestion? {
        if (!isEnabled(ctx)) return null
        val s = parse(sender = sender, text = body, source = "SMS", receivedAtMillis = receivedAtMillis) ?: return null
        add(ctx, s)
        return s
    }

    /** CLASS when the text names a class, lecture, lab or tutorial. Otherwise REMINDER. */
    fun kindOf(item: MessageReminderSuggestion): String {
        val blob = item.title + " " + item.snippet
        return if (Regex("""(?i)\b(class|lecture|lab|tutorial)\b""").containsMatchIn(blob)) "CLASS" else "REMINDER"
    }

    fun scanRecentSms(ctx: Context, days: Int = 7): Int {
        val hasPerm = ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED
        if (!hasPerm) return 0
        val since = System.currentTimeMillis() - days.toLong() * 24 * 3600 * 1000L
        var added = 0
        val logged = mutableListOf<InputEntry>()
        runCatching {
            ctx.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
                "${Telephony.Sms.DATE} >= ?",
                arrayOf(since.toString()),
                "${Telephony.Sms.DATE} DESC",
            )?.use { cursor ->
                var count = 0
                while (cursor.moveToNext() && count < 120) {
                    count++
                    val sender = cursor.getString(0).orEmpty()
                    val body = cursor.getString(1).orEmpty()
                    val date = cursor.getLong(2)
                    val suggestion = parse(sender, body, "SMS", date)
                    if (suggestion == null) {
                        logged += InputLog.entry("SMS", sender, body, date, emptyList(), "No reminder rule matched")
                        continue
                    }
                    if (add(ctx, suggestion)) added++
                    logged += InputLog.entry(
                        "SMS", sender, body, date, listOf(kindOf(suggestion)), "Reminder rule",
                    )
                }
            }
        }
        InputLog.recordAll(ctx, logged)
        return added
    }

    fun parse(sender: String, text: String, source: String, receivedAtMillis: Long): MessageReminderSuggestion? {
        val clean = text.replace(Regex("""\s+"""), " ").trim()
        if (clean.length < 10 || clean.length > 600) return null
        if (skipNoise.containsMatchIn(clean)) return null
        if (!actionCue.containsMatchIn(clean)) return null

        val zone = ZoneId.systemDefault()
        val now = LocalDateTime.now(zone)
        val low = clean.lowercase(Locale.US)

        var target = now.plusHours(1)
        val inMatch = inDurationRegex.find(clean)
        if (inMatch != null) {
            val n = inMatch.groupValues[1].toLongOrNull() ?: 30L
            val unit = inMatch.groupValues[2].lowercase(Locale.US)
            target = if (unit.startsWith("h")) now.plusHours(n) else now.plusMinutes(n)
        } else {
            var baseDate = LocalDate.now(zone)
            if ("tomorrow" in low) baseDate = baseDate.plusDays(1)
            val m12 = timeRegex.find(clean)
            val m24 = time24Regex.find(clean)
            when {
                m12 != null -> {
                    var hr = (m12.groupValues[1].toIntOrNull() ?: 9).coerceIn(1, 12)
                    val min = (m12.groupValues[2].toIntOrNull() ?: 0).coerceIn(0, 59)
                    val ampm = m12.groupValues[3].lowercase(Locale.US)
                    if (ampm == "pm" && hr < 12) hr += 12
                    if (ampm == "am" && hr == 12) hr = 0
                    target = baseDate.atTime(hr, min)
                    if (target.isBefore(now)) target = target.plusDays(1)
                }
                m24 != null -> {
                    val hr = (m24.groupValues[1].toIntOrNull() ?: 9).coerceIn(0, 23)
                    val min = (m24.groupValues[2].toIntOrNull() ?: 0).coerceIn(0, 59)
                    target = baseDate.atTime(hr, min)
                    if (target.isBefore(now)) target = target.plusDays(1)
                }
                "tonight" in low -> target = baseDate.atTime(21, 0).let { if (it.isBefore(now)) it.plusDays(1) else it }
                "tomorrow" in low -> target = baseDate.atTime(9, 0)
                else -> target = now.plusHours(1)
            }
        }

        val remindAt = target.atZone(zone).toInstant().toEpochMilli()
        val title = buildTitle(sender, clean)
        val id = "mr_" + (sender.lowercase(Locale.US) + "|" + clean.take(48).lowercase(Locale.US)).hashCode()
        return MessageReminderSuggestion(
            id = id,
            title = title,
            sender = sender.ifBlank { source },
            source = source,
            remindAtMillis = remindAt,
            snippet = clean.take(120),
            receivedAtMillis = receivedAtMillis,
        )
    }

    private fun buildTitle(sender: String, clean: String): String {
        val remindMe = Regex("""(?i)remind(?:er)?(?:\s+me)?\s+(?:to\s+)?([^.!?\n]{4,70})""").find(clean)
        if (remindMe != null) return remindMe.groupValues[1].trim().replaceFirstChar { it.uppercase() }
        val short = clean.split(Regex("""[.!?\n]""")).firstOrNull { it.trim().length >= 8 }?.trim() ?: clean
        val prefix = sender.trim().take(24)
        return if (prefix.isNotBlank() && !short.startsWith(prefix, ignoreCase = true)) {
            "$prefix: ${short.take(64)}"
        } else {
            short.take(72)
        }
    }

    @Synchronized
    fun load(ctx: Context): List<MessageReminderSuggestion> {
        val raw = prefs(ctx).getString(KEY_LIST, null) ?: return emptyList()
        val dismissed = prefs(ctx).getStringSet(KEY_DISMISSED, emptySet()).orEmpty()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id")
                if (id.isBlank() || id in dismissed) return@mapNotNull null
                MessageReminderSuggestion(
                    id = id,
                    title = o.optString("title"),
                    sender = o.optString("sender"),
                    source = o.optString("source"),
                    remindAtMillis = o.optLong("remindAtMillis"),
                    snippet = o.optString("snippet"),
                    receivedAtMillis = o.optLong("receivedAtMillis"),
                )
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun add(ctx: Context, item: MessageReminderSuggestion): Boolean {
        val dismissed = prefs(ctx).getStringSet(KEY_DISMISSED, emptySet()).orEmpty()
        if (item.id in dismissed) return false
        val cur = load(ctx)
        if (cur.any { it.id == item.id }) return false
        val next = (listOf(item) + cur).take(25)
        save(ctx, next)
        ReviewFeed.fromMessage(ctx, item)
        return true
    }

    @Synchronized
    fun dismiss(ctx: Context, id: String): List<MessageReminderSuggestion> {
        val dismissed = prefs(ctx).getStringSet(KEY_DISMISSED, emptySet()).orEmpty().toMutableSet()
        dismissed.add(id)
        prefs(ctx).edit().putStringSet(KEY_DISMISSED, dismissed.toList().takeLast(200).toSet()).apply()
        val kept = load(ctx).filterNot { it.id == id }
        save(ctx, kept)
        return kept
    }

    private fun save(ctx: Context, list: List<MessageReminderSuggestion>) {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("title", s.title)
                    .put("sender", s.sender)
                    .put("source", s.source)
                    .put("remindAtMillis", s.remindAtMillis)
                    .put("snippet", s.snippet)
                    .put("receivedAtMillis", s.receivedAtMillis),
            )
        }
        prefs(ctx).edit().putString(KEY_LIST, arr.toString()).apply()
    }
}
