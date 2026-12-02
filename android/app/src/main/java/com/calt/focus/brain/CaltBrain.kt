package com.calt.focus.brain

import android.content.Context
import android.net.Uri
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.tool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * On-device "brain" for CALT Focus. Runs Qwen3-0.6B (LiteRT int4, ~328 MB) through LiteRT-LM with tool calling.
 * Chosen after testing: FunctionGemma 270M picked the wrong tool too often without fine-tuning.
 * The model file is not bundled in the APK: the user imports it once (file picker or adb push
 * into the app's external files/models folder).
 */
object CaltBrain {
    const val MODEL_FILE = "qwen3-0.6b.litertlm"
    private const val MIN_MODEL_BYTES = 100_000_000L
    /** Qwen3 skips its long reasoning block when this is in the user turn; keeps replies fast on phones. */
    private const val NO_THINK = " /no_think"

    private val lock = Mutex()
    private var engine: Engine? = null

    private const val SYSTEM = "You are CALT, the user's focus assistant on their phone. " +
        "Call a tool when the user asks for an action or information about their day, to-dos, PC, or spending. " +
        "Keep the final answer to one short sentence."

    private const val CLASSIFY_SYSTEM = "You classify one phone notification for a student's focus app. " +
        "Answer with exactly one line in the format the user gives. No extra words."

    fun modelFile(ctx: Context): File {
        val dir = ctx.getExternalFilesDir("models") ?: File(ctx.filesDir, "models")
        dir.mkdirs()
        return File(dir, MODEL_FILE)
    }

    fun modelReady(ctx: Context): Boolean {
        val f = modelFile(ctx)
        return f.exists() && f.length() >= MIN_MODEL_BYTES
    }

    /** Copies the user-picked model into the app's models folder. Returns size in bytes. */
    suspend fun importModel(ctx: Context, uri: Uri): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val target = modelFile(ctx)
            val part = File(target.parentFile, "$MODEL_FILE.part")
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                part.outputStream().use { out -> input.copyTo(out) }
            } ?: error("Could not open the picked file")
            lock.withLock {
                engine?.close()
                engine = null
            }
            if (part.length() < MIN_MODEL_BYTES) {
                part.delete()
                error("That file is too small to be the CALT model (expected about 283 MB)")
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) error("Could not save the model file")
            target.length()
        }
    }

    /** Must be called while holding [lock]. Loads the model once and keeps it warm. */
    private fun engineLocked(ctx: Context): Engine =
        engine ?: Engine(
            EngineConfig(
                modelPath = modelFile(ctx).absolutePath,
                backend = Backend.CPU(),
                cacheDir = ctx.cacheDir.path,
            ),
        ).also {
            it.initialize()
            engine = it
        }

    /** Sends one request through the model. Tool calls run automatically via [actions]. */
    suspend fun ask(ctx: Context, prompt: String, actions: BrainActions): String = withContext(Dispatchers.IO) {
        lock.withLock {
            engineLocked(ctx).createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(SYSTEM),
                    tools = listOf(tool(BrainTools(actions))),
                ),
            ).use { conversation ->
                conversation.sendMessage(prompt + NO_THINK).toString().trim()
            }
        }
    }

    /**
     * Plain-text classification with no tools. Used by the incoming-item inbox, so the model
     * only reads one notification and answers in a fixed one-line format.
     */
    suspend fun classify(ctx: Context, prompt: String): String = withContext(Dispatchers.IO) {
        lock.withLock {
            engineLocked(ctx).createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(CLASSIFY_SYSTEM),
                    // One short line is all we need. Without a cap the model keeps generating for minutes on this phone.
                    maxOutputToken = 48,
                ),
            ).use { conversation ->
                conversation.sendMessage(prompt + NO_THINK).toString().trim()
            }
        }
    }

    fun close() {
        engine?.close()
        engine = null
    }
}
