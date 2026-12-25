package com.calt.focus.ui.screens

import android.content.Context
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calt.focus.data.CaltHubClient
import com.calt.focus.data.HubConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * PC hub config for neural narration. Set from CaltFocusApp on every recomposition so
 * figures can reach the same edge-tts voice as the desktop without threading params through.
 */
object FigureVoiceHub {
    @Volatile var config: HubConfig? = null
}

/**
 * Narrates one figure step. Prefers the PC neural voice (cached MP3 per line, pausable via
 * MediaPlayer). Falls back to the best installed on-device English voice when the PC is unreachable.
 */
private class FigureNarrator(context: Context) {
    private val appContext = context.applicationContext
    private var engine: TextToSpeech? = null
    private var engineReady = false
    private var player: MediaPlayer? = null
    @Volatile var muted = false

    fun init() {
        engine = TextToSpeech(appContext) { status ->
            if (status != TextToSpeech.SUCCESS) return@TextToSpeech
            val e = engine ?: return@TextToSpeech
            e.language = Locale.US
            e.setPitch(1.0f)
            val best: Voice? = runCatching { e.voices }.getOrNull().orEmpty()
                .filter { it.locale.language == "en" && !it.isNetworkConnectionRequired }
                .maxByOrNull { it.quality }
            if (best != null) e.setVoice(best)
            engineReady = true
        }
    }

    /** Pause: keep the MP3 position (loop resumes it) and silence the on-device voice. */
    fun pauseAudio() {
        player?.let { p -> if (p.isPlaying) p.pause() }
        engine?.stop()
    }

    /** Hard stop: step jump, mute, or leaving the figure. */
    fun stop() {
        player?.let { p ->
            runCatching { p.stop() }
            runCatching { p.release() }
        }
        player = null
        engine?.stop()
    }

    fun release() {
        stop()
        engine?.shutdown()
        engine = null
    }

    suspend fun speakLine(hub: HubConfig?, text: String, cacheDir: File, speed: Float, isPaused: () -> Boolean) {
        if (text.isBlank() || muted) return
        val file = File(cacheDir, "figtts_${text.hashCode()}.mp3")
        if (!file.exists() || file.length() == 0L) {
            val bytes = hub?.let { CaltHubClient.fetchTtsAudio(it, text) }
            if (bytes != null) runCatching { file.writeBytes(bytes) }
        }
        if (file.exists() && file.length() > 0L) playFile(file, speed, isPaused) else speakOnDevice(text, speed)
    }

    private suspend fun playFile(file: File, speed: Float, isPaused: () -> Boolean) {
        val p = MediaPlayer()
        player = p
        var done = false
        try {
            p.setDataSource(file.absolutePath)
            p.setOnCompletionListener { done = true }
            p.prepare()
            runCatching { p.playbackParams = PlaybackParams().setSpeed(speed) }
            p.start()
            while (!done && player === p) {
                if (isPaused()) {
                    if (p.isPlaying) p.pause()
                } else if (!p.isPlaying && !done) {
                    p.start()
                }
                delay(60L)
            }
        } catch (_: Exception) {
            // Corrupt or unplayable cache file: the next run re-fetches it.
            runCatching { file.delete() }
        } finally {
            if (player === p) player = null
            runCatching { p.release() }
        }
    }

    private suspend fun speakOnDevice(text: String, speed: Float) {
        val words = text.split(Regex("\\s+")).count { it.isNotBlank() }
        val estMs = max(1400L, ((words / 2.6) * 1000.0 / speed).toLong())
        val e = engine
        if (e == null || !engineReady) {
            delay(estMs)
            return
        }
        val finished = CompletableDeferred<Unit>()
        e.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { finished.complete(Unit) }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { finished.complete(Unit) }
        })
        e.setSpeechRate(speed * 0.95f)
        e.speak(text, TextToSpeech.QUEUE_FLUSH, null, "fig-${System.nanoTime()}")
        withTimeoutOrNull(estMs + 6000L) { finished.await() }
    }
}

private data class FigStep(
    val say: String,
    val show: List<String>?,
    val set: Map<String, Double>,
    val highlight: String?,
    val hold: Double,
)

private data class FigPoint(val id: String, val at: List<Double>, val label: String)
private data class FigVec3(val id: String, val from: Triple<Double, Double, Double>, val v: Triple<Double, Double, Double>, val label: String)
private data class FigPart(
    val id: String,
    val kind: String,
    val at: Triple<Double, Double, Double>,
    val size: Triple<Double, Double, Double>,
    val r: Double,
    val h: Double,
    val from: Triple<Double, Double, Double>?,
    val to: Triple<Double, Double, Double>?,
    val color: String,
    val label: String,
)

private data class FigSpec(
    val type: String,
    val caption: String,
    val viewX: Pair<Double, Double>,
    val viewY: Pair<Double, Double>,
    val base: List<String>,
    val lineW: Pair<Double, Double>?,
    val lineW0: Double,
    val curvePoly: List<Double>?,
    val curveFn: String?,
    val curveDomain: Pair<Double, Double>,
    val curveTangentAt: Double?,
    val curveAreaFrom: Double?,
    val matrix: List<List<Double>>?,
    val quadA: List<List<Double>>?,
    val quadG: Pair<Double, Double>,
    val quadC: Double,
    val descentStart: Pair<Double, Double>?,
    val descentLr: Double,
    val descentN: Int,
    val vectors: List<FigVec3>,
    val plane3dNormal: Triple<Double, Double, Double>?,
    val plane3dD: Double,
    val parts: List<FigPart>,
    val camYaw: Double,
    val camPitch: Double,
    val points: List<FigPoint>,
    val steps: List<FigStep>,
)

private data class FigFrame(
    val show: Set<String>,
    val highlight: String?,
    val w0: Double,
    val morph: Double,
    val tangentX: Double,
    val areaTo: Double,
    val pathUpto: Double,
    val reveal: Double,
    val explode: Double,
    val camYaw: Double,
    val camPitch: Double,
)

private fun JSONArray.toDoubles(): List<Double> = (0 until length()).map { optDouble(it, 0.0) }
private fun JSONArray.toStrings(): List<String> = (0 until length()).map { optString(it, "") }

private fun parseFigureSpec(raw: String): Result<FigSpec> = runCatching {
    val o = JSONObject(raw)
    val type = o.getString("type")
    val caption = o.optString("caption", "")
    val viewObj = o.optJSONObject("view")
    val vxArr = viewObj?.optJSONArray("x")?.toDoubles() ?: listOf(-10.0, 10.0)
    val vyArr = viewObj?.optJSONArray("y")?.toDoubles() ?: listOf(-10.0, 10.0)
    val base = o.optJSONArray("base")?.toStrings() ?: emptyList()

    val lineObj = o.optJSONObject("line")
    val lineW = lineObj?.optJSONArray("w")?.toDoubles()?.let { it[0] to it[1] }
    val lineW0 = lineObj?.optDouble("w0", 0.0) ?: 0.0

    val curveObj = o.optJSONObject("curve")
    val curvePoly = curveObj?.optJSONArray("poly")?.toDoubles()
    val curveFn = if (curveObj != null && curveObj.has("fn") && !curveObj.isNull("fn")) curveObj.optString("fn") else null
    val domArr = curveObj?.optJSONArray("domain")?.toDoubles() ?: listOf(-5.0, 5.0)
    val tangentAt = if (curveObj != null && curveObj.has("tangent_at") && !curveObj.isNull("tangent_at")) curveObj.optDouble("tangent_at") else null
    val areaFrom = if (curveObj != null && curveObj.has("area_from") && !curveObj.isNull("area_from")) curveObj.optDouble("area_from") else null

    val matArr = o.optJSONArray("matrix")
    val matrix = matArr?.let { a -> (0 until a.length()).map { a.getJSONArray(it).toDoubles() } }

    val quadObj = o.optJSONObject("quad")
    val quadA = quadObj?.optJSONArray("A")?.let { a -> (0 until a.length()).map { a.getJSONArray(it).toDoubles() } }
    val qgArr = quadObj?.optJSONArray("g")?.toDoubles() ?: listOf(0.0, 0.0)
    val quadC = quadObj?.optDouble("c", 0.0) ?: 0.0
    val descObj = quadObj?.optJSONObject("descent")
    val descStart = descObj?.optJSONArray("start")?.toDoubles()?.let { it[0] to it[1] }
    val descLr = descObj?.optDouble("lr", 0.1) ?: 0.1
    val descN = descObj?.optInt("n", 0) ?: 0

    val vecArr = o.optJSONArray("vectors")
    val vectors = if (vecArr != null) {
        (0 until vecArr.length()).map { i ->
            val v = vecArr.getJSONObject(i)
            val f = v.optJSONArray("from")?.toDoubles() ?: listOf(0.0, 0.0, 0.0)
            val d = v.getJSONArray("v").toDoubles()
            FigVec3(
                id = v.getString("id"),
                from = Triple(f[0], f[1], f[2]),
                v = Triple(d[0], d[1], d[2]),
                label = v.optString("label", ""),
            )
        }
    } else emptyList()

    val p3 = o.optJSONObject("plane3d")
    val p3n = p3?.optJSONArray("normal")?.toDoubles()?.let { Triple(it[0], it[1], it[2]) }
    val p3d = p3?.optDouble("d", 0.0) ?: 0.0

    val partsArr = o.optJSONArray("parts")
    val parts = if (partsArr != null) {
        (0 until partsArr.length()).map { i ->
            val p = partsArr.getJSONObject(i)
            val atA = p.optJSONArray("at")?.toDoubles() ?: listOf(0.0, 0.0, 0.0)
            val szA = p.optJSONArray("size")?.toDoubles() ?: listOf(1.0, 1.0, 1.0)
            val frA = p.optJSONArray("from")?.toDoubles()
            val toA = p.optJSONArray("to")?.toDoubles()
            FigPart(
                id = p.getString("id"),
                kind = p.getString("kind"),
                at = Triple(atA[0], atA[1], atA[2]),
                size = Triple(szA[0], szA[1], szA[2]),
                r = p.optDouble("r", 0.6),
                h = p.optDouble("h", 1.2),
                from = frA?.let { Triple(it[0], it[1], it[2]) },
                to = toA?.let { Triple(it[0], it[1], it[2]) },
                color = p.optString("color", ""),
                label = p.optString("label", ""),
            )
        }
    } else emptyList()

    val camObj = o.optJSONObject("camera")
    val camYaw = camObj?.optDouble("yaw", 35.0) ?: 35.0
    val camPitch = camObj?.optDouble("pitch", 25.0) ?: 25.0

    val ptsArr = o.optJSONArray("points")
    val points = if (ptsArr != null) {
        (0 until ptsArr.length()).map { i ->
            val p = ptsArr.getJSONObject(i)
            FigPoint(p.getString("id"), p.getJSONArray("at").toDoubles(), p.optString("label", ""))
        }
    } else emptyList()

    val stepsArr = o.optJSONArray("steps")
    val steps = if (stepsArr != null) {
        (0 until stepsArr.length()).map { i ->
            val s = stepsArr.getJSONObject(i)
            val setObj = s.optJSONObject("set")
            val setMap = mutableMapOf<String, Double>()
            if (setObj != null) {
                val keys = setObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    setMap[k] = setObj.getDouble(k)
                }
            }
            FigStep(
                say = s.optString("say", ""),
                show = s.optJSONArray("show")?.toStrings(),
                set = setMap,
                highlight = if (s.has("highlight") && !s.isNull("highlight")) s.optString("highlight") else null,
                hold = s.optDouble("hold", 0.6),
            )
        }
    } else emptyList()

    FigSpec(
        type = type,
        caption = caption,
        viewX = vxArr[0] to vxArr[1],
        viewY = vyArr[0] to vyArr[1],
        base = base,
        lineW = lineW,
        lineW0 = lineW0,
        curvePoly = curvePoly,
        curveFn = curveFn,
        curveDomain = domArr[0] to domArr[1],
        curveTangentAt = tangentAt,
        curveAreaFrom = areaFrom,
        matrix = matrix,
        quadA = quadA,
        quadG = qgArr[0] to qgArr[1],
        quadC = quadC,
        descentStart = descStart,
        descentLr = descLr,
        descentN = descN,
        vectors = vectors,
        plane3dNormal = p3n,
        plane3dD = p3d,
        parts = parts,
        camYaw = camYaw,
        camPitch = camPitch,
        points = points,
        steps = steps,
    )
}

private fun initialFrame(s: FigSpec): FigFrame {
    val base = s.base.toSet()
    val dom = s.curveDomain
    return FigFrame(
        show = base,
        highlight = null,
        w0 = s.lineW0,
        morph = 0.0,
        tangentX = s.curveTangentAt ?: if ("tangent" in base) (dom.first + dom.second) / 2.0 else dom.first,
        areaTo = if ("area" in base) dom.second else (s.curveAreaFrom ?: dom.first),
        pathUpto = if ("path" in base && s.descentStart != null) (s.descentN + 1).toDouble() else 0.0,
        reveal = when {
            s.type == "scene3d" && "parts" in base -> s.parts.size.toDouble()
            "vectors" in base -> s.vectors.size.toDouble()
            else -> 0.0
        },
        explode = 0.0,
        camYaw = s.camYaw,
        camPitch = s.camPitch,
    )
}

private fun FigFrame.getNum(k: String): Double = when (k) {
    "line.w0" -> w0
    "morph" -> morph
    "tangent_x" -> tangentX
    "area_to" -> areaTo
    "path_upto" -> pathUpto
    "reveal" -> reveal
    "explode" -> explode
    "camera.yaw" -> camYaw
    "camera.pitch" -> camPitch
    else -> 0.0
}

private fun FigFrame.setNum(k: String, v: Double): FigFrame = when (k) {
    "line.w0" -> copy(w0 = v)
    "morph" -> copy(morph = v)
    "tangent_x" -> copy(tangentX = v)
    "area_to" -> copy(areaTo = v)
    "path_upto" -> copy(pathUpto = v)
    "reveal" -> copy(reveal = v)
    "explode" -> copy(explode = v)
    "camera.yaw" -> copy(camYaw = v)
    "camera.pitch" -> copy(camPitch = v)
    else -> this
}

private fun frameBeforeStep(spec: FigSpec, beforeIdx: Int): FigFrame {
    var f = initialFrame(spec)
    for (i in 0 until min(beforeIdx, spec.steps.size)) {
        val st = spec.steps[i]
        f = f.copy(show = st.show?.toSet() ?: f.show, highlight = null)
        st.set.forEach { (k, v) -> f = f.setNum(k, v) }
    }
    return f
}

/** Native Android Compose player for ```figure educational shorts (static poster until Play). */
@Composable
fun FigureShortBlock(code: String, style: ReaderStyle = ReaderStyle()) {
    val parsed = remember(code) { parseFigureSpec(code) }
    val spec = parsed.getOrNull()
    if (spec == null) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(Color(0x22F43F5E), RoundedCornerShape(12.dp))
                .border(1.dp, Color(0x66F43F5E), RoundedCornerShape(12.dp))
                .padding(12.dp),
        ) {
            Text("Invalid figure block", color = Color(0xFFFDA4AF), fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
            Text(parsed.exceptionOrNull()?.message ?: "Invalid JSON", color = Color(0xFFFDA4AF), fontFamily = FontFamily.Monospace, fontSize = 11.sp)
        }
        return
    }

    val context = LocalContext.current
    val narrator = remember(context) { FigureNarrator(context).also { it.init() } }
    DisposableEffect(narrator) {
        onDispose { narrator.release() }
    }

    var frame by remember(spec) { mutableStateOf(initialFrame(spec)) }
    var status by remember(spec) { mutableStateOf("idle") } // idle | playing | paused | done
    var stepIdx by remember(spec) { mutableIntStateOf(-1) }
    var muted by remember { mutableStateOf(false) }
    LaunchedEffect(muted) {
        narrator.muted = muted
        if (muted) narrator.stop()
    }
    var speed by remember { mutableFloatStateOf(1f) }
    var runTrigger by remember(spec) { mutableIntStateOf(0) }
    var startFromIdx by remember(spec) { mutableIntStateOf(0) }

    // Interactive camera / viewport state (drag to orbit 3D or pan 2D, pinch to zoom, double-tap to reset)
    var zoom by remember(spec) { mutableFloatStateOf(1f) }
    var panX by remember(spec) { mutableFloatStateOf(0f) }
    var panY by remember(spec) { mutableFloatStateOf(0f) }
    var yawOffset by remember(spec) { mutableStateOf(0.0) }
    var pitchOffset by remember(spec) { mutableStateOf(0.0) }
    val is3d = spec.type == "vectors3d" || spec.type == "scene3d"
    val isTransformed = zoom != 1f || panX != 0f || panY != 0f || yawOffset != 0.0 || pitchOffset != 0.0
    fun resetView() {
        zoom = 1f
        panX = 0f
        panY = 0f
        yawOffset = 0.0
        pitchOffset = 0.0
    }

    LaunchedEffect(runTrigger) {
        if (runTrigger == 0) return@LaunchedEffect
        status = "playing"
        var cur = frameBeforeStep(spec, startFromIdx)
        frame = cur
        for (k in startFromIdx until spec.steps.size) {
            val st = spec.steps[k]
            stepIdx = k
            cur = cur.copy(show = st.show?.toSet() ?: cur.show, highlight = st.highlight)
            frame = cur

            // Narration runs alongside the tween; the step waits for both, then holds.
            val narration = launch {
                narrator.speakLine(FigureVoiceHub.config, st.say, context.cacheDir, speed) { status == "paused" }
            }

            // Tween numeric targets (~900ms / speed)
            val fromVals = st.set.keys.associateWith { cur.getNum(it) }
            val tweenMs = (900.0 / speed).toLong().coerceAtLeast(100L)
            val tick = 32L
            var elapsed = 0L
            if (st.set.isNotEmpty()) {
                while (elapsed < tweenMs) {
                    while (status == "paused") delay(80L)
                    val t = min(1.0, elapsed.toDouble() / tweenMs)
                    val ease = if (t < 0.5) 2 * t * t else 1 - (2 * (1 - t)) * (2 * (1 - t)) / 2
                    var next = cur
                    st.set.forEach { (key, target) ->
                        val f0 = fromVals[key] ?: 0.0
                        next = next.setNum(key, f0 + (target - f0) * ease)
                    }
                    cur = next
                    frame = cur
                    delay(tick)
                    elapsed += tick
                }
                var fin = cur
                st.set.forEach { (key, target) -> fin = fin.setNum(key, target) }
                cur = fin
                frame = cur
            }

            // Wait for narration to finish, then hold on the final frame
            narration.join()
            val remaining = ((st.hold * 1000.0) / speed).toLong()
            var waited = 0L
            while (waited < remaining) {
                while (status == "paused") delay(80L)
                delay(50L)
                waited += 50L
            }
        }
        frame = frame.copy(highlight = null)
        status = "done"
    }

    val hasSteps = spec.steps.isNotEmpty()
    val currentSay = if (stepIdx in spec.steps.indices && status != "idle") spec.steps[stepIdx].say else ""

    Column(
        Modifier
            .fillMaxWidth()
            .background(style.codeBg, RoundedCornerShape(14.dp))
            .border(1.dp, style.borderBase, RoundedCornerShape(14.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(560f / 360f)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF0B1526))
                .pointerInput(spec) {
                    detectTransformGestures { _, pan, zoomChange, _ ->
                        zoom = (zoom * zoomChange).coerceIn(0.6f, 4.0f)
                        if (is3d) {
                            yawOffset += pan.x * 0.45
                            pitchOffset = (pitchOffset + pan.y * 0.35).coerceIn(-80.0, 80.0)
                        } else {
                            panX = (panX + pan.x).coerceIn(-320f * zoom, 320f * zoom)
                            panY = (panY + pan.y).coerceIn(-220f * zoom, 220f * zoom)
                        }
                    }
                }
                .pointerInput(spec) {
                    detectTapGestures(onDoubleTap = { resetView() })
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val drawFrame = if (is3d) {
                    frame.copy(
                        camYaw = frame.camYaw + yawOffset,
                        camPitch = (frame.camPitch + pitchOffset).coerceIn(-80.0, 80.0),
                    )
                } else frame
                withTransform({
                    if (!is3d) translate(panX, panY)
                    scale(zoom, zoom, pivot = center)
                }) {
                    drawFigure(spec, drawFrame)
                }
            }
            val readout = when (spec.type) {
                "plane2d" -> "w0 = %.2f".format(frame.w0)
                "plot1d" -> "x = %.2f".format(frame.tangentX)
                "transform2d" -> "morph = ${(frame.morph * 100).toInt()}%"
                "contour2d" -> "step ${frame.pathUpto.toInt()}"
                "scene3d" -> if (frame.explode > 0.02) "explode ${(frame.explode * 100).toInt()}% · ${(frame.camYaw + yawOffset).toInt()}°" else "yaw ${(frame.camYaw + yawOffset).toInt()}°"
                "vectors3d" -> "yaw ${(frame.camYaw + yawOffset).toInt()}°"
                else -> ""
            }
            Row(
                Modifier.align(Alignment.TopEnd).padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (readout.isNotEmpty()) {
                    Text(
                        readout,
                        color = Color(0xDDE2E8F0),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0x8C000000))
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
                if (isTransformed) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xCC0F172A))
                            .border(1.dp, Color(0x5594A3B8), RoundedCornerShape(6.dp))
                            .clickable { resetView() }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text("Reset", color = Color(0xFFE2E8F0), fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            if (status == "idle") {
                Text(
                    if (is3d) "Drag to orbit · Pinch to zoom" else "Drag to pan · Pinch to zoom",
                    color = Color(0x8894A3B8),
                    fontSize = 9.sp,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            if (hasSteps && status != "idle") {
                // Step chip + subtitle + progress, all on the figure so the card reads like a short.
                if (stepIdx >= 0) {
                    Text(
                        "Step ${stepIdx + 1}/${spec.steps.size}",
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0x8C000000))
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(Color.White.copy(alpha = 0.12f)),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(((stepIdx + 1).coerceAtLeast(1)).toFloat() / spec.steps.size.coerceAtLeast(1))
                            .fillMaxHeight()
                            .background(Color(0xFFF97316)),
                    )
                }
            }
            if (hasSteps && status == "idle") {
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFF97316))
                        .clickable {
                            startFromIdx = 0
                            runTrigger++
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("▶", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (hasSteps && status != "idle") {
            // Narration subtitle sits directly below the figure, not on top of it.
            Text(
                currentSay,
                color = style.textColor,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                lineHeight = 18.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            )
        }

        if (hasSteps) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val primaryText = when (status) {
                    "playing" -> "Pause"
                    "paused" -> "Resume"
                    "done" -> "Replay"
                    else -> "Play"
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.dp, style.borderBase, RoundedCornerShape(8.dp))
                        .clickable {
                            when (status) {
                                "playing" -> {
                                    narrator.pauseAudio()
                                    status = "paused"
                                }
                                "paused" -> status = "playing"
                                else -> {
                                    startFromIdx = 0
                                    runTrigger++
                                }
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(primaryText, color = style.textColor, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.dp, style.borderBase, RoundedCornerShape(8.dp))
                        .clickable {
                            muted = !muted
                        }
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                ) {
                    Text(if (muted) "Muted" else "Audio", color = style.mutedColor, fontSize = 11.sp)
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.dp, style.borderBase, RoundedCornerShape(8.dp))
                        .clickable { speed = if (speed == 1f) 1.25f else 1f }
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                ) {
                    Text("${if (speed == 1f) "1" else "1.25"}x", color = style.mutedColor, fontSize = 11.sp)
                }
                Spacer(Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    spec.steps.indices.forEach { i ->
                        Box(
                            Modifier
                                .width(20.dp)
                                .height(7.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        i == stepIdx -> Color(0xFFF97316)
                                        i < stepIdx -> Color(0xAAF97316)
                                        else -> Color(0x4494A3B8)
                                    },
                                )
                                .clickable {
                                    narrator.stop()
                                    startFromIdx = i
                                    runTrigger++
                                },
                        )
                    }
                }
            }
        }
        if (spec.caption.isNotBlank()) {
            Text(spec.caption, color = style.mutedColor, fontSize = 11.sp)
        }
    }
}

private fun DrawScope.drawFigure(spec: FigSpec, frame: FigFrame) {
    val pad = 32f
    val w = size.width
    val h = size.height
    val (x0, x1) = spec.viewX
    val (y0, y1) = spec.viewY
    fun sx(x: Double) = (pad + ((x - x0) / (x1 - x0)) * (w - 2 * pad)).toFloat()
    fun sy(y: Double) = (h - pad - ((y - y0) / (y1 - y0)) * (h - 2 * pad)).toFloat()

    if (spec.type != "vectors3d" && spec.type != "scene3d") {
        // 2D grid + axes
        for (i in 0..4) {
            val f = i / 4f
            val gx = pad + f * (w - 2 * pad)
            val gy = pad + f * (h - 2 * pad)
            drawLine(Color(0x1AE2E8F0), Offset(gx, pad), Offset(gx, h - pad), 1f)
            drawLine(Color(0x1AE2E8F0), Offset(pad, gy), Offset(w - pad, gy), 1f)
        }
        if (x0 <= 0 && x1 >= 0) drawLine(Color(0x55E2E8F0), Offset(sx(0.0), pad), Offset(sx(0.0), h - pad), 1.5f)
        if (y0 <= 0 && y1 >= 0) drawLine(Color(0x55E2E8F0), Offset(pad, sy(0.0)), Offset(w - pad, sy(0.0)), 1.5f)
    }

    when (spec.type) {
        "plane2d" -> {
            val (w1, w2) = spec.lineW ?: return
            val w0 = frame.w0
            val a = if (abs(w2) > 1e-9) x0 to -(w1 * x0 + w0) / w2 else (-w0 / w1) to y0
            val b = if (abs(w2) > 1e-9) x1 to -(w1 * x1 + w0) / w2 else (-w0 / w1) to y1
            if ("halfspaces" in frame.show && abs(w2) > 1e-9) {
                val posPath = Path().apply {
                    moveTo(sx(a.first), sy(a.second))
                    lineTo(sx(b.first), sy(b.second))
                    val py = if (w2 > 0) y1 else y0
                    lineTo(sx(x1), sy(py))
                    lineTo(sx(x0), sy(py))
                    close()
                }
                drawPath(posPath, Color(0x2210B981))
            }
            if ("line" in frame.show) {
                drawLine(Color(0xFF38BDF8), Offset(sx(a.first), sy(a.second)), Offset(sx(b.first), sy(b.second)), 3f)
            }
            if ("points" in frame.show) {
                val normSq = w1 * w1 + w2 * w2
                spec.points.forEach { p ->
                    val px = p.at[0]; val py = p.at[1]
                    val hi = frame.highlight == p.id
                    if ("foot" in frame.show && normSq > 1e-9) {
                        val sc = w1 * px + w2 * py + w0
                        val fx = px - (sc / normSq) * w1
                        val fy = py - (sc / normSq) * w2
                        drawLine(
                            Color(0xFFF59E0B),
                            Offset(sx(px), sy(py)),
                            Offset(sx(fx), sy(fy)),
                            2f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
                        )
                        drawCircle(Color(0xFFF59E0B), 5f, Offset(sx(fx), sy(fy)))
                    }
                    if (hi) drawCircle(Color(0x4434D399), 16f, Offset(sx(px), sy(py)))
                    drawCircle(Color(0xFF34D399), if (hi) 9f else 7f, Offset(sx(px), sy(py)))
                }
            }
        }

        "plot1d" -> {
            fun evalC(x: Double): Double {
                spec.curvePoly?.let { poly ->
                    var acc = 0.0
                    for (k in poly.lastIndex downTo 0) acc = acc * x + poly[k]
                    return acc
                }
                return when (spec.curveFn) {
                    "sin" -> sin(x)
                    "cos" -> cos(x)
                    "exp" -> exp(x)
                    "abs" -> abs(x)
                    else -> 0.0
                }
            }
            val (d0, d1) = spec.curveDomain
            val n = 120
            if ("curve" in frame.show) {
                val path = Path()
                for (i in 0..n) {
                    val x = d0 + (d1 - d0) * i / n
                    val pt = Offset(sx(x), sy(evalC(x)))
                    if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
                }
                drawPath(path, Color(0xFF38BDF8), style = Stroke(width = 3f))
            }
            if ("area" in frame.show) {
                val af = spec.curveAreaFrom ?: d0
                val at = frame.areaTo.coerceIn(d0, d1)
                val lo = min(af, at); val hi = max(af, at)
                if (hi > lo) {
                    val area = Path().apply {
                        moveTo(sx(lo), sy(0.0))
                        for (i in 0..40) {
                            val x = lo + (hi - lo) * i / 40.0
                            lineTo(sx(x), sy(evalC(x)))
                        }
                        lineTo(sx(hi), sy(0.0))
                        close()
                    }
                    drawPath(area, Color(0x4034D399))
                }
            }
            if ("tangent" in frame.show) {
                val tx = frame.tangentX
                val ty = evalC(tx)
                val slope = (evalC(tx + 1e-4) - evalC(tx - 1e-4)) / 2e-4
                val span = (x1 - x0) * 0.45
                drawLine(Color(0xFFF59E0B), Offset(sx(tx - span), sy(ty - slope * span)), Offset(sx(tx + span), sy(ty + slope * span)), 2.5f)
                drawCircle(Color(0xFFF59E0B), 6f, Offset(sx(tx), sy(ty)))
            }
        }

        "transform2d" -> {
            val a = spec.matrix ?: return
            val t = frame.morph
            val m00 = 1 + t * (a[0][0] - 1); val m01 = t * a[0][1]
            val m10 = t * a[1][0]; val m11 = 1 + t * (a[1][1] - 1)
            fun ap(x: Double, y: Double) = Offset(sx(m00 * x + m01 * y), sy(m10 * x + m11 * y))
            if ("grid" in frame.show) {
                for (k in -4..4) {
                    drawLine(Color(0x4094A3B8), ap(k.toDouble(), -8.0), ap(k.toDouble(), 8.0), 1.5f)
                    drawLine(Color(0x4094A3B8), ap(-8.0, k.toDouble()), ap(8.0, k.toDouble()), 1.5f)
                }
            }
            if ("shape" in frame.show) {
                val sq = Path().apply {
                    val p0 = ap(0.0, 0.0); moveTo(p0.x, p0.y)
                    val p1 = ap(1.0, 0.0); lineTo(p1.x, p1.y)
                    val p2 = ap(1.0, 1.0); lineTo(p2.x, p2.y)
                    val p3 = ap(0.0, 1.0); lineTo(p3.x, p3.y)
                    close()
                }
                drawPath(sq, Color(0x3834D399))
                drawPath(sq, Color(0xFF34D399), style = Stroke(2f))
            }
            if ("basis" in frame.show) {
                drawLine(Color(0xFFF59E0B), ap(0.0, 0.0), ap(1.0, 0.0), 3.5f, cap = StrokeCap.Round)
                drawLine(Color(0xFFF472B6), ap(0.0, 0.0), ap(0.0, 1.0), 3.5f, cap = StrokeCap.Round)
            }
        }

        "contour2d" -> {
            val a = spec.quadA ?: return
            val (g0, g1) = spec.quadG
            fun f(x: Double, y: Double) = a[0][0] * x * x + (a[0][1] + a[1][0]) * x * y + a[1][1] * y * y + g0 * x + g1 * y + spec.quadC
            if ("contours" in frame.show) {
                val n = 24
                val vals = DoubleArray(n * n)
                var lo = Double.POSITIVE_INFINITY; var hi = Double.NEGATIVE_INFINITY
                for (j in 0 until n) for (i in 0 until n) {
                    val v = f(x0 + (i + 0.5) / n * (x1 - x0), y0 + (j + 0.5) / n * (y1 - y0))
                    vals[j * n + i] = v
                    if (v < lo) lo = v; if (v > hi) hi = v
                }
                val span = (hi - lo).takeIf { it > 1e-9 } ?: 1.0
                val cw = (w - 2 * pad) / n; val ch = (h - 2 * pad) / n
                for (j in 0 until n) for (i in 0 until n) {
                    val u = ((vals[j * n + i] - lo) / span).toFloat().coerceIn(0f, 1f)
                    val col = Color(
                        red = (0.12f + 0.85f * u).coerceIn(0f, 1f),
                        green = (0.11f + 0.72f * u).coerceIn(0f, 1f),
                        blue = (0.35f + 0.45f * (1f - abs(u - 0.5f) * 2f)).coerceIn(0f, 1f),
                        alpha = 0.88f,
                    )
                    drawRect(col, Offset(pad + i * cw, pad + (n - 1 - j) * ch), Size(cw + 1f, ch + 1f))
                }
            }
            val start = spec.descentStart
            if ("path" in frame.show && start != null) {
                val pts = mutableListOf(start)
                var (x, y) = start
                for (s in 0 until spec.descentN) {
                    val gx = 2 * a[0][0] * x + (a[0][1] + a[1][0]) * y + g0
                    val gy = (a[0][1] + a[1][0]) * x + 2 * a[1][1] * y + g1
                    x -= spec.descentLr * gx; y -= spec.descentLr * gy
                    pts += x to y
                }
                val upto = frame.pathUpto.toInt().coerceIn(0, pts.size)
                for (i in 1 until upto) {
                    drawLine(Color.White, Offset(sx(pts[i - 1].first), sy(pts[i - 1].second)), Offset(sx(pts[i].first), sy(pts[i].second)), 2.5f)
                }
                for (i in 0 until upto) {
                    drawCircle(if (i == upto - 1) Color(0xFFF59E0B) else Color.White, 4.5f, Offset(sx(pts[i].first), sy(pts[i].second)))
                }
            }
        }

        "vectors3d" -> {
            val yaw = Math.toRadians(frame.camYaw)
            val pitch = Math.toRadians(frame.camPitch)
            val r = maxOf(abs(x0), abs(x1), abs(y0), abs(y1), 1.0)
            val scale = (min(w, h) / 2f - pad) / r
            fun proj(px: Double, py: Double, pz: Double): Offset {
                val x1p = px * cos(yaw) - py * sin(yaw)
                val y1p = px * sin(yaw) + py * cos(yaw)
                return Offset((w / 2f + scale * x1p).toFloat(), (h / 2f - scale * (pz * cos(pitch) + y1p * sin(pitch))).toFloat())
            }
            val orig = proj(0.0, 0.0, 0.0)
            if ("plane" in frame.show && spec.plane3dNormal != null) {
                val (nx, ny, nz) = spec.plane3dNormal
                val nlen = hypot(hypot(nx, ny), nz).takeIf { it > 1e-9 } ?: 1.0
                val ux = nx / nlen; val uy = ny / nlen; val uz = nz / nlen
                val p0x = (-spec.plane3dD / nlen) * ux; val p0y = (-spec.plane3dD / nlen) * uy; val p0z = (-spec.plane3dD / nlen) * uz
                val (rx, ry, rz) = if (abs(uz) < 0.9) Triple(0.0, 0.0, 1.0) else Triple(1.0, 0.0, 0.0)
                val b1x = uy * rz - uz * ry; val b1y = uz * rx - ux * rz; val b1z = ux * ry - uy * rx
                val b1l = hypot(hypot(b1x, b1y), b1z).takeIf { it > 1e-9 } ?: 1.0
                val bx = b1x / b1l; val by = b1y / b1l; val bz = b1z / b1l
                val cx = uy * bz - uz * by; val cy = uz * bx - ux * bz; val cz = ux * by - uy * bx
                val s = r * 0.85
                val corners = listOf(-s to -s, s to -s, s to s, -s to s).map { (u, v) ->
                    proj(p0x + u * bx + v * cx, p0y + u * by + v * cy, p0z + u * bz + v * cz)
                }
                val path = Path().apply {
                    moveTo(corners[0].x, corners[0].y)
                    corners.drop(1).forEach { lineTo(it.x, it.y) }
                    close()
                }
                drawPath(path, Color(0x2438BDF8))
                drawPath(path, Color(0x7338BDF8), style = Stroke(1.5f))
            }
            if ("axes" in frame.show) {
                drawLine(Color(0x55E2E8F0), orig, proj(r, 0.0, 0.0), 1.5f)
                drawLine(Color(0x55E2E8F0), orig, proj(0.0, r, 0.0), 1.5f)
                drawLine(Color(0x55E2E8F0), orig, proj(0.0, 0.0, r), 1.5f)
            }
            val colors = listOf(Color(0xFF38BDF8), Color(0xFFF59E0B), Color(0xFF34D399), Color(0xFFF472B6))
            spec.vectors.forEachIndexed { idx, v ->
                val frac = (frame.reveal - idx).coerceIn(0.0, 1.0)
                if (frac <= 0.0) return@forEachIndexed
                val tx = v.from.first + frac * v.v.first
                val ty = v.from.second + frac * v.v.second
                val tz = v.from.third + frac * v.v.third
                val a = proj(v.from.first, v.from.second, v.from.third)
                val b = proj(tx, ty, tz)
                val col = colors[idx % colors.size]
                if ("proj" in frame.show) {
                    val fa = proj(v.from.first, v.from.second, 0.0)
                    val fb = proj(tx, ty, 0.0)
                    drawLine(col.copy(alpha = 0.45f), fa, fb, 2f)
                    drawLine(col.copy(alpha = 0.55f), b, fb, 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
                }
                if ("vectors" in frame.show) {
                    val hi = frame.highlight == v.id
                    drawLine(col, a, b, if (hi) 6f else 3.5f, cap = StrokeCap.Round)
                    if (frac >= 1.0) drawCircle(col, if (hi) 7f else 5f, b)
                }
            }
            if ("cross" in frame.show && spec.vectors.size >= 2) {
                val u = spec.vectors[0].v; val wv = spec.vectors[1].v
                val cx = u.second * wv.third - u.third * wv.second
                val cy = u.third * wv.first - u.first * wv.third
                val cz = u.first * wv.second - u.second * wv.first
                val mag = hypot(hypot(cx, cy), cz)
                if (mag > 1e-9) {
                    val len = r / 2.0 / mag
                    drawLine(
                        Color.White,
                        orig,
                        proj(cx * len, cy * len, cz * len),
                        3f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
                    )
                }
            }
        }
        "scene3d" -> {
            val yaw = Math.toRadians(frame.camYaw)
            val pitch = Math.toRadians(frame.camPitch)
            val cy = cos(yaw); val sy = sin(yaw); val cp = cos(pitch); val sp = sin(pitch)
            val span = max(max(x1 - x0, y1 - y0), 4.0)
            val sc = (min(w, h) / (span * 1.15)).toFloat()
            val cx0 = w / 2f; val cy0 = h / 2f + 10f

            data class P3(val x: Float, val y: Float, val depth: Double)
            fun proj(px: Double, py: Double, pz: Double): P3 {
                val rx = px * cy - py * sy
                val ry = px * sy + py * cy
                val sx = cx0 + (rx * sc).toFloat()
                val syS = cy0 - ((pz * cp - ry * sp) * sc).toFloat()
                val d = ry * cp + pz * sp
                return P3(sx, syS, d)
            }
            fun expPt(t: Triple<Double, Double, Double>): Triple<Double, Double, Double> {
                val k = 1.0 + frame.explode * 0.65
                return Triple(t.first * k, t.second * k, t.third * k)
            }
            fun parseHex(hex: String, fallback: Color): Color {
                val clean = hex.trim().removePrefix("#")
                return if (clean.length == 6) {
                    runCatching { Color(0xFF000000L or clean.toLong(16)) }.getOrDefault(fallback)
                } else fallback
            }
            fun shade(c: Color, f: Float) = Color(
                red = (c.red * f).coerceIn(0f, 1f),
                green = (c.green * f).coerceIn(0f, 1f),
                blue = (c.blue * f).coerceIn(0f, 1f),
                alpha = c.alpha,
            )

            if ("grid" in frame.show) {
                val g = min(4, (span / 2.0).toInt().coerceAtLeast(2))
                for (i in -g..g) {
                    val a1 = proj(i.toDouble(), -g.toDouble(), -1.2); val b1 = proj(i.toDouble(), g.toDouble(), -1.2)
                    val a2 = proj(-g.toDouble(), i.toDouble(), -1.2); val b2 = proj(g.toDouble(), i.toDouble(), -1.2)
                    drawLine(Color(0x18FFFFFF), Offset(a1.x, a1.y), Offset(b1.x, b1.y), 1f)
                    drawLine(Color(0x18FFFFFF), Offset(a2.x, a2.y), Offset(b2.x, b2.y), 1f)
                }
            }

            val palette = listOf(Color(0xFF38BDF8), Color(0xFFF59E0B), Color(0xFF34D399), Color(0xFFF472B6), Color(0xFFA78BFA))
            val revealed = if ("parts" in frame.show) {
                val r = if (frame.reveal <= 0.0) spec.parts.size else frame.reveal.toInt()
                r.coerceIn(0, spec.parts.size)
            } else 0
            val hasHi = !frame.highlight.isNullOrBlank()

            val ordered = spec.parts.take(revealed).mapIndexed { idx, part ->
                val base = parseHex(part.color, palette[idx % palette.size])
                val ctr = if (part.kind == "arrow" && part.from != null && part.to != null) {
                    Triple((part.from.first + part.to.first) / 2, (part.from.second + part.to.second) / 2, (part.from.third + part.to.third) / 2)
                } else part.at
                val pc = proj(expPt(ctr).first, expPt(ctr).second, expPt(ctr).third)
                Triple(part, base, pc)
            }.sortedByDescending { it.third.depth }

            ordered.forEach { (part, baseColor, pc) ->
                if (part.kind == "arrow" && "arrows" !in frame.show) return@forEach
                val isHi = frame.highlight == part.id
                val alpha = if (hasHi && !isHi) 0.35f else 0.95f
                val c = expPt(part.at)
                val col = baseColor.copy(alpha = alpha)
                val strokeCol = if (isHi) Color.White else shade(col, 0.55f)
                val sw = if (isHi) 3.5f else 1.5f

                when (part.kind) {
                    "box" -> {
                        val hx = part.size.first / 2; val hy = part.size.second / 2; val hz = part.size.third / 2
                        val pts = listOf(
                            proj(c.first - hx, c.second - hy, c.third - hz),
                            proj(c.first + hx, c.second - hy, c.third - hz),
                            proj(c.first + hx, c.second + hy, c.third - hz),
                            proj(c.first - hx, c.second + hy, c.third - hz),
                            proj(c.first - hx, c.second - hy, c.third + hz),
                            proj(c.first + hx, c.second - hy, c.third + hz),
                            proj(c.first + hx, c.second + hy, c.third + hz),
                            proj(c.first - hx, c.second + hy, c.third + hz),
                        )
                        val faces = listOf(
                            listOf(4, 5, 6, 7) to 1.22f,
                            listOf(0, 1, 2, 3) to 0.65f,
                            listOf(0, 1, 5, 4) to 0.95f,
                            listOf(2, 3, 7, 6) to 0.78f,
                            listOf(1, 2, 6, 5) to 0.85f,
                            listOf(3, 0, 4, 7) to 1.05f,
                        ).sortedByDescending { (idxList, _) -> idxList.sumOf { pts[it].depth } / 4.0 }.drop(3)
                        faces.forEach { (idxList, sh) ->
                            val path = Path().apply {
                                moveTo(pts[idxList[0]].x, pts[idxList[0]].y)
                                for (k in 1 until idxList.size) lineTo(pts[idxList[k]].x, pts[idxList[k]].y)
                                close()
                            }
                            drawPath(path, shade(col, sh))
                            drawPath(path, strokeCol, style = Stroke(sw))
                        }
                    }
                    "sphere" -> {
                        val rPx = (part.r * sc).toFloat()
                        drawCircle(col, rPx, Offset(pc.x, pc.y))
                        drawCircle(Color.White.copy(alpha = 0.25f * alpha), rPx * 0.35f, Offset(pc.x - rPx * 0.28f, pc.y - rPx * 0.28f))
                        drawCircle(strokeCol, rPx, Offset(pc.x, pc.y), style = Stroke(sw))
                    }
                    "cylinder" -> {
                        val topC = proj(c.first, c.second, c.third + part.h / 2)
                        val botC = proj(c.first, c.second, c.third - part.h / 2)
                        val rx = (part.r * sc).toFloat()
                        val ry = max(4f, rx * abs(sin(pitch)).toFloat() * 0.85f)
                        drawOval(shade(col, 0.72f), Offset(botC.x - rx, botC.y - ry), Size(rx * 2, ry * 2))
                        drawRect(shade(col, 0.9f), Offset(min(topC.x, botC.x) - rx, min(topC.y, botC.y)), Size(rx * 2, abs(botC.y - topC.y)))
                        drawOval(shade(col, 1.22f), Offset(topC.x - rx, topC.y - ry), Size(rx * 2, ry * 2))
                        drawOval(strokeCol, Offset(topC.x - rx, topC.y - ry), Size(rx * 2, ry * 2), style = Stroke(sw))
                    }
                    "ring" -> {
                        val path = Path()
                        for (i in 0..32) {
                            val ang = (i / 32.0) * 2.0 * Math.PI
                            val q = proj(c.first + cos(ang) * part.r, c.second + sin(ang) * part.r, c.third)
                            if (i == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y)
                        }
                        drawPath(path, if (isHi) Color.White else col, style = Stroke(if (isHi) 5f else 3f))
                    }
                    "arrow" -> if (part.from != null && part.to != null) {
                        val ef = expPt(part.from); val et = expPt(part.to)
                        val a = proj(ef.first, ef.second, ef.third)
                        val b = proj(et.first, et.second, et.third)
                        val cArr = if (isHi) Color.White else col
                        drawLine(cArr, Offset(a.x, a.y), Offset(b.x, b.y), if (isHi) 5f else 3.5f, cap = StrokeCap.Round)
                        drawCircle(cArr, if (isHi) 6f else 4.5f, Offset(b.x, b.y))
                    }
                }
            }

            // Floating pill labels drawn last on top so every 3D part is clearly named
            if ("labels" in frame.show) {
                val textPaint = android.graphics.Paint().apply {
                    isAntiAlias = true
                    textAlign = android.graphics.Paint.Align.CENTER
                    textSize = 26f
                    isFakeBoldText = true
                }
                val bgPaint = android.graphics.Paint().apply {
                    isAntiAlias = true
                    style = android.graphics.Paint.Style.FILL
                    color = android.graphics.Color.argb(215, 11, 21, 38)
                }
                val borderPaint = android.graphics.Paint().apply {
                    isAntiAlias = true
                    style = android.graphics.Paint.Style.STROKE
                    strokeWidth = 2f
                }
                val nc = drawContext.canvas.nativeCanvas
                ordered.forEach { (part, baseColor, pc) ->
                    if (part.label.isBlank()) return@forEach
                    if (part.kind == "arrow" && "arrows" !in frame.show) return@forEach
                    val isHi = frame.highlight == part.id
                    val alphaInt = if (hasHi && !isHi) 95 else 255
                    val lblColor = if (isHi) Color.White else baseColor
                    textPaint.color = lblColor.copy(alpha = alphaInt / 255f).toArgb()
                    borderPaint.color = lblColor.copy(alpha = alphaInt / 255f).toArgb()
                    bgPaint.alpha = if (hasHi && !isHi) 110 else 215
                    val tw = textPaint.measureText(part.label)
                    val padH = 12f
                    val boxH = 34f
                    val topY = (pc.y - 54f).coerceIn(8f, h - boxH - 8f)
                    val cxLbl = pc.x.coerceIn(tw / 2f + padH + 6f, w - tw / 2f - padH - 6f)
                    val rect = android.graphics.RectF(cxLbl - tw / 2f - padH, topY, cxLbl + tw / 2f + padH, topY + boxH)
                    nc.drawRoundRect(rect, 8f, 8f, bgPaint)
                    nc.drawRoundRect(rect, 8f, 8f, borderPaint)
                    nc.drawText(part.label, cxLbl, topY + 24f, textPaint)
                }
            }
        }
    }
}
