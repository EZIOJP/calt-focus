package com.calt.focus.capture

import android.content.Context
import com.calt.focus.brain.CaltBrain
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

/** Something the on-device brain decided is worth adding: a logged spend or a timed reminder. */
data class BrainFinding(
    val id: String,
    val kind: String,            // "SPEND" or "REMINDER"
    val title: String,
    val amountInr: Double?,
    val remindAtMillis: Long,
    val source: String,
    val createdAtMillis: Long,
    val detail: String = "",
)

private data class InboxItem(
    val id: String,
    val source: String,
    val text: String,
    val postedAtMillis: Long,
)

/**
 * Incoming notifications the rules could not read go into a small local queue. The on-device brain
 * checks a few at a time when the user taps "Check with brain". Nothing is added without a tap.
 * Everything stays on the phone.
 */
object BrainInbox {
    private const val PREF = "calt_brain_inbox"
    private const val KEY_QUEUE = "queue_json"
    private const val KEY_FINDINGS = "findings_json"
    private const val MAX_QUEUE = 15
    private const val MAX_FINDINGS = 20

    private val moneyOrTime = Regex(
        """(?i)(₹|\brs\.?\s?\d|\binr\b|\bpaid\b|\bcharged\b|\bdebited\b|\bpayment\b|\border(?:ed)?\b|""" +
            """\bdue\b|\bbill\b|\bmeeting\b|\bdeadline\b|\bsubmit\b|\bexam\b|\binterview\b|\bappointment\b|""" +
            """\btomorrow\b|\btoday\b|\btonight\b|\bat\s+\d{1,2}(?::\d{2})?\s*(?:am|pm)?\b)""",
    )
    private val skipNoise = Regex("""(?i)(\botp\b|one time password|verification code|login code|promo|cashback|unsubscribe)""")
    private val clockRegex = Regex("""(\d{1,2}):(\d{2})""")

    /** Only messages that look like money or a time commitment are worth a brain check. */
    fun worthChecking(text: String): Boolean {
        val clean = text.replace(Regex("""\s+"""), " ").trim()
        return clean.length in 15..400 && moneyOrTime.containsMatchIn(clean) && !skipNoise.containsMatchIn(clean)
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    @Synchronized
    fun enqueue(ctx: Context, source: String, title: String, body: String, postedAtMillis: Long) {
        if (!com.calt.focus.brain.AiSwitch.ON_DEVICE_AI) return
        val text = listOf(title, body).filter { it.isNotBlank() }.joinToString(" — ")
            .replace(Regex("""\s+"""), " ").trim()
        if (!worthChecking(text)) return
        val id = "bi_" + (source + "|" + text).hashCode()
        val cur = loadQueue(ctx)
        if (cur.any { it.id == id }) return
        saveQueue(ctx, (listOf(InboxItem(id, source, text.take(300), postedAtMillis)) + cur).take(MAX_QUEUE))
    }

    fun queueSize(ctx: Context): Int = loadQueue(ctx).size

    fun findings(ctx: Context): List<BrainFinding> = loadFindings(ctx).sortedByDescending { it.createdAtMillis }

    /** Checks up to [max] queued items with the brain. Returns how many findings were added. */
    suspend fun processNext(ctx: Context, max: Int = 4): Int {
        if (!CaltBrain.modelReady(ctx)) return 0
        val batch = synchronized(this) { loadQueue(ctx).take(max) }
        var added = 0
        for (item in batch) {
            val reply = try {
                CaltBrain.classify(ctx, buildPrompt(item))
            } catch (e: Exception) {
                break // model problem: keep the queue and stop this batch
            }
            val finding = parseReply(reply, item)
            synchronized(this) {
                saveQueue(ctx, loadQueue(ctx).filterNot { it.id == item.id })
                if (finding != null) {
                    saveFindings(ctx, (listOf(finding) + loadFindings(ctx)).distinctBy { it.id }.take(MAX_FINDINGS))
                    ReviewFeed.fromBrain(ctx, finding)
                    added++
                }
            }
        }
        return added
    }

    @Synchronized
    fun take(ctx: Context, id: String): BrainFinding? {
        val list = loadFindings(ctx)
        val found = list.firstOrNull { it.id == id } ?: return null
        saveFindings(ctx, list.filterNot { it.id == id })
        return found
    }

    @Synchronized
    fun dismiss(ctx: Context, id: String) {
        saveFindings(ctx, loadFindings(ctx).filterNot { it.id == id })
    }

    private fun buildPrompt(item: InboxItem): String = promptFor(item.source, item.text)

    /** The exact prompt the inbox sends. Shared with [com.calt.focus.brain.BrainBench] so tests match real use. */
    fun promptFor(source: String, text: String): String =
        "Phone notification from $source:\n\"$text\"\n\n" +
            "Reply with exactly one line, in one of these forms:\n" +
            "SPEND|<amount in rupees, number only>|<merchant or item>|<item names, or none>\n" +
            "REMINDER|<short task, 6 words max>|<time as HH:mm 24-hour, or none>\n" +
            "CLASS|<class or lecture name, 6 words max>|<time as HH:mm 24-hour, or none>\n" +
            "IGNORE\n" +
            "Use SPEND only if money was actually paid or charged to the user. " +
            "Money received, OTPs, promotions, balance info, requests, and future auto-debits are IGNORE. " +
            "Use REMINDER only if the user must do something at a specific time (meeting, bill due date, deadline, appointment, travel). " +
            "Use CLASS for a lecture, lab, or class the user should attend. " +
            "Otherwise use IGNORE."

    /** What the model said, before any filtering. [kind] is SPEND, REMINDER, IGNORE, or INVALID. */
    data class Verdict(val kind: String, val amountInr: Double?, val title: String, val extra: String)

    fun verdictOf(raw: String): Verdict {
        val clean = raw.replace(Regex("""(?s)<think>.*?</think>"""), "")
        val line = Regex("""(?m)^\W*(SPEND|REMINDER|CLASS|IGNORE)\b(.*)$""").find(clean)
            ?: return Verdict("INVALID", null, "", "")
        val parts = line.groupValues[2].trimStart().removePrefix("|").split("|")
            .map { it.trim().trim('*', '`', '"', ' ') }
        return when (line.groupValues[1]) {
            "SPEND" -> Verdict(
                "SPEND",
                parts.getOrNull(0)?.replace(Regex("""[^0-9.]"""), "")?.toDoubleOrNull(),
                parts.getOrElse(1) { "" },
                parts.getOrElse(2) { "" },
            )
            "CLASS" -> Verdict("CLASS", null, parts.getOrElse(0) { "" }, parts.getOrElse(1) { "" })
            "REMINDER" -> Verdict("REMINDER", null, parts.getOrElse(0) { "" }, parts.getOrElse(1) { "" })
            else -> Verdict("IGNORE", null, "", "")
        }
    }

    private fun parseReply(raw: String, item: InboxItem): BrainFinding? {
        val v = verdictOf(raw)
        val now = System.currentTimeMillis()
        return when (v.kind) {
            "SPEND" -> {
                val amount = v.amountInr
                if (amount == null || amount <= 0.0) return null
                val items = v.extra.take(80).takeUnless { it.equals("none", true) }.orEmpty()
                val cat = SpendCategorizer.classify(v.title.ifBlank { item.text }).label
                BrainFinding(
                    id = "f_${item.id}",
                    kind = "SPEND",
                    title = v.title.take(60).ifBlank { item.source },
                    amountInr = amount,
                    remindAtMillis = 0L,
                    source = item.source,
                    createdAtMillis = item.postedAtMillis.takeIf { it > 0 } ?: now,
                    detail = listOf(cat, items).filter { it.isNotBlank() }.joinToString(" · "),
                )
            }
            "REMINDER", "CLASS" -> {
                val task = v.title.take(70)
                if (task.isBlank()) return null
                BrainFinding(
                    id = "f_${item.id}",
                    kind = v.kind,
                    title = task.replaceFirstChar { it.uppercase(Locale.US) },
                    amountInr = null,
                    remindAtMillis = clockMillis(v.extra, now),
                    source = item.source,
                    createdAtMillis = item.postedAtMillis.takeIf { it > 0 } ?: now,
                    detail = if (v.kind == "CLASS") "Class" else "",
                )
            }
            else -> null
        }
    }

    /** HH:mm -> next occurrence. If no usable time is given, default to 09:00 (today or tomorrow). */
    private fun clockMillis(raw: String, nowMillis: Long): Long {
        val zone = ZoneId.systemDefault()
        val now = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(nowMillis), zone)
        val m = clockRegex.find(raw)
        val hr = m?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 0..23 } ?: 9
        val mn = m?.groupValues?.get(2)?.toIntOrNull()?.takeIf { it in 0..59 } ?: 0
        var target = now.toLocalDate().atTime(hr, mn)
        if (!target.isAfter(now)) target = target.plusDays(1)
        return target.atZone(zone).toInstant().toEpochMilli()
    }

    private fun loadQueue(ctx: Context): List<InboxItem> {
        val raw = prefs(ctx).getString(KEY_QUEUE, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                InboxItem(o.getString("id"), o.getString("source"), o.getString("text"), o.optLong("postedAt"))
            }
        }.getOrDefault(emptyList())
    }

    private fun saveQueue(ctx: Context, list: List<InboxItem>) {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("source", s.source)
                    .put("text", s.text)
                    .put("postedAt", s.postedAtMillis),
            )
        }
        prefs(ctx).edit().putString(KEY_QUEUE, arr.toString()).apply()
    }

    private fun loadFindings(ctx: Context): List<BrainFinding> {
        val raw = prefs(ctx).getString(KEY_FINDINGS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                BrainFinding(
                    id = o.getString("id"),
                    kind = o.getString("kind"),
                    title = o.getString("title"),
                    amountInr = if (o.isNull("amount")) null else o.getDouble("amount"),
                    remindAtMillis = o.optLong("remindAt"),
                    source = o.optString("source"),
                    createdAtMillis = o.optLong("createdAt"),
                    detail = o.optString("detail"),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun saveFindings(ctx: Context, list: List<BrainFinding>) {
        val arr = JSONArray()
        list.forEach { f ->
            arr.put(
                JSONObject()
                    .put("id", f.id)
                    .put("kind", f.kind)
                    .put("title", f.title)
                    .put("amount", f.amountInr ?: JSONObject.NULL)
                    .put("remindAt", f.remindAtMillis)
                    .put("source", f.source)
                    .put("createdAt", f.createdAtMillis)
                    .put("detail", f.detail),
            )
        }
        prefs(ctx).edit().putString(KEY_FINDINGS, arr.toString()).apply()
    }
}
