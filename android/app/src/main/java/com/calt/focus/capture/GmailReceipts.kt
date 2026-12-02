package com.calt.focus.capture

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Base64
import com.calt.focus.system.AssistantReminders
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * Reads order receipts from Gmail (read-only) for four senders and turns them into
 * spend events with item names. Only order, delivery and invoice mail from these
 * domains is read; promos and everything else are skipped. Nothing leaves the phone.
 */
object GmailReceipts {
    const val SCOPE = "https://www.googleapis.com/auth/gmail.readonly"
    private const val PREF = "calt_gmail"
    private const val KEY_CONNECTED = "connected"
    private const val KEY_LAST_SYNC = "last_sync_ms"
    private const val KEY_EMAIL = "verified_email"
    private const val KEY_MSGS_TOTAL = "messages_total"
    private const val KEY_VERIFIED_MS = "verified_ms"
    private const val KEY_LAST_ERROR = "last_error"
    private const val KEY_AUTO = "auto"
    private const val KEY_LANE = "lane"
    private const val KEY_QUEUE = "queue"
    private const val KEY_PAGE = "page"
    private const val KEY_LIST_DONE = "list_done"
    private const val KEY_SINCE = "since_sec"
    private const val KEY_NEXT = "next_ms"
    private const val KEY_SEEN = "seen_ids"
    private const val KEY_JOBS = "jobs_json"
    private const val API = "https://gmail.googleapis.com/gmail/v1/users/me/messages"
    private const val PROFILE_API = "https://gmail.googleapis.com/gmail/v1/users/me/profile"
    private const val LANE_JOBS = "jobs"
    private const val LANE_ORDERS = "orders"
    private const val LANE_IDLE = "idle"
    private const val BATCH = 5
    private const val GAP_MS = 400L
    private const val TICK_BACKLOG_MS = 3 * 60 * 1000L
    private const val TICK_IDLE_MS = 6 * 60 * 60 * 1000L
    private const val TICK_QUOTA_MS = 3 * 60 * 1000L

    private class Sender(val brand: String, val domains: List<String>, val category: EventCategory)

    private val senders = listOf(
        Sender("Swiggy", listOf("swiggy.in", "swiggy.com"), EventCategory.FOOD_ORDER),
        Sender("Zomato", listOf("zomato.com"), EventCategory.FOOD_ORDER),
        Sender("Amazon", listOf("amazon.in", "amazon.com"), EventCategory.SHOPPING),
        Sender("Flipkart", listOf("flipkart.com"), EventCategory.SHOPPING),
    )

    private val orderSubject = Regex("""(?i)\b(order|ordered|delivered|delivery|shipped|invoice|receipt|placed|confirmed|cancel+ed|payment|paid|ticket|booking|purchase|bill)\b""")
    private val promoSubject = Regex(
        """(?i)(\b(offer|sale|deal|deals|discount|cashback|coupon|recommend\w*|wishlist|pre-?order now|% off|""" +
            """free\s+\d+\s+(?:days?|months?)|enjoy\s+\d+\s+(?:days?|months?)|unlimited\s+music|prime\s+music|""" +
            """audible|kindle\s+unlimited|free\s+trial|claim\s+now|limited\s+time|upgrade\s+now|subscribe\s+now|""" +
            """exclusive|mega\s+sale|don'?t\s+miss|top\s+picks|new\s+arrivals|rate\s+your|review\s+your|how\s+was\s+your)\b)""",
    )
    private val orderIdPatterns = listOf(
        Regex("""\b(\d{3}-\d{7}-\d{7})\b"""),
        Regex("""\b(OD\d{15,})\b"""),
        Regex("""(?i)order\s*(?:id|no\.?|number)?\s*[:#]?\s*#?\s*(\d{8,})"""),
    )
    private val totalRegex = Regex(
        """(?i)(?:grand\s+total|order\s+total|bill\s+total|total\s+bill|total\s+amount|total\s+paid|amount\s+paid|you\s+paid|net\s+payable|paid|total)\s*[:=-]?\s*(?:₹|rs\.?|inr)\s*([\d,]+(?:\.\d{1,2})?)""",
    )
    private val subtotalRegex = Regex(
        """(?i)(?:item total|sub\s*-?\s*total|items? subtotal)\s*:?\s*(?:₹|rs\.?|inr)\s*([\d,]+(?:\.\d{1,2})?)""",
    )
    private val deliveryRegex = Regex(
        """(?i)(?:delivery\s*(?:fee|charges?|partner fee)?|shipping\s*(?:& handling|fee)?|handling\s*fee|platform\s*fee)\s*:?\s*(?:₹|rs\.?|inr)\s*([\d,]+(?:\.\d{1,2})?)""",
    )
    private val taxRegex = Regex(
        """(?i)(?:taxes?(?:\s*(?:&|and)\s*charges?)?|gst|restaurant\s*charges?)\s*:?\s*(?:₹|rs\.?|inr)\s*([\d,]+(?:\.\d{1,2})?)""",
    )
    private val discountRegex = Regex(
        """(?i)(?:discount|coupon|savings?|promo(?:tion)?\s*applied)\s*:?\s*-?\s*(?:₹|rs\.?|inr)\s*([\d,]+(?:\.\d{1,2})?)""",
    )
    private val fromPlaceRegex = Regex(
        """(?i)(?:order(?:ed)?\s+from|delivered\s+from|restaurant\s*:|sold\s+by\s*:?)\s+([A-Za-z0-9&'.,() -]{3,48}?)(?=\s+(?:is|has|was|on|order|#|via|for)\b|[|\n]|$)""",
    )
    private val itemQtyFirst = Regex("""^(\d{1,2})\s*[xX×]\s*(.{3,70}?)(?:\s+(?:₹|rs\.?|inr)\s*([\d,]+(?:\.\d{1,2})?))?$""")
    private val itemNameFirst = Regex("""^(.{3,70}?)\s*[xX×]\s*(\d{1,2})\b(?:\s+(?:₹|rs\.?|inr)\s*([\d,]+(?:\.\d{1,2})?))?$""")
    private val notItem = Regex("""(?i)\b(total|subtotal|delivery|fee|gst|tax|discount|packing|platform|tip|convenience|surge|cgst|sgst|savings|payment|paid|address|order)\b""")
    private val quotedTitle = Regex("""["“]([^"”]{4,80})["”]""")

    data class GmailStatus(
        val connected: Boolean,
        val email: String,
        val messagesTotal: Int,
        val verifiedAtMs: Long,
        val lastSyncMs: Long,
        val lastError: String,
        val auto: Boolean = false,
        val lane: String = "Caught up",
        val queued: Int = 0,
        val nextSyncMs: Long = 0L,
    )

    fun status(ctx: Context): GmailStatus {
        val p = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        return GmailStatus(
            connected = p.getBoolean(KEY_CONNECTED, false),
            email = p.getString(KEY_EMAIL, "").orEmpty(),
            messagesTotal = p.getInt(KEY_MSGS_TOTAL, 0),
            verifiedAtMs = p.getLong(KEY_VERIFIED_MS, 0L),
            lastSyncMs = p.getLong(KEY_LAST_SYNC, 0L),
            lastError = p.getString(KEY_LAST_ERROR, "").orEmpty(),
            auto = p.getBoolean(KEY_AUTO, false),
            lane = laneLabel(p.getString(KEY_LANE, LANE_IDLE).orEmpty()),
            queued = p.getString(KEY_QUEUE, "").orEmpty().lineSequence().count { it.isNotBlank() },
            nextSyncMs = p.getLong(KEY_NEXT, 0L),
        )
    }

    fun disconnect(ctx: Context) {
        cancel(ctx)
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().clear().apply()
    }

    fun autoEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_AUTO, false)

    data class MailJob(val id: String, val title: String, val atMillis: Long)

    /** Job reminders found by auto-sync, waiting for the app to add them to the to-do list. */
    fun pendingJobs(ctx: Context): List<MailJob> {
        val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_JOBS, "[]").orEmpty()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val title = o.optString("title").trim()
            if (title.isEmpty()) return@mapNotNull null
            MailJob(o.optString("id"), title, o.optLong("at"))
        }
    }

    fun ackJobs(ctx: Context, ids: Collection<String>) {
        if (ids.isEmpty()) return
        val prefs = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val arr = runCatching { JSONArray(prefs.getString(KEY_JOBS, "[]")) }.getOrNull() ?: JSONArray()
        val keep = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("id") !in ids) keep.put(o)
        }
        prefs.edit().putString(KEY_JOBS, keep.toString()).apply()
    }

    /** Verifies the OAuth token against Gmail's /users/me/profile endpoint and stores the verified account. */
    fun verifyProfile(ctx: Context, token: String): Pair<GmailStatus, String?> {
        val prefs = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val (code, body) = getJsonWithCode(PROFILE_API, token)
        if (code in 200..299 && body != null) {
            val email = body.optString("emailAddress", "")
            val total = body.optInt("messagesTotal", 0)
            prefs.edit()
                .putBoolean(KEY_CONNECTED, true)
                .putString(KEY_EMAIL, email)
                .putInt(KEY_MSGS_TOTAL, total)
                .putLong(KEY_VERIFIED_MS, System.currentTimeMillis())
                .putString(KEY_LAST_ERROR, "")
                .apply()
            return status(ctx) to null
        }
        val err = errorText(code, body).ifBlank { "Gmail verification failed (HTTP $code)." }
        prefs.edit().putString(KEY_LAST_ERROR, err).apply()
        return status(ctx) to err
    }

    /** Saves a sign-in failure so the Spend card can show why the account did not connect. */
    fun recordError(ctx: Context, message: String) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY_LAST_ERROR, message).apply()
    }

    fun isConnected(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_CONNECTED, false)

    fun markConnected(ctx: Context) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean(KEY_CONNECTED, true).apply()
    }

    fun lastSyncMillis(ctx: Context): Long =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getLong(KEY_LAST_SYNC, 0L)

    data class SyncResult(
        val added: Int,
        val error: String? = null,
        val email: String = "",
        val jobs: Int = 0,
        val lane: String = "",
        val queued: Int = 0,
    )

    /**
     * One small batch. Scaler job mail is listed and read before order receipts.
     * A full inbox is spread over later automatic ticks so the free per-minute cap is not hit.
     */
    fun sync(ctx: Context, token: String): SyncResult = tick(ctx, token, force = true)

    /** Called by the alarm. Silent sign-in, then one batch if a check is due. */
    fun autoTick(ctx: Context) {
        val prefs = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_CONNECTED, false) || !prefs.getBoolean(KEY_AUTO, false)) return
        val now = System.currentTimeMillis()
        val lane = prefs.getString(KEY_LANE, LANE_IDLE).orEmpty()
        val next = prefs.getLong(KEY_NEXT, 0L)
        if (lane == LANE_IDLE && now < next) {
            schedule(ctx, next - now)
            return
        }
        val token = freshToken(ctx)
        if (token.isNullOrBlank()) {
            prefs.edit().putString(KEY_LAST_ERROR, "Auto-sync needs you to tap Verify & Sync once.").apply()
            schedule(ctx, TICK_IDLE_MS)
            return
        }
        tick(ctx, token, force = false)
    }

    /** Keeps the alarm armed without pulling a finished inbox forward. */
    fun ensureScheduled(ctx: Context) {
        val prefs = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_AUTO, false) || !prefs.getBoolean(KEY_CONNECTED, false)) return
        val next = prefs.getLong(KEY_NEXT, 0L)
        val delay = if (next > System.currentTimeMillis()) next - System.currentTimeMillis() else 20_000L
        schedule(ctx, delay)
    }

    fun schedule(ctx: Context, delayMs: Long) {
        val at = System.currentTimeMillis() + delayMs.coerceAtLeast(15_000L)
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putLong(KEY_NEXT, at).apply()
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarmIntent(ctx))
    }

    private fun cancel(ctx: Context) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        am.cancel(alarmIntent(ctx))
    }

    private fun alarmIntent(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx,
        7402,
        Intent(ctx, GmailSyncReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun freshToken(ctx: Context): String? = runCatching {
        val request = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(SCOPE))).build()
        val result = Tasks.await(Identity.getAuthorizationClient(ctx).authorize(request), 20, TimeUnit.SECONDS)
        if (result.hasResolution()) null else result.accessToken?.takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun tick(ctx: Context, token: String, force: Boolean): SyncResult {
        val prefs = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        if (force) {
            val (st, verifyErr) = verifyProfile(ctx, token)
            if (verifyErr != null) {
                if (verifyErr.contains("per-minute", true)) schedule(ctx, TICK_QUOTA_MS)
                return SyncResult(0, verifyErr, st.email)
            }
        }
        prefs.edit().putBoolean(KEY_AUTO, true).putBoolean(KEY_CONNECTED, true).apply()
        val now = System.currentTimeMillis()
        var lane = prefs.getString(KEY_LANE, LANE_IDLE).orEmpty().ifBlank { LANE_IDLE }
        if (lane == LANE_IDLE && (force || now >= prefs.getLong(KEY_NEXT, 0L))) {
            lane = LANE_JOBS
            prefs.edit()
                .putString(KEY_LANE, LANE_JOBS)
                .putString(KEY_QUEUE, "")
                .putString(KEY_PAGE, "")
                .putBoolean(KEY_LIST_DONE, false)
                .putLong(KEY_SINCE, sinceFor(LANE_JOBS, prefs))
                .apply()
        }
        if (lane == LANE_IDLE) {
            schedule(ctx, (prefs.getLong(KEY_NEXT, now + TICK_IDLE_MS) - now).coerceAtLeast(TICK_IDLE_MS))
            return SyncResult(0, null, status(ctx).email, lane = laneLabel(LANE_IDLE))
        }

        val listed = fillQueue(ctx, token)
        if (listed != null) {
            schedule(ctx, if (listed.contains("per-minute")) TICK_QUOTA_MS else TICK_IDLE_MS)
            return SyncResult(0, listed, status(ctx).email, lane = laneLabel(lane))
        }
        lane = prefs.getString(KEY_LANE, LANE_IDLE).orEmpty()
        if (lane == LANE_IDLE) {
            schedule(ctx, TICK_IDLE_MS)
            return SyncResult(0, null, status(ctx).email, lane = laneLabel(LANE_IDLE))
        }

        val queue = prefs.getString(KEY_QUEUE, "").orEmpty().lineSequence().filter { it.isNotBlank() }.toMutableList()
        val batch = queue.take(BATCH)
        val left = queue.drop(BATCH).toMutableList()
        var added = 0
        var jobs = 0
        var index = 0
        while (index < batch.size) {
            if (index > 0) Thread.sleep(GAP_MS)
            val id = batch[index]
            val format = if (lane == LANE_JOBS) "metadata" else "full"
            val headers = if (lane == LANE_JOBS) "&metadataHeaders=From&metadataHeaders=Subject" else ""
            val got = fetch("$API/$id?format=$format$headers", token)
            if (got.code == 0 || quotaHit(got.code, got.body)) {
                val remaining = batch.drop(index) + left
                saveQueue(prefs, remaining)
                val err = if (quotaHit(got.code, got.body)) {
                    errorText(got.code, got.body)
                } else {
                    "Gmail did not respond. Auto-sync will try again shortly."
                }
                prefs.edit().putString(KEY_LAST_ERROR, err).apply()
                schedule(ctx, if (quotaHit(got.code, got.body)) TICK_QUOTA_MS else TICK_BACKLOG_MS)
                return SyncResult(added, err, status(ctx).email, jobs, laneLabel(lane), remaining.size)
            }
            rememberSeen(prefs, id)
            if (got.code in 200..299 && got.body != null) {
                val msg = got.body
                val mailFrom = headerOf(msg, "From").substringBefore('<').trim().ifBlank { "Gmail" }
                val subject = headerOf(msg, "Subject")
                val mailedAt = msg.optString("internalDate").toLongOrNull() ?: System.currentTimeMillis()
                if (lane == LANE_JOBS) {
                    val job = parseJob(msg)
                    if (job != null && enqueueJob(ctx, job)) jobs += 1
                    InputLog.record(
                        ctx, "Gmail", mailFrom, subject, mailedAt,
                        kinds = if (job != null) listOf("JOB") else emptyList(),
                        reason = InputLog.reasonFor(spend = null, reminder = if (job != null) "Job mail rule" else null),
                    )
                } else {
                    val event = parseMessage(msg, token)
                    if (event != null) {
                        TimelineEventStore.recordAll(ctx, listOf(event))
                        ReviewFeed.fromEvent(ctx, event, "Gmail")
                        added += 1
                    }
                    InputLog.record(
                        ctx, "Gmail", mailFrom, subject, mailedAt,
                        kinds = if (event != null) listOf("SPEND") else emptyList(),
                        reason = InputLog.reasonFor(spend = if (event != null) "Order receipt rule" else null, reminder = null),
                    )
                }
            }
            index += 1
        }
        saveQueue(prefs, left)
        prefs.edit().putString(KEY_LAST_ERROR, "").apply()
        val more = left.isNotEmpty() || !prefs.getBoolean(KEY_LIST_DONE, false)
        if (!more) {
            lane = advance(prefs)
            if (lane != LANE_IDLE && !prefs.getBoolean(KEY_LIST_DONE, false)) {
                schedule(ctx, 90_000L)
            } else {
                schedule(ctx, TICK_IDLE_MS)
            }
        } else {
            schedule(ctx, TICK_BACKLOG_MS)
        }
        val queued = prefs.getString(KEY_QUEUE, "").orEmpty().lineSequence().count { it.isNotBlank() }
        return SyncResult(added, null, status(ctx).email, jobs, laneLabel(prefs.getString(KEY_LANE, lane).orEmpty()), queued)
    }

    /** Lists one page into the queue. Returns an error string, or null when the queue is ready. */
    private fun fillQueue(ctx: Context, token: String): String? {
        val prefs = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        var guard = 0
        while (guard < 3) {
            guard += 1
            val lane = prefs.getString(KEY_LANE, LANE_IDLE).orEmpty()
            if (lane == LANE_IDLE) return null
            val queued = prefs.getString(KEY_QUEUE, "").orEmpty().lineSequence().count { it.isNotBlank() }
            if (queued >= BATCH || prefs.getBoolean(KEY_LIST_DONE, false)) return null
            val since = prefs.getLong(KEY_SINCE, sinceFor(lane, prefs))
            val page = prefs.getString(KEY_PAGE, "").orEmpty().ifBlank { null }
            val q = URLEncoder.encode(queryFor(lane, since), "UTF-8")
            val url = "$API?q=$q&maxResults=20" + (page?.let { "&pageToken=${URLEncoder.encode(it, "UTF-8")}" } ?: "")
            val got = fetch(url, token)
            if (got.code !in 200..299 || got.body == null) return errorText(got.code, got.body)
            val seen = seenIds(prefs)
            val ids = mutableListOf<String>()
            got.body.optJSONArray("messages")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val id = arr.optJSONObject(i)?.optString("id").orEmpty()
                    if (id.isNotBlank() && id !in seen) ids += id
                }
            }
            val next = got.body.optString("nextPageToken").orEmpty()
            val existing = prefs.getString(KEY_QUEUE, "").orEmpty().lineSequence().filter { it.isNotBlank() }.toMutableList()
            existing += ids
            prefs.edit()
                .putString(KEY_QUEUE, existing.joinToString("\n"))
                .putString(KEY_PAGE, next)
                .putBoolean(KEY_LIST_DONE, next.isBlank())
                .apply()
            if (existing.isNotEmpty() || next.isBlank()) return null
        }
        return null
    }

    private fun advance(prefs: android.content.SharedPreferences): String {
        val lane = prefs.getString(KEY_LANE, LANE_IDLE).orEmpty()
        val next = if (lane == LANE_JOBS) LANE_ORDERS else LANE_IDLE
        val edit = prefs.edit()
            .putString(KEY_LANE, next)
            .putString(KEY_QUEUE, "")
            .putString(KEY_PAGE, "")
            .putBoolean(KEY_LIST_DONE, false)
        if (next == LANE_IDLE) {
            edit.putLong(KEY_LAST_SYNC, System.currentTimeMillis()).putString(KEY_LAST_ERROR, "")
        } else {
            edit.putLong(KEY_SINCE, sinceFor(next, prefs))
        }
        edit.apply()
        return next
    }

    private fun sinceFor(lane: String, prefs: android.content.SharedPreferences): Long {
        val now = System.currentTimeMillis()
        val last = prefs.getLong(KEY_LAST_SYNC, 0L)
        val days = if (last != 0L) 2L else if (lane == LANE_JOBS) 21L else 120L
        val base = if (last == 0L) now else last
        return (base - days * 24 * 3600 * 1000) / 1000
    }

    private fun queryFor(lane: String, sinceSec: Long): String = when (lane) {
        LANE_JOBS ->
            "(from:scaler.com OR from:interviewbit.com) (job OR jobs OR opportunity OR hiring OR interview OR opening OR recruiter OR apply) after:$sinceSec"
        else -> {
            val from = senders.joinToString(" OR ") { s -> "(" + s.domains.joinToString(" OR ") { "from:$it" } + ")" }
            "(($from) OR category:purchases OR (is:important (order OR invoice OR receipt OR payment OR paid OR ticket OR booking OR delivered OR shipped))) -category:promotions -category:social after:$sinceSec"
        }
    }

    private fun laneLabel(lane: String): String = when (lane) {
        LANE_JOBS -> "Scaler jobs"
        LANE_ORDERS -> "Order mail"
        else -> "Caught up"
    }

    private fun saveQueue(prefs: android.content.SharedPreferences, ids: List<String>) {
        prefs.edit().putString(KEY_QUEUE, ids.filter { it.isNotBlank() }.joinToString("\n")).apply()
    }

    private fun seenIds(prefs: android.content.SharedPreferences): Set<String> =
        prefs.getString(KEY_SEEN, "").orEmpty().lineSequence().filter { it.isNotBlank() }.toSet()

    private fun rememberSeen(prefs: android.content.SharedPreferences, id: String) {
        val all = prefs.getString(KEY_SEEN, "").orEmpty().lineSequence().filter { it.isNotBlank() }.toMutableList()
        all += id
        prefs.edit().putString(KEY_SEEN, all.takeLast(500).joinToString("\n")).apply()
    }

    private fun enqueueJob(ctx: Context, job: MailJob): Boolean {
        val prefs = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val arr = runCatching { JSONArray(prefs.getString(KEY_JOBS, "[]")) }.getOrNull() ?: JSONArray()
        if (arr.length() >= 12) return false
        for (i in 0 until arr.length()) {
            if (arr.optJSONObject(i)?.optString("id") == job.id) return false
        }
        arr.put(JSONObject().put("id", job.id).put("title", job.title).put("at", job.atMillis))
        prefs.edit().putString(KEY_JOBS, arr.toString()).apply()
        AssistantReminders.schedule(ctx, job.id, job.title, job.atMillis)
        ReviewFeed.note(
            ctx,
            ReviewCard(
                id = job.id,
                kind = "REMINDER",
                title = job.title,
                detail = "Scaler job",
                amountInr = null,
                remindAtMillis = job.atMillis,
                source = "Gmail",
                via = "rule",
                pending = false,
                action = "none",
                ref = "",
                atMillis = System.currentTimeMillis(),
            ),
        )
        return true
    }

    private fun parseJob(msg: JSONObject): MailJob? {
        val payload = msg.optJSONObject("payload") ?: return null
        val headers = payload.optJSONArray("headers") ?: return null
        var subject = ""
        var from = ""
        for (i in 0 until headers.length()) {
            val h = headers.optJSONObject(i) ?: continue
            when (h.optString("name").lowercase()) {
                "subject" -> subject = h.optString("value")
                "from" -> from = h.optString("value")
            }
        }
        if (subject.isBlank() || promoSubject.containsMatchIn(subject)) return null
        if (!Regex("""(?i)\b(job|jobs|opportunit\w*|hiring|interview|opening|recruiter|apply|role)\b""").containsMatchIn(subject)) {
            return null
        }
        val id = "gmail_" + msg.optString("id").ifBlank { subject.hashCode().toString() }
        val brand = if (from.contains("interviewbit", true)) "InterviewBit" else "Scaler"
        val title = "$brand job · " + subject.replace(Regex("\\s+"), " ").trim().take(80)
        val mailedAt = msg.optString("internalDate").toLongOrNull() ?: System.currentTimeMillis()
        val deadline = findDeadline(subject)
        val recent = mailedAt > System.currentTimeMillis() - 14L * 24 * 3600 * 1000
        if (!recent && deadline == null) return null
        val at = deadline ?: nextMorning(System.currentTimeMillis())
        return MailJob(id, title, at.coerceAtLeast(System.currentTimeMillis() + 60_000L))
    }

    private fun findDeadline(text: String): Long? {
        val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
        val hits = mutableListOf<Long>()
        val dayFirst = Regex("""(?i)\b(\d{1,2})(?:st|nd|rd|th)?\s+(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)""")
        val monthFirst = Regex("""(?i)\b(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\s+(\d{1,2})(?:st|nd|rd|th)?""")
        fun consider(day: Int, month: Int) {
            if (month !in 0..11 || day !in 1..31) return
            val cal = Calendar.getInstance()
            cal.set(Calendar.MONTH, month)
            cal.set(Calendar.DAY_OF_MONTH, day)
            cal.set(Calendar.HOUR_OF_DAY, 9)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            if (cal.timeInMillis < System.currentTimeMillis() - 86400000L) cal.add(Calendar.YEAR, 1)
            val delta = cal.timeInMillis - System.currentTimeMillis()
            if (delta in -86400000L..(60L * 86400000)) hits += cal.timeInMillis
        }
        dayFirst.findAll(text).forEach { m ->
            consider(m.groupValues[1].toInt(), months.indexOf(m.groupValues[2].take(3).lowercase()))
        }
        monthFirst.findAll(text).forEach { m ->
            consider(m.groupValues[2].toInt(), months.indexOf(m.groupValues[1].take(3).lowercase()))
        }
        return hits.filter { it > System.currentTimeMillis() }.minOrNull()
    }

    private fun nextMorning(from: Long): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = from
        cal.set(Calendar.HOUR_OF_DAY, 9)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        if (cal.timeInMillis <= System.currentTimeMillis()) cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }

    private fun quotaHit(code: Int, body: JSONObject?): Boolean {
        if (code != 403 && code != 429) return false
        val msg = body?.optJSONObject("error")?.optString("message").orEmpty()
        return code == 429 || msg.contains("quota", true) || msg.contains("rate limit", true)
    }

    private fun errorText(code: Int, body: JSONObject?): String {
        val api = body?.optJSONObject("error")?.optString("message").orEmpty()
        return when {
            quotaHit(code, body) ->
                "Gmail's free per-minute limit was reached. Auto-sync continues shortly: Scaler jobs first, then order mail. This does not cost anything."
            code == 401 -> "Gmail token expired. Tap Verify & Sync once."
            code == 403 -> "Gmail API access denied (403): ${api.take(160).ifBlank { "enable the Gmail API in Google Cloud." }}"
            code == 0 -> "Gmail did not respond. Auto-sync will try again shortly."
            else -> "Gmail request failed (HTTP $code)${if (api.isNotBlank()) ": ${api.take(140)}" else ""}"
        }
    }

    private data class HttpJson(val code: Int, val body: JSONObject?)

    private fun fetch(url: String, token: String): HttpJson {
        val (code, body) = getJsonWithCode(url, token)
        return HttpJson(code, body)
    }

    private fun getJsonWithCode(url: String, token: String): Pair<Int, JSONObject?> = try {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 15000
            setRequestProperty("Authorization", "Bearer $token")
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        val json = runCatching { if (text.isNotBlank()) JSONObject(text) else null }.getOrNull()
        code to json
    } catch (_: Exception) {
        0 to null
    }

    private fun getJson(url: String, token: String): JSONObject? {
        val (code, json) = getJsonWithCode(url, token)
        return if (code in 200..299) json else null
    }

    /** One header value from a Gmail message payload, or "" when missing. */
    private fun headerOf(msg: JSONObject, name: String): String {
        val headers = msg.optJSONObject("payload")?.optJSONArray("headers") ?: return ""
        for (i in 0 until headers.length()) {
            val h = headers.optJSONObject(i) ?: continue
            if (h.optString("name").equals(name, true)) return h.optString("value")
        }
        return ""
    }

    /** Turns one Gmail message into a spend event, or null if it is not a purchase/order receipt. */
    fun parseMessage(msg: JSONObject, token: String? = null): TimelineEvent? {
        val labelSet = buildSet {
            msg.optJSONArray("labelIds")?.let { arr ->
                for (i in 0 until arr.length()) add(arr.optString(i))
            }
        }
        if ("CATEGORY_PROMOTIONS" in labelSet || "CATEGORY_SOCIAL" in labelSet) return null

        val payload = msg.optJSONObject("payload") ?: return null
        val headers = payload.optJSONArray("headers") ?: return null
        fun header(name: String): String {
            for (i in 0 until headers.length()) {
                val h = headers.optJSONObject(i) ?: continue
                if (h.optString("name").equals(name, true)) return h.optString("value")
            }
            return ""
        }
        val rawFrom = header("From")
        val fromDomain = rawFrom.substringAfterLast('@', "").substringBefore('>').trim().lowercase()
        val subject = header("Subject")
        if (promoSubject.containsMatchIn(subject)) return null

        val knownSender = senders.firstOrNull { s -> s.domains.any { d -> fromDomain == d || fromDomain.endsWith(".$d") } }
        val isPurchaseTag = "CATEGORY_PURCHASES" in labelSet
        val isImportantTag = "IMPORTANT" in labelSet

        if (knownSender == null && !isPurchaseTag && !isImportantTag) return null
        if (!orderSubject.containsMatchIn(subject) && !isPurchaseTag) return null

        var body = bodyText(payload)
        val whenMs = msg.optString("internalDate").toLongOrNull() ?: System.currentTimeMillis()
        val status = statusFrom(subject)
        var total = totalRegex.find(body)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull()
        val subtotal = subtotalRegex.find(body)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull()
        val delivery = deliveryRegex.find(body)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull()
        val tax = taxRegex.find(body)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull()
        val discount = discountRegex.find(body)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull()

        // Lightweight PDF invoice fallback (zero dependencies, only when body has no total and PDF <= 400 KB).
        if (total == null && token != null) {
            val pdfText = readSmallPdfAttachment(msg.optString("id"), payload, token)
            if (pdfText.isNotBlank()) {
                body = body + "\n" + pdfText
                total = totalRegex.find(pdfText)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull()
            }
        }
        val effectiveTotal = total ?: subtotal

        val ref = orderIdPatterns.firstNotNullOfOrNull { r -> r.find(subject + " " + body)?.groupValues?.get(1) }.orEmpty()

        // For non-hardcoded senders (Purchases / Important), require an actual amount or order ref so newsletters stay out.
        if (knownSender == null && effectiveTotal == null && ref.isEmpty()) return null

        val brand = knownSender?.brand ?: inferBrand(rawFrom, fromDomain)
        val category = knownSender?.category ?: SpendCategorizer.classify("$brand $subject", EventCategory.SHOPPING)
        val senderForItems = knownSender ?: Sender(brand, listOf(fromDomain), category)
        val items = itemsFrom(senderForItems, subject, body)
        val place = (fromPlaceRegex.find(subject) ?: fromPlaceRegex.find(body))
            ?.groupValues?.get(1)?.trim()?.trim('-', '.', ',')?.takeIf { it.length >= 3 }.orEmpty()

        return TimelineEvent(
            category = category,
            title = if (place.isNotEmpty()) "$brand · $place" else "$brand order",
            amountInr = effectiveTotal?.takeIf { status != OrderStatus.CANCELLED },
            startTimeMillis = whenMs,
            source = IngestionSource.GMAIL,
            metadata = buildMap {
                put("brand", brand)
                put("status", status.key)
                put("steps", "${status.key}@$whenMs")
                put("summary", subject.take(120))
                if (isPurchaseTag) put("gmail_tag", "Purchases")
                else if (isImportantTag && knownSender == null) put("gmail_tag", "Important")
                if (place.isNotEmpty()) put("restaurant", place)
                if (items.isNotEmpty()) put("items", items.joinToString("; "))
                if (ref.isNotEmpty()) put("ref", ref)
                if (subtotal != null) put("subtotal", subtotal.toString())
                if (delivery != null) put("delivery_fee", delivery.toString())
                if (tax != null) put("tax", tax.toString())
                if (discount != null) put("discount", discount.toString())
            },
        )
    }

    private fun inferBrand(rawFrom: String, domain: String): String {
        val display = rawFrom.substringBefore('<').trim().trim('"', '\'').trim()
        if (display.length in 2..32 && !display.contains('@')) return display
        val host = domain.substringBeforeLast('.').substringAfterLast('.')
        return host.replaceFirstChar { it.uppercase() }.ifBlank { "Purchase" }
    }

    /** Reads text from the first small PDF attachment (<= 400 KB) using standard FlateDecode — no heavy PDF library. */
    private fun readSmallPdfAttachment(messageId: String, payload: JSONObject, token: String): String {
        if (messageId.isBlank()) return ""
        var attId: String? = null
        fun findPdf(part: JSONObject) {
            if (attId != null) return
            val mime = part.optString("mimeType").lowercase()
            val name = part.optString("filename").lowercase()
            val body = part.optJSONObject("body")
            val size = body?.optInt("size", 0) ?: 0
            val id = body?.optString("attachmentId").orEmpty()
            if ((mime == "application/pdf" || name.endsWith(".pdf")) && id.isNotBlank() && size in 1..400_000) {
                attId = id
                return
            }
            part.optJSONArray("parts")?.let { parts ->
                for (i in 0 until parts.length()) parts.optJSONObject(i)?.let { findPdf(it) }
            }
        }
        findPdf(payload)
        val id = attId ?: return ""
        val got = getJson("$API/$messageId/attachments/$id", token) ?: return ""
        val data = got.optString("data")
        if (data.isBlank()) return ""
        val bytes = runCatching { Base64.decode(data, Base64.URL_SAFE) }.getOrNull() ?: return ""
        return extractPdfText(bytes)
    }

    private fun extractPdfText(pdf: ByteArray): String {
        val raw = String(pdf, Charsets.ISO_8859_1)
        val out = StringBuilder()
        var pos = 0
        while (pos < raw.length && out.length < 6000) {
            val s = raw.indexOf("stream", pos)
            if (s < 0) break
            var start = s + 6
            if (start < raw.length && raw[start] == '\r') start++
            if (start < raw.length && raw[start] == '\n') start++
            val e = raw.indexOf("endstream", start)
            if (e < 0) break
            pos = e + 9
            val chunk = pdf.copyOfRange(start, e.coerceAtMost(pdf.size))
            val decoded = inflateOrRaw(chunk)
            val text = pullPdfStrings(decoded)
            if (text.isNotBlank()) out.append(text).append('\n')
        }
        return out.toString()
    }

    private fun inflateOrRaw(bytes: ByteArray): String {
        return runCatching {
            val inf = java.util.zip.Inflater()
            inf.setInput(bytes)
            val buf = ByteArray(4096)
            val baos = java.io.ByteArrayOutputStream()
            var guard = 0
            while (!inf.finished() && guard < 64) {
                val n = inf.inflate(buf)
                if (n <= 0) break
                baos.write(buf, 0, n)
                guard++
            }
            inf.end()
            if (baos.size() > 0) baos.toString("ISO-8859-1") else String(bytes, Charsets.ISO_8859_1)
        }.getOrElse { String(bytes, Charsets.ISO_8859_1) }
    }

    private fun pullPdfStrings(stream: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < stream.length && sb.length < 3000) {
            if (stream[i] == '(') {
                i++
                val word = StringBuilder()
                while (i < stream.length && stream[i] != ')') {
                    if (stream[i] == '\\' && i + 1 < stream.length) {
                        i++
                        word.append(stream[i])
                    } else {
                        val c = stream[i]
                        if (c.code in 32..126) word.append(c)
                    }
                    i++
                }
                if (word.isNotEmpty()) sb.append(word).append(' ')
            }
            i++
        }
        return sb.toString().replace(Regex("""\s+"""), " ").trim()
    }

    private fun statusFrom(subject: String): OrderStatus = when {
        Regex("""(?i)cancel""").containsMatchIn(subject) -> OrderStatus.CANCELLED
        Regex("""(?i)delivered""").containsMatchIn(subject) -> OrderStatus.DELIVERED
        Regex("""(?i)shipped|out for delivery|on the way""").containsMatchIn(subject) -> OrderStatus.ON_THE_WAY
        else -> OrderStatus.PLACED
    }

    private fun itemsFrom(sender: Sender, subject: String, body: String): List<String> {
        // Amazon and Flipkart put the product name in the subject: Ordered: "Product name"
        if (sender.category == EventCategory.SHOPPING) {
            return quotedTitle.find(subject)?.groupValues?.get(1)?.let { listOf(it.trim().take(70)) }
                ?: listOfNotNull(subject.substringAfter(':', "").trim().takeIf { it.length >= 4 }?.take(70))
        }
        val out = mutableListOf<String>()
        body.lineSequence().map { it.trim().replace(Regex("\\s+"), " ") }.forEach { line ->
            if (line.length !in 3..90 || notItem.containsMatchIn(line)) return@forEach
            val name = itemQtyFirst.find(line)?.let { m ->
                val price = m.groupValues[3].takeIf { it.isNotBlank() }?.let { " · ₹$it" }.orEmpty()
                "${m.groupValues[1]} x ${m.groupValues[2].trim()}$price"
            } ?: itemNameFirst.find(line)?.let { m ->
                val price = m.groupValues[3].takeIf { it.isNotBlank() }?.let { " · ₹$it" }.orEmpty()
                "${m.groupValues[2]} x ${m.groupValues[1].trim()}$price"
            }
            if (name != null && out.none { it.equals(name, true) }) out += name.take(96)
        }
        return out.take(15)
    }

    /** Plain text from the message; HTML is reduced to readable lines when there is no plain part. */
    private fun bodyText(part: JSONObject): String {
        val plain = StringBuilder()
        val html = StringBuilder()
        fun walk(p: JSONObject) {
            val mime = p.optString("mimeType")
            val data = p.optJSONObject("body")?.optString("data").orEmpty()
            if (data.isNotEmpty()) {
                val text = runCatching { String(Base64.decode(data, Base64.URL_SAFE), Charsets.UTF_8) }.getOrDefault("")
                when (mime) {
                    "text/plain" -> plain.append(text).append('\n')
                    "text/html" -> html.append(stripHtml(text)).append('\n')
                }
            }
            p.optJSONArray("parts")?.let { parts ->
                for (i in 0 until parts.length()) parts.optJSONObject(i)?.let { walk(it) }
            }
        }
        walk(part)
        return plain.toString().ifBlank { html.toString() }
    }

    private fun stripHtml(h: String): String = h
        .replace(Regex("(?is)<(style|script|head)[^>]*>.*?</\\1>"), " ")
        .replace(Regex("(?i)<br\\s*/?>|</(p|div|tr|li|h[1-6])>"), "\n")
        .replace(Regex("(?i)</td>"), "  ")
        .replace(Regex("<[^>]+>"), " ")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace(Regex("&#(8377|x20b9);", RegexOption.IGNORE_CASE), "₹")
        .replace(Regex("[ \t]+"), " ")
}

/** Alarm entry for the paced Gmail sync. One batch per wake, then it reschedules itself. */
class GmailSyncReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (!GmailReceipts.autoEnabled(context)) return
        val pending = goAsync()
        Thread {
            try {
                GmailReceipts.autoTick(context.applicationContext)
            } finally {
                pending.finish()
            }
        }.start()
    }
}
