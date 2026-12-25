package com.calt.focus.brain

import android.content.Context
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.text.textembedder.TextEmbedder
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * On-device non-blocking content classifier + Read Mode summarizer + Bible verse extractor.
 * Uses MediaPipe [TextEmbedder] when downloaded via [ModelManager], with a zero-dependency
 * offline fallback. Classification is telemetry/analytics only — never triggers AppBlocker.
 */
object BrainClassifier {

    data class Classification(
        val label: String,
        val confidence: Float,
        val probabilities: Map<String, Float>,
        val engine: String,
    )

    data class ReadSummary(
        val summary: String,
        val points: List<String>,
        val classification: Classification,
    )

    private val CONTENT_CRITERIA = mapOf(
        "productive" to "Technical documentation, math, programming, data science, machine learning, lectures, study notes, bible study, sermons, tutorials, engineering.",
        "neutral" to "General news, weather, reference lookup, email, calendar, utilities, everyday informational articles.",
        "distracting" to "Entertainment gossip, memes, short-form doomscrolling, gaming streams, celebrity drama, clickbait, social media feeds.",
    )

    private val VERSE_REGEX = Regex(
        """\b((?:[1-3]\s+)?(?:Genesis|Exodus|Leviticus|Numbers|Deuteronomy|Joshua|Judges|Ruth|Samuel|Kings|Chronicles|Ezra|Nehemiah|Esther|Job|Psalms?|Proverbs|Ecclesiastes|Isaiah|Jeremiah|Lamentations|Ezekiel|Daniel|Hosea|Joel|Amos|Obadiah|Jonah|Micah|Nahum|Habakkuk|Zephaniah|Haggai|Zechariah|Malachi|Matthew|Mark|Luke|John|Acts|Romans|Corinthians|Galatians|Ephesians|Philippians|Colossians|Thessalonians|Timothy|Titus|Philemon|Hebrews|James|Peter|Jude|Revelation))\s+(\d{1,3}):(\d{1,3})(?:[-–—](\d{1,3}))?""",
        RegexOption.IGNORE_CASE,
    )

    @Volatile
    private var embedder: TextEmbedder? = null

    private fun ensureEmbedder(ctx: Context): TextEmbedder? {
        embedder?.let { return it }
        val file = ModelManager.fileFor(ctx, "text_embedder") ?: return null
        if (!file.exists() || file.length() <= 1024L) return null
        return runCatching {
            val base = BaseOptions.builder().setModelAssetPath(file.absolutePath).build()
            val opts = TextEmbedder.TextEmbedderOptions.builder()
                .setBaseOptions(base)
                .setL2Normalize(true)
                .build()
            TextEmbedder.createFromOptions(ctx, opts).also { embedder = it }
        }.getOrNull()
    }

    fun close() {
        runCatching { embedder?.close() }
        embedder = null
    }

    fun classifyContent(ctx: Context, text: String, criteria: Map<String, String> = CONTENT_CRITERIA): Classification {
        val clean = text.trim().take(4000)
        val emb = ensureEmbedder(ctx)
        if (emb != null && clean.isNotEmpty()) {
            val scores = runCatching {
                val qVec = emb.embed(clean).embeddingResult().embeddings().first()
                criteria.mapValues { (_, desc) ->
                    val dVec = emb.embed(desc).embeddingResult().embeddings().first()
                    TextEmbedder.cosineSimilarity(qVec, dVec).toFloat()
                }
            }.getOrNull()
            if (scores != null && scores.isNotEmpty()) {
                val probs = softmax(scores, 0.12f)
                val best = probs.maxBy { it.value }
                return Classification(best.key, best.value, probs, "mediapipe:TextEmbedder")
            }
        }
        val raw = criteria.mapValues { (_, desc) -> bowCosine(clean, desc) }
        val probs = if ((raw.values.maxOrNull() ?: 0f) <= 0f) {
            val eq = 1f / criteria.size.coerceAtLeast(1)
            criteria.keys.associateWith { eq }
        } else {
            softmax(raw, 0.12f)
        }
        val best = probs.maxBy { it.value }
        return Classification(best.key, best.value, probs, "lexical:offline")
    }

    fun summarizeReadMode(ctx: Context, text: String, maxPoints: Int = 4): ReadSummary {
        val sents = text.split(Regex("""(?<=[.!?])\s+|\n+"""))
            .map { it.trim().replace(Regex("""\s+"""), " ") }
            .filter { it.length >= 25 }
        val points = if (sents.isEmpty()) {
            listOf(text.trim().take(240))
        } else {
            val freqs = mutableMapOf<String, Int>()
            sents.forEach { s -> tokenize(s).forEach { w -> freqs[w] = (freqs[w] ?: 0) + 1 } }
            val maxF = (freqs.values.maxOrNull() ?: 1).toFloat()
            sents.mapIndexed { idx, s ->
                val toks = tokenize(s).distinct()
                val score = toks.sumOf { ((freqs[it] ?: 0) / maxF).toDouble() } / sqrt((toks.size + 2).toDouble())
                val boost = if (idx < 2) 1.2 else 1.0
                Triple(score * boost, idx, s)
            }.sortedByDescending { it.first }
                .take(maxPoints.coerceAtLeast(1))
                .sortedBy { it.second }
                .map { it.third }
        }
        val summary = points.joinToString("\n") { "• $it" }
        val cls = classifyContent(ctx, summary.ifBlank { text })
        return ReadSummary(summary, points, cls)
    }

    fun extractBibleVerses(text: String): List<String> =
        VERSE_REGEX.findAll(text).map { it.value.trim() }.distinct().toList()

    private fun tokenize(s: String): List<String> =
        Regex("[a-z0-9]{2,}").findAll(s.lowercase()).map { it.value }.toList()

    private fun bowCosine(a: String, b: String): Float {
        val ta = tokenize(a)
        val tb = tokenize(b)
        if (ta.isEmpty() || tb.isEmpty()) return 0f
        val ca = ta.groupingBy { it }.eachCount()
        val cb = tb.groupingBy { it }.eachCount()
        val dot = ca.entries.sumOf { (k, v) -> v * (cb[k] ?: 0) }.toFloat()
        val na = sqrt(ca.values.sumOf { it * it }.toFloat())
        val nb = sqrt(cb.values.sumOf { it * it }.toFloat())
        return if (na > 0f && nb > 0f) dot / (na * nb) else 0f
    }

    private fun softmax(scores: Map<String, Float>, temp: Float): Map<String, Float> {
        val mx = scores.values.maxOrNull() ?: 0f
        val exps = scores.mapValues { (_, v) -> exp(((v - mx) / temp).toDouble()).toFloat() }
        val sum = exps.values.sum().coerceAtLeast(1e-6f)
        return exps.mapValues { (_, v) -> v / sum }
    }
}
