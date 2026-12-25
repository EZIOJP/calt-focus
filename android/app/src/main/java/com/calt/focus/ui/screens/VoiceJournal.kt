package com.calt.focus.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.*
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URL
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection

internal class VoicePc(uri: Uri) {
    private val host = requireNotNull(uri.host)
    private val token = uri.pathSegments[0]
    private val pin = uri.pathSegments[1]
    init {
        require(uri.scheme=="caltvoice" && uri.port==8768 && uri.pathSegments.size==2)
        require(host.matches(Regex("[0-9]{1,3}([.][0-9]{1,3}){3}")))
        require(token.matches(Regex("[a-zA-Z0-9_-]{43}")) && pin.matches(Regex("[0-9a-f]{64}")))
    }
    fun transcribe(bytes: ByteArray): JSONObject {
        val c=URL("https://$host:8768/api/voice/transcribe").openConnection() as HttpsURLConnection
        try {
            c.sslSocketFactory=pinnedHubSockets(pin)
            c.instanceFollowRedirects=false
            c.connectTimeout=4000
            c.readTimeout=80000
            c.requestMethod="POST"
            c.doOutput=true
            c.setRequestProperty("X-Calt-Voice",token)
            c.setRequestProperty("Content-Type","application/octet-stream")
            c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use { it.write(bytes) }
            check(c.responseCode==200)
            return JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        } finally { c.disconnect() }
    }
}

private suspend fun recordVoice(ctx:Context, stop:AtomicBoolean):ByteArray {
    check(ContextCompat.checkSelfPermission(ctx,Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)
    val source=AudioRecord(MediaRecorder.AudioSource.MIC,16000,AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT, maxOf(16000, AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT)))
    try {
        source.startRecording()
        val buf=ByteArray(3200)
        val out=ByteArrayOutputStream()
        while(!stop.get() && out.size()<960000) {
            currentCoroutineContext().ensureActive()
            val n=source.read(buf,0,minOf(buf.size,960000-out.size()))
            check(n>0)
            out.write(buf,0,n)
        }
        return out.toByteArray()
    } finally { source.release() }
}

@Composable
internal fun VoiceJournal(append:(String)->Unit) {
    val ctx=LocalContext.current
    val owner=LocalLifecycleOwner.current
    val scope=rememberCoroutineScope()
    val prefs=remember { ctx.getSharedPreferences("voice_pc",Context.MODE_PRIVATE) }
    var paired by remember { mutableStateOf(prefs.getString("uri",null)) }
    var draft by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("Phone uses offline speech. PC sends up to 30 seconds of audio to your paired computer.") }
    var mode by remember { mutableStateOf("") }
    var requested by remember { mutableStateOf("") }
    var recognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var stop by remember { mutableStateOf(AtomicBoolean(false)) }
    val language=Locale.getDefault().toLanguageTag()
    val offline=Build.VERSION.SDK_INT>=31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)
    fun cancel() {
        job?.cancel()
        recognizer?.destroy()
        recognizer=null
        mode=""
        note="Stopped"
    }
    DisposableEffect(owner) {
        val observer=LifecycleEventObserver { _,event ->
            if(event==Lifecycle.Event.ON_PAUSE && mode.isNotBlank()) cancel()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); cancel() }
    }
    fun start(which:String) {
        if(which=="Phone") {
            if(Build.VERSION.SDK_INT<31 || !offline) {
                note="On-device speech unavailable. Use PC dictation."
                return
            }
            val intent=Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE,language)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE,true)
            runCatching {
                val r=SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
                recognizer=r
                mode="Phone"
                note="Listening on this phone · $language"
                r.setRecognitionListener(object : RecognitionListener {
                    override fun onResults(b:Bundle) {
                        if(recognizer!==r)return
                        draft=b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                        cancel()
                        note=if(draft.isBlank()) "No speech detected" else "Phone · $language"
                    }
                    override fun onError(code:Int) {
                        if(recognizer!==r)return
                        if(code==13 && Build.VERSION.SDK_INT>=33) {
                            runCatching { r.triggerModelDownload(intent) }
                        }
                        cancel()
                        note=if(code==13 || code==12) "Install the offline speech language for $language in Android settings." else "Phone could not recognize speech ($code). Try again."
                    }
                    override fun onBeginningOfSpeech() {}
                    override fun onBufferReceived(b:ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onEvent(t:Int,b:Bundle?) {}
                    override fun onPartialResults(b:Bundle?) {}
                    override fun onReadyForSpeech(b:Bundle?) {}
                    override fun onRmsChanged(v:Float) {}
                })
                r.startListening(intent)
            }.onFailure { cancel(); note="Offline speech unavailable" }
        } else {
            val pc=VoicePc(Uri.parse(paired ?: return))
            val flag=AtomicBoolean(false)
            stop=flag
            mode="PC"
            note="Recording for PC · Stop to send, or cancel"
            job=scope.launch {
                try {
                    val bytes=withContext(Dispatchers.IO){recordVoice(ctx,flag)}
                    if(bytes.size<6400) { note="Recording too short"; return@launch }
                    mode="Sending"
                    note="Transcribing on the PC…"
                    val result=withContext(Dispatchers.IO){pc.transcribe(bytes)}
                    draft=result.optString("text")
                    note=if(draft.isBlank()) "No speech detected" else "PC · "+result.optString("language")
                } catch(e:CancellationException) { throw e }
                catch(e:Exception) { note="Check microphone and Wi-Fi or Tailscale. Pair again if the PC certificate changed." }
                finally { if(isActive) mode="" }
            }
        }
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if(it) start(requested) else note="Allow microphone access to dictate."
    }
    fun request(which:String) {
        requested=which
        if(ContextCompat.checkSelfPermission(ctx,Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED) start(which)
        else permission.launch(Manifest.permission.RECORD_AUDIO)
    }
    Column(Modifier.fillMaxWidth().padding(top=8.dp)) {
        Text(note,style=MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            if(mode.isEmpty()) {
                OutlinedButton(onClick={request("Phone")}) { Text("Phone") }
                if(paired==null) {
                    OutlinedButton(onClick={
                        GmsBarcodeScanning.getClient(ctx).startScan().addOnSuccessListener { code ->
                            val raw=code.rawValue.orEmpty()
                            if(runCatching { VoicePc(Uri.parse(raw)) }.isSuccess) {
                                prefs.edit().putString("uri",raw).apply()
                                paired=raw
                                note="PC paired · Select PC to dictate"
                            } else note="Scan the CALT voice QR from your PC"
                        }.addOnFailureListener { note="Could not scan the PC code" }
                    }) { Text("Pair PC voice") }
                } else {
                    OutlinedButton(onClick={request("PC")}) { Text("PC") }
                    TextButton(onClick={prefs.edit().clear().apply(); paired=null; note="PC removed"}) {Text("Unpair")}
                }
            } else {
                if(mode!="Sending") Button(onClick={ if(mode=="PC")stop.set(true) else recognizer?.stopListening() }) {
                    Text(if(mode=="PC") "Stop & send" else "Stop")
                }
                TextButton(onClick={cancel()}) { Text("Cancel") }
            }
        }
    }
    if(draft.isNotBlank()) AlertDialog(onDismissRequest={draft=""},title={Text("Review dictation")},
        text={OutlinedTextField(value=draft,onValueChange={draft=it},maxLines=8)},
        confirmButton={TextButton(onClick={append(draft);draft=""}) { Text("Add to journal") }},
        dismissButton={TextButton(onClick={draft=""}) { Text("Discard") }})
}
