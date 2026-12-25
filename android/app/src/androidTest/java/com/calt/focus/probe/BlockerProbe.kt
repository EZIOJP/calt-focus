package com.calt.focus.probe

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.widget.TextView
import android.net.Uri
import com.calt.focus.ui.screens.LegSession
import com.calt.focus.ui.screens.VoicePc
import com.calt.focus.MainActivity
import com.calt.focus.system.AppBlocker
import com.calt.focus.system.BlockerDecision
import com.calt.focus.system.UsageBlockerService
import com.calt.focus.ui.BlockOverlayActivity

class SampleActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            text = "CALT • Temporary app for the blocking test"
            gravity = android.view.Gravity.CENTER
        })
    }
}

/** Physical-device smoke test. Uses only the temporary APK, never changes saved rules. */
class BlockerProbe : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
    override fun onStart() {
        val result = Bundle()
        val original = UsageBlockerService.rule
        val testPkg = context.packageName
        val seen = java.util.concurrent.CountDownLatch(1)
        try {
            check(AppBlocker.ready(targetContext)) { "Permission missing" }
            check(AppBlocker.isEnabled(targetContext)) { "Blocker off" }
            check(!AppBlocker.evaluate(targetContext, testPkg).blocked)
            val main = Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivitySync(main)
            val monitor = addMonitor(BlockOverlayActivity::class.java.name, null, false)
            UsageBlockerService.rule = { ctx, pkg ->
                if (pkg == testPkg) seen.countDown()
                original(ctx, pkg)
            }
            targetContext.startActivity(Intent(context, SampleActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            check(seen.await(8, java.util.concurrent.TimeUnit.SECONDS)) { "App transition not observed" }
            check(monitor.waitForActivityWithTimeout(1600) == null) { "Allowed app was blocked" }
            result.putString("allowed", "passed")
            UsageBlockerService.rule = { ctx, pkg ->
                if (pkg == testPkg) BlockerDecision(true, "focus", "CALT test") else original(ctx, pkg)
            }
            val block = monitor.waitForActivityWithTimeout(6000)
            check(block != null && block.intent.getStringExtra(BlockOverlayActivity.EXTRA_TITLE) == "CALT test") {
                "Block screen did not appear"
            }
            result.putString("blocked", "passed")
            UsageBlockerService.rule = original
            result.putBoolean("offlineSpeechService", android.os.Build.VERSION.SDK_INT >= 31 &&
                android.speech.SpeechRecognizer.isOnDeviceRecognitionAvailable(targetContext))
            // Optional USB test fixture. No camera, microphone, or journal data used.
            val fixture = java.io.File(targetContext.cacheDir, "calt-test-pairing")
            if (fixture.exists()) {
                val lines = try { fixture.readLines() } finally { fixture.delete() }
                val voice = VoicePc(Uri.parse(lines[0]))
                val pcm = android.util.Base64.decode(lines[1], android.util.Base64.DEFAULT)
                val draft = voice.transcribe(pcm)
                check(draft.getString("text").contains("book", ignoreCase = true))
                result.putString("pcVoice", "passed")
                val leg = LegSession(Uri.parse(lines[2]), lines[3])
                check(leg.send(ByteArray(76800) { it.toByte() }).startsWith("PC connected"))
                leg.send(ByteArray(0))
                result.putString("phoneFrames", "passed")
            }
        } catch (e: Throwable) {
            result.putString("failure", e.toString())
        } finally {
            UsageBlockerService.rule = original
            finish(if (result.containsKey("failure")) Activity.RESULT_CANCELED else Activity.RESULT_OK, result)
        }
    }
}
