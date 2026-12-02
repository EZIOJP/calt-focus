package com.calt.focus.capture

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the phone already decided about a mail, message, or notification.
 * [via] is "rule" or "ai". Pending cards are suggestions; the others were added already.
 */
data class ReviewCard(
    val id: String,
    val kind: String,
    val title: String,
    val detail: String,
    val amountInr: Double?,
    val remindAtMillis: Long,
    val source: String,
    val via: String,
    val pending: Boolean,
    val action: String,
    val ref: String,
    val atMillis: Long,
)

/** Local log of rule hits and AI suggestions. Stays on the phone. Newest pending cards first. */
object ReviewFeed {
    private const val PREF = "calt_review_feed"
    private const val KEY = "cards"
    private const val MAX = 40

    fun cards(ctx: Context): List<ReviewCard> = load(ctx).sortedWith(
        compareByDescending<ReviewCard> { it.pending }.thenByDescending { it.atMillis },
    )

    fun note(ctx: Context, card: ReviewCard) {
        synchronized(this) {
            val next = listOf(card) + load(ctx).filterNot { it.id == card.id }
            save(ctx, next.take(MAX))
        }
    }

    fun fromEvent(ctx: Context, event: TimelineEvent, source: String) {
        val items = event.metadata["items"].orEmpty()
        val ref = event.metadata["ref"].orEmpty().ifBlank { event.metadata["pnr"].orEmpty() }
        val detail = listOf(event.category.label, items.take(90), ref.take(28))
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        note(
            ctx,
            ReviewCard(
                id = "ev_" + event.dedupKey().hashCode(),
                kind = "SPEND",
                title = event.title,
                detail = detail,
                amountInr = event.amountInr,
                remindAtMillis = 0L,
                source = source,
                via = "rule",
                pending = false,
                action = "none",
                ref = "",
                atMillis = event.startTimeMillis,
            ),
        )
    }

    fun fromMessage(ctx: Context, item: MessageReminderSuggestion) {
        val kind = MessageReminders.kindOf(item)
        note(
            ctx,
            ReviewCard(
                id = "msg_" + item.id,
                kind = kind,
                title = item.title,
                detail = item.snippet.take(90),
                amountInr = null,
                remindAtMillis = item.remindAtMillis,
                source = item.source,
                via = "rule",
                pending = true,
                action = "message",
                ref = item.id,
                atMillis = item.receivedAtMillis,
            ),
        )
    }

    fun fromBrain(ctx: Context, finding: BrainFinding) {
        note(
            ctx,
            ReviewCard(
                id = finding.id,
                kind = finding.kind,
                title = finding.title,
                detail = finding.detail,
                amountInr = finding.amountInr,
                remindAtMillis = finding.remindAtMillis,
                source = finding.source,
                via = "ai",
                pending = true,
                action = "brain",
                ref = finding.id,
                atMillis = System.currentTimeMillis(),
            ),
        )
    }

    fun markAdded(ctx: Context, id: String) {
        synchronized(this) {
            save(ctx, load(ctx).map { if (it.id == id) it.copy(pending = false) else it })
        }
    }

    fun remove(ctx: Context, id: String) {
        synchronized(this) { save(ctx, load(ctx).filterNot { it.id == id }) }
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    private fun load(ctx: Context): List<ReviewCard> {
        val raw = prefs(ctx).getString(KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                ReviewCard(
                    id = o.optString("id"),
                    kind = o.optString("kind"),
                    title = o.optString("title"),
                    detail = o.optString("detail"),
                    amountInr = if (o.isNull("amount")) null else o.optDouble("amount"),
                    remindAtMillis = o.optLong("remindAt"),
                    source = o.optString("source"),
                    via = o.optString("via", "rule"),
                    pending = o.optBoolean("pending"),
                    action = o.optString("action"),
                    ref = o.optString("ref"),
                    atMillis = o.optLong("at"),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun save(ctx: Context, list: List<ReviewCard>) {
        val arr = JSONArray()
        list.forEach { c ->
            arr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("kind", c.kind)
                    .put("title", c.title)
                    .put("detail", c.detail)
                    .put("amount", c.amountInr ?: JSONObject.NULL)
                    .put("remindAt", c.remindAtMillis)
                    .put("source", c.source)
                    .put("via", c.via)
                    .put("pending", c.pending)
                    .put("action", c.action)
                    .put("ref", c.ref)
                    .put("at", c.atMillis),
            )
        }
        prefs(ctx).edit().putString(KEY, arr.toString()).apply()
    }
}
