package com.calt.focus.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Notes imported from the phone's file picker — kept under app files,
 * independent of the PC hub. Supports list + delete.
 */
object ImportedNotesStore {
    private const val PREF = "calt_imported_notes"
    private const val KEY_INDEX = "index_v1"

    data class Entry(
        val id: String,
        val name: String,
        val ext: String,
        val bytes: Long,
        val importedAtMs: Long,
        /** Relative path under PC notes root after hub sync (phone_imports/…). */
        val hubPath: String = "",
        val synced: Boolean = false,
    ) {
        val pathKey: String get() = hubPath.ifBlank { "phone://$id/$name" }
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    private fun dir(ctx: Context): File =
        File(ctx.filesDir, "imported_notes").also { if (!it.exists()) it.mkdirs() }

    private fun fileFor(ctx: Context, id: String, ext: String): File {
        val safeExt = ext.lowercase().ifBlank { "txt" }.replace(Regex("[^a-z0-9]"), "")
        return File(dir(ctx), "$id.$safeExt")
    }

    fun list(ctx: Context): List<Entry> {
        val raw = prefs(ctx).getString(KEY_INDEX, "[]").orEmpty()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id", "")
            if (id.isBlank()) return@mapNotNull null
            Entry(
                id = id,
                name = o.optString("name", "note"),
                ext = o.optString("ext", "txt"),
                bytes = o.optLong("bytes", 0L),
                importedAtMs = o.optLong("imported_at", 0L),
                hubPath = o.optString("hub_path", ""),
                synced = o.optBoolean("synced", false),
            )
        }.sortedByDescending { it.importedAtMs }
    }

    fun import(ctx: Context, name: String, ext: String, bytes: ByteArray): Entry {
        val id = UUID.randomUUID().toString().replace("-", "").take(16)
        val cleanExt = ext.lowercase().ifBlank { name.substringAfterLast('.', "txt") }
        val cleanName = name.ifBlank { "note.$cleanExt" }
        fileFor(ctx, id, cleanExt).writeBytes(bytes)
        val safeFile = cleanName.replace(Regex("""[^\w.\- ()\[\]]+"""), "_").take(80)
        val hubPath = "phone_imports/${id}_$safeFile"
        val entry = Entry(
            id = id,
            name = cleanName,
            ext = cleanExt,
            bytes = bytes.size.toLong(),
            importedAtMs = System.currentTimeMillis(),
            hubPath = hubPath,
            synced = false,
        )
        val next = listOf(entry) + list(ctx).filterNot { it.id == id }
        saveIndex(ctx, next)
        return entry
    }

    fun markSynced(ctx: Context, id: String, hubPath: String = ""): Entry? {
        val cur = list(ctx)
        val hit = cur.firstOrNull { it.id == id } ?: return null
        val updated = hit.copy(
            hubPath = hubPath.ifBlank { hit.hubPath },
            synced = true,
        )
        saveIndex(ctx, listOf(updated) + cur.filterNot { it.id == id })
        return updated
    }

    fun delete(ctx: Context, id: String): Entry? {
        val cur = list(ctx)
        val hit = cur.firstOrNull { it.id == id } ?: return null
        fileFor(ctx, hit.id, hit.ext).delete()
        saveIndex(ctx, cur.filterNot { it.id == id })
        val snap = StudyShortsStore.load(ctx)
        if (snap?.sourcePath == hit.pathKey || (hit.hubPath.isNotBlank() && snap?.sourcePath == hit.hubPath)) {
            StudyShortsStore.clear(ctx)
        }
        return hit
    }

    fun readBytes(ctx: Context, id: String): ByteArray? {
        val hit = list(ctx).firstOrNull { it.id == id } ?: return null
        val f = fileFor(ctx, hit.id, hit.ext)
        return if (f.exists()) f.readBytes() else null
    }

    fun readText(ctx: Context, id: String): String? =
        readBytes(ctx, id)?.toString(Charsets.UTF_8)

    private fun saveIndex(ctx: Context, entries: List<Entry>) {
        val arr = JSONArray()
        for (e in entries) {
            arr.put(
                JSONObject()
                    .put("id", e.id)
                    .put("name", e.name)
                    .put("ext", e.ext)
                    .put("bytes", e.bytes)
                    .put("imported_at", e.importedAtMs)
                    .put("hub_path", e.hubPath)
                    .put("synced", e.synced),
            )
        }
        prefs(ctx).edit().putString(KEY_INDEX, arr.toString()).apply()
    }
}

/**
 * Last-read note snapshot used by the block overlay as "Study Shorts"
 * (swipe cards instead of Instagram / Reddit / YouTube shorts).
 */
object StudyShortsStore {
    private const val PREF = "calt_study_shorts"
    private const val KEY = "snapshot_v1"

    data class Snapshot(
        val sourcePath: String,
        val title: String,
        val ext: String,
        val text: String,
        val topicId: String,
        val updatedAtMs: Long,
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun remember(
        ctx: Context,
        sourcePath: String,
        title: String,
        ext: String,
        text: String,
        topicId: String = "",
    ) {
        if (text.isBlank()) return
        // Cap size so SharedPreferences stays light; Study Shorts only need a few cards.
        val clipped = if (text.length > 120_000) text.take(120_000) else text
        val o = JSONObject()
            .put("path", sourcePath)
            .put("title", title)
            .put("ext", ext)
            .put("text", clipped)
            .put("topic_id", topicId)
            .put("updated_at", System.currentTimeMillis())
        prefs(ctx).edit().putString(KEY, o.toString()).apply()
    }

    fun updateTopic(ctx: Context, topicId: String) {
        val cur = load(ctx) ?: return
        remember(ctx, cur.sourcePath, cur.title, cur.ext, cur.text, topicId)
    }

    fun load(ctx: Context): Snapshot? {
        val raw = prefs(ctx).getString(KEY, null) ?: return null
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val text = o.optString("text", "")
        if (text.isBlank()) return null
        return Snapshot(
            sourcePath = o.optString("path", ""),
            title = o.optString("title", "Note"),
            ext = o.optString("ext", "md"),
            text = text,
            topicId = o.optString("topic_id", ""),
            updatedAtMs = o.optLong("updated_at", 0L),
        )
    }

    fun clear(ctx: Context) {
        prefs(ctx).edit().remove(KEY).apply()
    }

    fun cards(ctx: Context): Pair<Snapshot, List<NoteTopic>>? {
        val snap = load(ctx) ?: return null
        val cards = NoteFormat.cards(snap.text)
        if (cards.isEmpty()) {
            // Plain text / unstructured — one short from the start.
            val body = snap.text.trim().take(900)
            if (body.isBlank()) return null
            return snap to listOf(NoteTopic(id = "S1", title = snap.title, body = body))
        }
        return snap to cards
    }
}
