package com.calt.focus.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import org.json.JSONObject
import java.net.URL
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.*

internal class LegSession(uri: Uri, tailnetHost: String?) {
    private val host = tailnetHost ?: requireNotNull(uri.host)
    private val token = uri.pathSegments[0]
    private val pin = uri.pathSegments[1]
    init {
        require(uri.scheme == "caltlegs" && uri.port == 8768 && uri.pathSegments.size == 2)
        require(host.matches(Regex("[0-9]{1,3}([.][0-9]{1,3}){3}")))
        require(token.matches(Regex("[a-zA-Z0-9_-]{32}")) && pin.matches(Regex("[0-9a-f]{64}")))
    }
    private val endpoint = URL("https://$host:8768/api/bodycare/legs")
    // Only this QR's leaf certificate is trusted. Keep HTTPS hostname verification enabled.
    private val sockets = pinnedHubSockets(pin)

    fun send(bytes: ByteArray): String {
        val c = endpoint.openConnection() as HttpsURLConnection
        try {
            c.sslSocketFactory = sockets
            c.instanceFollowRedirects = false
            c.connectTimeout = 2000
            c.readTimeout = 2200
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("X-Calt-Session",token)
            c.setRequestProperty("Content-Type","application/octet-stream")
            c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use { it.write(bytes) }
            if (c.responseCode == 403) return "Pair again on the PC"
            if (c.responseCode != 200) return "Start the laptop camera in CALT"
            val result = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            return "PC connected · " + when (result.optString("hint")) {
                "sit" -> "Sitting"
                "stand" -> "Standing"
                else -> result.optString("note")
            }
        } finally { c.disconnect() }
    }
}

// Transmit only a 320x240 luma plane. No audio, image files or inference.
private fun luma(image: ImageProxy): ByteArray {
    val y = image.planes[0]
    val data = y.buffer
    val start = data.position()
    val w = image.width
    val h = image.height
    val row = y.rowStride
    val pixel = y.pixelStride
    return ByteArray(320*240) { i ->
        data.get(start + (i/320*h/240)*row + (i%320*w/320)*pixel)
    }
}

@Composable
fun LegCameraCard(hubUrl: String) {
    val ctx = LocalContext.current
    val tailnet = remember(hubUrl) {
        Uri.parse(hubUrl).host?.takeIf { host ->
            val parts = host.split('.').map { it.toIntOrNull() ?: -1 }
            parts.size == 4 && parts[0] == 100 && parts[1] in 64..127 && parts.all { it in 0..255 }
        }
    }
    var useTailnet by remember(tailnet) { mutableStateOf(false) }
    var session by remember { mutableStateOf<LegSession?>(null) }
    var running by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Start the laptop camera and choose Pair phone in Body Care.") }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) running = true else status = "Camera permission is required for this feature."
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Under-desk camera", style = MaterialTheme.typography.titleMedium)
            Text("Keep CALT open. Aim the rear camera sideways at your knees, thighs and feet. Only grayscale frames go to your PC.", style = MaterialTheme.typography.bodySmall)
            val link = session
            if (tailnet != null && !running && link == null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!useTailnet, { useTailnet = false }, { Text("Same Wi-Fi") })
                    FilterChip(useTailnet, { useTailnet = true }, { Text("Tailscale") })
                }
            }
            if (running && link != null) {
                LegStream(link, { status = it }, {
                    running = false
                    session = null
                    status = "Stopped · Pair again to reconnect"
                })
            }
            Text(status, style = MaterialTheme.typography.bodyMedium)
            Button(onClick = {
                if (running) {
                    running = false
                    session = null
                    status = "Stopped"
                } else if (link != null) {
                    if (ContextCompat.checkSelfPermission(ctx,Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
                        running = true
                    else permission.launch(Manifest.permission.CAMERA)
                } else {
                    GmsBarcodeScanning.getClient(ctx).startScan().addOnSuccessListener {
                        session = runCatching {
                            LegSession(Uri.parse(it.rawValue.orEmpty()), tailnet.takeIf { useTailnet })
                        }.getOrNull()
                        status = if (session != null) "Ready · " + (if (useTailnet) "Tailscale" else "Wi-Fi") else "Use the Body Care QR code"
                    }.addOnFailureListener { status = "Could not scan. Check Google Play services and try again." }
                }
            }) { Text(if (running) "Stop camera" else if (link == null) "Scan PC camera QR" else "Start camera") }
        }
    }
}

@Composable
private fun LegStream(session: LegSession, report: (String)->Unit, stop: ()->Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = remember { PreviewView(ctx).apply {
        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        scaleType = PreviewView.ScaleType.FIT_CENTER
        keepScreenOn = true
    } }
    AndroidView(factory = { view }, modifier = Modifier.fillMaxWidth().height(190.dp))
    DisposableEffect(owner,session) {
        val active = AtomicBoolean(true)
        val worker = Executors.newSingleThreadExecutor()
        val main = ContextCompat.getMainExecutor(ctx)
        val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
        val analysis = ImageAnalysis.Builder().setTargetResolution(Size(320,240))
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
        val future = ProcessCameraProvider.getInstance(ctx)
        var camera: ProcessCameraProvider? = null
        var last = 0L
        var failures = 0
        val observer = LifecycleEventObserver { _,event ->
            if (event == Lifecycle.Event.ON_PAUSE) { active.set(false); stop() }
        }
        owner.lifecycle.addObserver(observer)
        analysis.setAnalyzer(worker) { image ->
            val now = SystemClock.elapsedRealtime()
            if (!active.get() || now-last < 250) image.close()
            else {
                last = now
                val result = runCatching {
                    val bytes = try { luma(image) } finally { image.close() }
                    if (active.get()) session.send(bytes) else "Stopped"
                }.getOrElse { "Connection failed · Check Wi-Fi or Tailscale and pair again" }
                failures = if (result.startsWith("PC connected")) 0 else failures + 1
                val end = result == "Pair again on the PC" || failures >= 3
                main.execute {
                    if (active.get()) {
                        if (end) {
                            active.set(false)
                            stop()
                        }
                        report(result)
                    }
                }
            }
        }
        future.addListener({
            if (active.get()) runCatching {
                camera = future.get()
                camera?.bindToLifecycle(owner,CameraSelector.DEFAULT_BACK_CAMERA,preview,analysis)
                report("Camera on · Connecting to PC")
            }.onFailure { stop(); report("Rear camera unavailable") }
        }, main)
        onDispose {
            active.set(false)
            owner.lifecycle.removeObserver(observer)
            analysis.clearAnalyzer()
            camera?.unbind(preview,analysis)
            view.keepScreenOn = false
            worker.execute { runCatching { session.send(ByteArray(0)) } }
            worker.shutdown()
        }
    }
}

internal fun pinnedHubSockets(pin: String) = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf<TrustManager>(object : X509TrustManager {
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) {
                throw CertificateException()
            }
            override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) {
                val cert = chain.firstOrNull() ?: throw CertificateException()
                cert.checkValidity()
                val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
                if (digest.joinToString("") { "%02x".format(it.toInt() and 255) } != pin)
                    throw CertificateException("PC certificate changed")
            }
        }), null)
    }.socketFactory

