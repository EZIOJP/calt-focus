package com.calt.focus.brain

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Shared on-device model storage and downloader for MediaPipe Tasks + LiteRT-LM.
 * Reuses the same external files/models directory as [CaltBrain] so large models
 * are never bundled in the APK.
 */
object ModelManager {

    data class ModelSpec(
        val key: String,
        val filename: String,
        val label: String,
        val sizeMb: Int,
        val url: String,
    )

    val CATALOG: List<ModelSpec> = listOf(
        ModelSpec(
            key = "text_embedder",
            filename = "universal_sentence_encoder.tflite",
            label = "Text Embedder (USE)",
            sizeMb = 25,
            url = "https://huggingface.co/litert-community/MediaPipe-TextEmbedder-Universal-Sentence-Encoder/resolve/main/universal_sentence_encoder.tflite",
        ),
        ModelSpec(
            key = "decision_maker",
            filename = "embeddinggemma-2-text-270m.litertlm",
            label = "Decision Maker (EmbeddingGemma-2 270M)",
            sizeMb = 163,
            url = "https://huggingface.co/litert-community/embeddinggemma-2-text-270m-litert-lm/resolve/main/embeddinggemma-2-text-270m.litertlm",
        ),
        ModelSpec(
            key = "text_summarizer",
            filename = "summarization_quant_200m_2modes.litertlm",
            label = "Text Summarizer (200M)",
            sizeMb = 200,
            url = "https://huggingface.co/litert-community/MediaPipe-TextSummarizer-200M/resolve/main/summarization_quant_200m_2modes.litertlm",
        ),
        ModelSpec(
            key = "universal_embedder",
            filename = "embeddinggemma-2-text-vision-440m.litertlm",
            label = "Universal Embedder (440M)",
            sizeMb = 376,
            url = "https://huggingface.co/litert-community/embeddinggemma-2-text-vision-440m-litert-lm/resolve/main/embeddinggemma-2-text-vision-440m.litertlm",
        ),
        ModelSpec(
            key = "audio_transcriber",
            filename = "parakeet_tdt_0.6b_v3_5s_i8_stateful.litertlm",
            label = "Audio Transcriber (Parakeet 0.6B)",
            sizeMb = 590,
            url = "https://huggingface.co/litert-community/parakeet-tdt-0.6b-v3/resolve/main/parakeet_tdt_0.6b_v3_5s_i8_stateful.litertlm",
        ),
    )

    fun modelsDir(ctx: Context): File {
        val dir = ctx.getExternalFilesDir("models") ?: File(ctx.filesDir, "models")
        dir.mkdirs()
        return dir
    }

    fun fileFor(ctx: Context, key: String): File? {
        val spec = CATALOG.firstOrNull { it.key == key } ?: return null
        return File(modelsDir(ctx), spec.filename)
    }

    fun isReady(ctx: Context, key: String): Boolean {
        val f = fileFor(ctx, key) ?: return false
        return f.exists() && f.length() > 1024L
    }

    suspend fun download(
        ctx: Context,
        key: String,
        onProgress: (Float) -> Unit = {},
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val spec = CATALOG.firstOrNull { it.key == key }
                ?: error("Unknown model key: $key")
            val dest = File(modelsDir(ctx), spec.filename)
            val part = File(dest.parentFile, "${spec.filename}.part")
            val conn = (URL(spec.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "CALT-Focus-Android/1.0")
            }
            try {
                val total = conn.contentLengthLong
                var done = 0L
                conn.inputStream.use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(128 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (total > 0) {
                                onProgress((done.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            if (dest.exists()) dest.delete()
            check(part.renameTo(dest)) { "Could not finalize ${spec.filename}" }
            onProgress(1f)
            dest
        }
    }
}
