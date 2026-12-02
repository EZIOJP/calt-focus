package com.calt.focus.capture

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * One input the rules looked at (an SMS, an allowed app notification, or a Gmail message).
 * [kinds] is what the rules decided: SPEND, REMINDER, CLASS or JOB. Empty means no rule matched.
 * Stored only on this phone, newest [InputLog.MAX] entries.
 */
data class InputEntry(
    val id: String,
    val atMillis: Long,
    val channel: String,
    val sender: String,
    val text: String,
    val kinds: List<String>,
    val reason: String,
) {
    /** Pages the output lands on ("Spend", "Planner"). Empty when no rule matched. */
    val pages: List<String>
        get() = kinds.map { InputLog.pageFor(it) }.distinct()
}

object InputLog {
    private const val PREF = "calt_input_log"
    private const val KEY = "entries"
    const val MAX = 300

    fun pageFor(kind: String): String = if (kind == "SPEND") "Spend" else "Planner"

    /** Human reason shown on the Rules page. Pass the rule name that matched, or null. */
    fun reasonFor(spend: String?, reminder: String?): String = when {
        spend != null && reminder != null -> "$spend + $reminder"
        spend != null -> spend
        reminder != null -> reminder
        else -> "No rule matched"
    }

    fun record(
        ctx: Context,
        channel: String,
        sender: String,
        text: String,
        atMillis: Long,
        kinds: List<String>,
        reason: String,
    ) {
        recordAll(ctx, listOf(entry(channel, sender, text, atMillis, kinds, reason)))
    }

    fun recordAll(ctx: Context, items: List<InputEntry>) {
        if (items.isEmpty()) return
        synchronized(this) {
            val current = load(ctx)
            val known = current.map { it.id }.toHashSet()
            val fresh = items.filter { known.add(it.id) }
            if (fresh.isEmpty()) return
            val next = (fresh + current).sortedByDescending { it.atMillis }.take(MAX)
            save(ctx, next)
        }
    }

    /** Newest first. */
    @Synchronized
    fun entries(ctx: Context): List<InputEntry> = load(ctx).sortedByDescending { it.atMillis }

    @Synchronized
    fun clear(ctx: Context) {
        prefs(ctx).edit().remove(KEY).apply()
    }

    fun entry(
        channel: String,
        sender: String,
        text: String,
        atMillis: Long,
        kinds: List<String>,
        reason: String,
    ): InputEntry {
        val clean = text.replace(Regex("""\s+"""), " ").trim().take(160)
        val who = sender.replace(Regex("""\s+"""), " ").trim().take(60)
        return InputEntry(
            id = "in_" + "$channel|$who|$clean|$atMillis".hashCode(),
            atMillis = atMillis,
            channel = channel,
            sender = who.ifBlank { channel },
            text = clean,
            kinds = kinds.distinct(),
            reason = reason,
        )
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    private fun load(ctx: Context): List<InputEntry> {
        val raw = prefs(ctx).getString(KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val kindsArr = o.optJSONArray("kinds") ?: JSONArray()
                InputEntry(
                    id = o.optString("id"),
                    atMillis = o.optLong("at"),
                    channel = o.optString("channel"),
                    sender = o.optString("sender"),
                    text = o.optString("text"),
                    kinds = (0 until kindsArr.length()).map { kindsArr.optString(it) },
                    reason = o.optString("reason"),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun save(ctx: Context, list: List<InputEntry>) {
        val arr = JSONArray()
        list.forEach { e ->
            val kinds = JSONArray()
            e.kinds.forEach { kinds.put(it) }
            arr.put(
                JSONObject()
                    .put("id", e.id)
                    .put("at", e.atMillis)
                    .put("channel", e.channel)
                    .put("sender", e.sender)
                    .put("text", e.text)
                    .put("kinds", kinds)
                    .put("reason", e.reason),
            )
        }
        prefs(ctx).edit().putString(KEY, arr.toString()).apply()
    }
}
