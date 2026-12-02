package com.calt.focus.system

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.calt.focus.data.CaltHubClient
import com.calt.focus.data.HubConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max

/**
 * Shared Phone <-> PC clipboard helper (text and images).
 * Used by Settings, the Copy-to-PC widget, and Share -> Copy to PC.
 */
object CaltClipboardBridge {
    private const val APP_PREFS = "calt_focus_prefs"
    private const val MAX_SIDE_PX = 2048

    fun hubConfig(ctx: Context): HubConfig? {
        val p = ctx.getSharedPreferences(APP_PREFS, Context.MODE_PRIVATE)
        val key = p.getString("hub_key", null)?.takeIf { it.isNotBlank() } ?: return null
        val url = p.getString("hub_url", null)?.takeIf { it.isNotBlank() } ?: HubConfig().baseUrl
        val local = p.getString("hub_local_url", null)?.takeIf { it.isNotBlank() } ?: HubConfig().localBaseUrl
        return HubConfig(baseUrl = url, localBaseUrl = local, ingestKey = key)
    }

    /**
     * Reads the phone's current clipboard (must be called while an Activity has window focus on Android 10+).
     * If the clipboard holds an image URI, sends the image to the PC clipboard; otherwise sends text.
     */
    suspend fun pushCurrentClipboard(ctx: Context, cfgOverride: HubConfig? = null): String {
        val cfg = cfgOverride ?: hubConfig(ctx) ?: return "Open CALT Focus once to link the PC hub"
        val cm = ctx.getSystemService(ClipboardManager::class.java)
            ?: return "Clipboard unavailable"
        val clip = cm.primaryClip?.takeIf { it.itemCount > 0 }
            ?: return "Phone clipboard is empty"
        val item = clip.getItemAt(0)
        val uri = item.uri
        if (uri != null) {
            val mime = ctx.contentResolver.getType(uri).orEmpty()
            if (mime.startsWith("image/") || clip.description.hasMimeType("image/*")) {
                return pushImageUri(ctx, uri, cfg)
            }
        }
        val text = item.coerceToText(ctx)?.toString().orEmpty()
        if (text.isBlank()) return "Phone clipboard is empty"
        return CaltHubClient.pushPcClipboard(cfg, text) ?: "PC hub unreachable. Check Tailscale."
    }

    /** Decodes and sends an image URI to the PC's Windows clipboard (Ctrl+V ready). */
    suspend fun pushImageUri(ctx: Context, uri: Uri, cfgOverride: HubConfig? = null): String {
        val cfg = cfgOverride ?: hubConfig(ctx) ?: return "Open CALT Focus once to link the PC hub"
        val encoded = encodeImageUri(ctx, uri)
            ?: return "Could not read that image"
        return CaltHubClient.pushPcClipboardImage(cfg, encoded.first, encoded.second)
            ?: "PC hub unreachable. Check Tailscale."
    }

    /** Pulls text from the PC clipboard and copies it to the phone clipboard. */
    suspend fun pullToPhone(ctx: Context, cfgOverride: HubConfig? = null): String {
        val cfg = cfgOverride ?: hubConfig(ctx) ?: return "Open CALT Focus once to link the PC hub"
        val (text, err) = CaltHubClient.pullPcClipboard(cfg)
        if (err != null) return err
        if (text.isNullOrEmpty()) return "PC clipboard is empty"
        val cm = ctx.getSystemService(ClipboardManager::class.java)
            ?: return "Clipboard unavailable"
        cm.setPrimaryClip(ClipData.newPlainText("PC Clipboard", text))
        val preview = text.replace('\n', ' ').trim().take(40)
        return "Copied: $preview"
    }

    /**
     * Reads an image from [uri], scales it down if larger than [MAX_SIDE_PX], and encodes it as PNG/JPEG bytes.
     */
    suspend fun encodeImageUri(ctx: Context, uri: Uri): Pair<ByteArray, String>? = withContext(Dispatchers.IO) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val w = bounds.outWidth
            val h = bounds.outHeight
            if (w <= 0 || h <= 0) return@runCatching null

            var sample = 1
            while (max(w / sample, h / sample) > MAX_SIDE_PX * 2) sample *= 2

            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val rawBmp = ctx.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return@runCatching null

            val longest = max(rawBmp.width, rawBmp.height)
            val bmp = if (longest > MAX_SIDE_PX) {
                val scale = MAX_SIDE_PX.toFloat() / longest.toFloat()
                Bitmap.createScaledBitmap(
                    rawBmp,
                    (rawBmp.width * scale).toInt().coerceAtLeast(1),
                    (rawBmp.height * scale).toInt().coerceAtLeast(1),
                    true,
                ).also { if (it !== rawBmp) rawBmp.recycle() }
            } else {
                rawBmp
            }

            val out = ByteArrayOutputStream()
            val mime = ctx.contentResolver.getType(uri).orEmpty().lowercase()
            val usePng = mime.contains("png") && bmp.width * bmp.height <= 1_800_000
            if (usePng) {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                bmp.recycle()
                out.toByteArray() to "image/png"
            } else {
                bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
                bmp.recycle()
                out.toByteArray() to "image/jpeg"
            }
        }.getOrNull()
    }
}
