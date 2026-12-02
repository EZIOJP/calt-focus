package com.calt.focus.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** One food guess from a photo. Grams are an estimate and the user should check them. */
data class PhotoGuess(
    val name: String,
    val grams: Int,
    val kcalPer100g: Int,
    val proteinPer100g: Float,
    val confidence: Float,
)

/**
 * Calls the Gemini API straight from the phone.
 * The key is pasted into Settings and stored in this app's private preferences on the phone.
 * It is never compiled into the APK.
 */
object GeminiVision {
    private const val PREFS = "calt_gemini"
    private const val KEY = "api_key"

    /** Change this one line to switch models. The alias follows the newest Flash release. */
    private const val GEMINI_MODEL = "gemini-flash-latest"
    private const val ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models/$GEMINI_MODEL:generateContent"

    private const val PROMPT =
        "You are estimating a meal from one photo. Identify each distinct food visible. " +
            "For each, estimate the grams visible on the plate or in the container, " +
            "and the kcal and protein per 100 g for that food as typically prepared. " +
            "Reply with JSON only, in this exact shape: " +
            "{\"items\":[{\"food_name\":\"string\",\"estimated_grams\":number," +
            "\"kcal_per_100g\":number,\"protein_per_100g\":number,\"confidence\":number}]}. " +
            "confidence is 0 to 1. If you cannot tell, use a lower confidence rather than guessing high. " +
            "Use common names for regional dishes."

    private const val KEYSTORE = "AndroidKeyStore"
    private const val WRAP_ALIAS = "calt_gemini_key_wrap"

    /** A non-exportable AES key held in the Android Keystore. It cannot be copied off the device. */
    private fun wrapKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(WRAP_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(
                WRAP_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, wrapKey())
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String {
        val parts = stored.split(":")
        if (parts.size != 2) return ""
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val ct = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ct), Charsets.UTF_8)
    }

    /** Returns the decrypted key, or "" if none is saved or the Keystore key was lost (e.g. reinstall). */
    fun savedKey(ctx: Context): String {
        val stored = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: return ""
        return runCatching { decrypt(stored) }.getOrDefault("")
    }

    /** Returns false if the key could not be encrypted and saved. */
    fun saveKey(ctx: Context, key: String): Boolean = runCatching {
        val enc = encrypt(key.trim())
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, enc).apply()
        true
    }.getOrDefault(false)

    fun clearKey(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }

    suspend fun analyzeFood(apiKey: String, photo: File): Result<List<PhotoGuess>> = withContext(Dispatchers.IO) {
        runCatching {
            val jpeg = shrinkJpeg(photo)
            val b64 = Base64.encodeToString(jpeg, Base64.NO_WRAP)
            val body = JSONObject().apply {
                put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray()
                                .put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", b64)))
                                .put(JSONObject().put("text", PROMPT)),
                        ),
                    ),
                )
                put("generationConfig", JSONObject().put("responseMimeType", "application/json"))
            }
            val text = post(apiKey, body)
            parseItems(text)
        }
    }

    private fun post(apiKey: String, body: JSONObject): String {
        val conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 10_000
            readTimeout = 60_000
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("x-goog-api-key", apiKey)
        }
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) {
            val msg = runCatching { JSONObject(raw).getJSONObject("error").getString("message") }
                .getOrDefault("HTTP $code")
            error("Gemini error: $msg")
        }
        val reply = JSONObject(raw)
            .getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts").getJSONObject(0)
            .getString("text")
        return reply
    }

    private fun parseItems(reply: String): List<PhotoGuess> {
        val clean = reply.trim()
            .removePrefix("```json").removePrefix("```")
            .removeSuffix("```").trim()
        val arr = JSONObject(clean).optJSONArray("items") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val name = o.optString("food_name").trim()
            if (name.isEmpty()) return@mapNotNull null
            PhotoGuess(
                name = name,
                grams = o.optDouble("estimated_grams", 100.0).toInt().coerceIn(1, 2000),
                kcalPer100g = o.optDouble("kcal_per_100g", 0.0).toInt(),
                proteinPer100g = o.optDouble("protein_per_100g", 0.0).toFloat(),
                confidence = o.optDouble("confidence", 0.5).toFloat().coerceIn(0f, 1f),
            )
        }
    }

    /** Downscale to 1024 px on the long side so the upload stays small. */
    private fun shrinkJpeg(file: File, maxSide: Int = 1024): ByteArray {
        val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: error("Could not read the photo")
        val scale = maxSide.toFloat() / maxOf(bmp.width, bmp.height)
        val out = if (scale < 1f) {
            Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true)
        } else {
            bmp
        }
        val bos = ByteArrayOutputStream()
        out.compress(Bitmap.CompressFormat.JPEG, 85, bos)
        return bos.toByteArray()
    }
}
