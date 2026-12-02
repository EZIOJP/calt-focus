package com.calt.focus.capture

import android.content.Context
import com.calt.focus.system.DeviceBox
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class UnmatchedNotice(val atMillis: Long, val app: String, val text: String)

/**
 * Notifications from the allowed payment and order apps that were NOT counted as spend.
 * Kept (encrypted on this phone, last 40) so you can see what the parser misses.
 * Long digit runs (OTPs, UPI refs, account numbers) are masked before they are stored.
 */
object UnmatchedNotices {
    private const val MAX = 40
    private val longDigits = Regex("""\d{6,}""")

    private fun file(ctx: Context) = File(ctx.filesDir, "unmatched.box")

    fun load(ctx: Context): List<UnmatchedNotice> {
        val raw = DeviceBox.read(file(ctx)) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                UnmatchedNotice(o.optLong("at"), o.optString("app"), o.optString("text"))
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun add(ctx: Context, app: String, title: String, text: String) {
        val body = listOf(title, text).filter { it.isNotBlank() }.joinToString(" — ")
        if (body.isBlank()) return
        val clean = body.replace(longDigits, "#####").take(160)
        val arr = JSONArray()
        arr.put(JSONObject().put("at", System.currentTimeMillis()).put("app", app).put("text", clean))
        load(ctx).take(MAX - 1).forEach {
            arr.put(JSONObject().put("at", it.atMillis).put("app", it.app).put("text", it.text))
        }
        DeviceBox.write(file(ctx), arr.toString())
    }

    fun clear(ctx: Context) {
        file(ctx).delete()
    }
}
