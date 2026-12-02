package com.calt.focus.selflog

import android.content.Context
import com.calt.focus.system.PersonalVault
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Each source has its own switch. Everything starts off. */
enum class SelfSource(val key: String, val label: String, val hint: String) {
    CHECKIN("checkin", "Daily check-in", "Energy, mood, and what came before"),
    PLACES("places", "Named places", "Places you save yourself, rounded to about 100 m"),
    STEPS("steps", "Steps", "Steps since your first reading each day, taken when you tap Read"),
    CALENDAR("calendar", "Calendar", "Today's events, read only"),
    UNLOCKS("unlocks", "Phone unlocks", "Unlock count today from Android usage events"),
    APPFLOW("appflow", "App flow", "Which app came after which today. App names only, no content"),
    SNAP("snap", "Snap", "Small photos you take on purpose"),
}

data class SelfEntry(
    val id: String,
    val source: String,
    val at: Long,
    val title: String,
    val detail: String = "",
    val extra: Map<String, String> = emptyMap(),
)

object SelfLogStore {
    private const val PREF = "calt_selflog"
    private const val FILE = "selflog.json"

    fun newId(): String = UUID.randomUUID().toString()

    fun isOn(ctx: Context, src: SelfSource): Boolean =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean("on_${src.key}", false)

    fun setOn(ctx: Context, src: SelfSource, on: Boolean) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean("on_${src.key}", on).apply()
    }

    private fun file(ctx: Context) = File(ctx.filesDir, FILE)

    fun load(ctx: Context): List<SelfEntry> {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        val raw = f.readText()
        val json = if (PersonalVault.isEnabled(ctx)) {
            PersonalVault.open(raw) ?: return emptyList()
        } else {
            raw
        }
        return try {
            parse(JSONArray(json))
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun save(ctx: Context, items: List<SelfEntry>): Boolean {
        val json = toJson(items).toString()
        val out = if (PersonalVault.isEnabled(ctx)) {
            PersonalVault.seal(json) ?: return false
        } else {
            json
        }
        file(ctx).writeText(out)
        return true
    }

    fun add(ctx: Context, entry: SelfEntry): Boolean {
        val items = load(ctx).toMutableList()
        items.add(0, entry)
        return save(ctx, items.take(2000))
    }

    fun deleteSource(ctx: Context, src: SelfSource) {
        save(ctx, load(ctx).filter { it.source != src.key })
    }

    fun deleteAll(ctx: Context) {
        file(ctx).delete()
    }

    fun exportText(ctx: Context): String = toJson(load(ctx)).toString(2)

    private fun toJson(items: List<SelfEntry>): JSONArray {
        val arr = JSONArray()
        items.forEach { e ->
            arr.put(
                JSONObject().apply {
                    put("id", e.id)
                    put("source", e.source)
                    put("at", e.at)
                    put("title", e.title)
                    put("detail", e.detail)
                    put("extra", JSONObject(e.extra))
                }
            )
        }
        return arr
    }

    private fun parse(arr: JSONArray): List<SelfEntry> = (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        val ex = o.optJSONObject("extra")
        val map = buildMap<String, String> {
            ex?.keys()?.forEach { k -> put(k, ex.optString(k)) }
        }
        SelfEntry(
            id = o.optString("id"),
            source = o.optString("source"),
            at = o.optLong("at"),
            title = o.optString("title"),
            detail = o.optString("detail"),
            extra = map,
        )
    }
}
