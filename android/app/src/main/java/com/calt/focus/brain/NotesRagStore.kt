package com.calt.focus.brain

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlin.math.sqrt

/**
 * On-device SQLite vector store for offline semantic search across synced CALT notes.
 */
class NotesRagStore(ctx: Context) : SQLiteOpenHelper(ctx, "calt_notes_rag.db", null, 1) {

    data class Hit(val docId: String, val title: String, val snippet: String, val score: Float)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS note_chunks (
                doc_id TEXT NOT NULL,
                chunk_idx INTEGER NOT NULL,
                title TEXT NOT NULL,
                snippet TEXT NOT NULL,
                vec TEXT NOT NULL,
                PRIMARY KEY (doc_id, chunk_idx)
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun indexNote(docId: String, title: String, content: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("note_chunks", "doc_id = ?", arrayOf(docId))
            val chunks = chunkText(content)
            chunks.forEachIndexed { idx, chunk ->
                val vec = hashedVec("$title $chunk")
                val cv = ContentValues().apply {
                    put("doc_id", docId)
                    put("chunk_idx", idx)
                    put("title", title)
                    put("snippet", chunk.take(360))
                    put("vec", vec.joinToString(","))
                }
                db.insert("note_chunks", null, cv)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun search(query: String, limit: Int = 6): List<Hit> {
        val qVec = hashedVec(query)
        val hits = mutableListOf<Hit>()
        readableDatabase.rawQuery("SELECT doc_id, title, snippet, vec FROM note_chunks", null).use { cur ->
            while (cur.moveToNext()) {
                val docId = cur.getString(0)
                val title = cur.getString(1)
                val snippet = cur.getString(2)
                val vec = cur.getString(3).split(",").mapNotNull { it.toFloatOrNull() }
                val score = dot(qVec, vec)
                if (score > 0.08f) {
                    hits += Hit(docId, title, snippet, score)
                }
            }
        }
        return hits.sortedByDescending { it.score }
            .distinctBy { it.docId }
            .take(limit)
    }

    private fun chunkText(text: String, size: Int = 480, overlap: Int = 80): List<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return emptyList()
        if (clean.length <= size) return listOf(clean)
        val out = mutableListOf<String>()
        var start = 0
        while (start < clean.length) {
            val end = (start + size).coerceAtMost(clean.length)
            out += clean.substring(start, end).trim()
            if (end >= clean.length) break
            start = (end - overlap).coerceAtLeast(start + 1)
        }
        return out
    }

    private fun hashedVec(text: String, dim: Int = 256): FloatArray {
        val v = FloatArray(dim)
        val toks = Regex("[a-z0-9]{2,}").findAll(text.lowercase()).map { it.value }.toList()
        for (t in toks) {
            val h = t.hashCode()
            val idx = (h and 0x7fffffff) % dim
            v[idx] += if ((h and 1) == 0) 1f else -1f
        }
        val norm = sqrt(v.fold(0f) { acc, x -> acc + x * x })
        if (norm > 0f) {
            for (i in v.indices) v[i] /= norm
        }
        return v
    }

    private fun dot(a: FloatArray, b: List<Float>): Float {
        val n = minOf(a.size, b.size)
        var s = 0f
        for (i in 0 until n) s += a[i] * b[i]
        return s
    }
}
