package com.calt.focus.system

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Translucent, no-flicker foreground bridge for the Copy-to-PC widget and Android Share sheet.
 * Android 10+ blocks background BroadcastReceivers from reading ClipboardManager, so tapping
 * "Clip -> PC" on the home screen opens this invisible activity, waits for window focus (~30 ms),
 * sends the clipboard text or image to the PC hub, updates the widget status, and finishes.
 */
class CaltCopyActivity : ComponentActivity() {
    private var started = false
    private var waitingForFocus = false

    private val pickPhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) {
            finish()
        } else {
            runAndFinish("Sending photo to PC…") { CaltClipboardBridge.pushImageUri(this, uri) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            finish()
            return
        }
        handleIntent(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && waitingForFocus && !started) {
            started = true
            waitingForFocus = false
            runAndFinish("Sending clipboard to PC…") { CaltClipboardBridge.pushCurrentClipboard(this) }
        }
    }

    private fun handleIntent(i: Intent?) {
        if (i == null) {
            finish()
            return
        }
        // Handle Android Share -> "Copy to PC" (from Gallery, Screenshots, Chrome, WhatsApp, etc.)
        if (i.action == Intent.ACTION_SEND) {
            started = true
            val mime = i.type.orEmpty()
            val sharedUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                i.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (sharedUri != null && mime.startsWith("image/")) {
                runAndFinish("Sending photo to PC…") { CaltClipboardBridge.pushImageUri(this, sharedUri) }
                return
            }
            val sharedText = i.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            if (sharedText.isNotBlank()) {
                runAndFinish("Sending text to PC…") {
                    val cfg = CaltClipboardBridge.hubConfig(this)
                        ?: return@runAndFinish "Open CALT Focus once to link the PC hub"
                    com.calt.focus.data.CaltHubClient.pushPcClipboard(cfg, sharedText)
                        ?: "PC hub unreachable. Check Tailscale."
                }
                return
            }
            finish()
            return
        }

        when (i.getStringExtra(EXTRA_MODE)) {
            MODE_PUSH_CLIP -> {
                // Wait for window focus so Android 10+ allows reading ClipboardManager.
                waitingForFocus = true
            }
            MODE_PUSH_PHOTO -> {
                started = true
                pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
            MODE_PULL -> {
                started = true
                runAndFinish("Pulling PC clipboard…") { CaltClipboardBridge.pullToPhone(this) }
            }
            else -> finish()
        }
    }

    private fun runAndFinish(busyMsg: String, block: suspend () -> String) {
        CaltCopyWidget.setStatus(this, busyMsg)
        lifecycleScope.launch {
            val result = try {
                withContext(Dispatchers.IO) { block() }
            } catch (e: Exception) {
                "Failed: ${e.message ?: "unknown error"}"
            }
            CaltCopyWidget.setStatus(this@CaltCopyActivity, result)
            Toast.makeText(this@CaltCopyActivity, result, Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    companion object {
        const val EXTRA_MODE = "copy_mode"
        const val MODE_PUSH_CLIP = "push_clip"
        const val MODE_PUSH_PHOTO = "push_photo"
        const val MODE_PULL = "pull"
    }
}
