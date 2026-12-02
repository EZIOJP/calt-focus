package com.calt.focus.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

var InkBg by mutableStateOf(Color(0xFF000000))
var SurfaceCard by mutableStateOf(Color(0xFF111111))
var SurfaceElevated by mutableStateOf(Color(0xFF1A1A1A))
var PaperNote by mutableStateOf(Color(0xFFF2F2F0))
var PaperInk by mutableStateOf(Color(0xFF1C1B19))
var LimeAccent by mutableStateOf(Color(0xFF8FD6CC))
var EmberAccent by mutableStateOf(Color(0xFFC47B3A))
var SkyAccent by mutableStateOf(Color(0xFF8FD6CC))
var WarmSand by mutableStateOf(Color(0xFFC47B3A))
var MutedText by mutableStateOf(Color(0xFF8E8E8A))
var FocusTeal by mutableStateOf(Color(0xFF0D7A70))
var FocusLine by mutableStateOf(Color(0x14FFFFFF))

fun publishCaltTokens(tokens: CaltTokens) {
    InkBg = tokens.background
    SurfaceCard = tokens.card
    SurfaceElevated = tokens.muted
    PaperNote = tokens.foreground
    PaperInk = tokens.background
    LimeAccent = tokens.secondary
    EmberAccent = tokens.accent
    SkyAccent = tokens.secondary
    WarmSand = tokens.accent
    MutedText = tokens.mutedForeground
    FocusTeal = tokens.primary
    FocusLine = tokens.border
}

@Composable
fun CaltFocusTheme(
    presetId: String,
    dark: Boolean,
    backgroundStyle: String,
    bgIntensity: Float = 1.0f,
    content: @Composable () -> Unit,
) {
    val tokens = remember(presetId, dark) { CaltThemes.tokensFor(presetId, dark) }
    remember(tokens) {
        publishCaltTokens(tokens)
        Unit
    }
    val scheme = if (dark) {
        darkColorScheme(
            primary = tokens.primary,
            onPrimary = tokens.onPrimary,
            secondary = tokens.secondary,
            background = tokens.background,
            onBackground = tokens.foreground,
            surface = tokens.card,
            onSurface = tokens.foreground,
            surfaceVariant = tokens.muted,
            onSurfaceVariant = tokens.mutedForeground,
        )
    } else {
        lightColorScheme(
            primary = tokens.primary,
            onPrimary = tokens.onPrimary,
            secondary = tokens.secondary,
            background = tokens.background,
            onBackground = tokens.foreground,
            surface = tokens.card,
            onSurface = tokens.foreground,
            surfaceVariant = tokens.muted,
            onSurfaceVariant = tokens.mutedForeground,
        )
    }
    MaterialTheme(
        colorScheme = scheme,
        typography = Typography(),
        shapes = Shapes(
            extraSmall = RoundedCornerShape(10.dp),
            small = RoundedCornerShape(12.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(20.dp),
        ),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(tokens.background),
        ) {
            if (backgroundStyle != "solid" && backgroundStyle != "minimal") {
                GenerativeBackground(
                    style = backgroundStyle,
                    tokens = tokens,
                    dark = dark,
                    intensity = bgIntensity.coerceIn(0.2f, 1.8f),
                )
            }
            content()
        }
    }
}

/**
 * Lightweight generative Jetpack Compose Canvas backgrounds (inspired by creative-coding sketches
 * & Karma Orb geometric glow/shockwave/lightning effects).
 */
@Composable
private fun GenerativeBackground(
    style: String,
    tokens: CaltTokens,
    dark: Boolean,
    intensity: Float,
) {
    val transition = rememberInfiniteTransition(label = "bg_gen")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 16_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "phase",
    )

    Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val alphaScale = (if (dark) 1f else 0.7f) * intensity
        when (style) {
            "aurora" -> {
                val c1 = Offset(
                    w * (0.28f + 0.18f * cos(phase)),
                    h * (0.22f + 0.12f * sin(phase)),
                )
                val c2 = Offset(
                    w * (0.76f + 0.15f * sin(phase * 0.8f)),
                    h * (0.68f + 0.14f * cos(phase * 0.9f)),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(tokens.primary.copy(alpha = 0.24f * alphaScale), Color.Transparent),
                        center = c1,
                        radius = w * 0.85f,
                    ),
                    radius = w * 0.85f,
                    center = c1,
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(tokens.secondary.copy(alpha = 0.18f * alphaScale), Color.Transparent),
                        center = c2,
                        radius = w * 0.75f,
                    ),
                    radius = w * 0.75f,
                    center = c2,
                )
            }

            "dot-grid" -> {
                val step = 28.dp.toPx()
                val cols = (w / step).toInt() + 1
                val rows = (h / step).toInt() + 1
                val baseDot = 1.1.dp.toPx()
                for (r in 0..rows) {
                    val y = r * step
                    for (c in 0..cols) {
                        val x = c * step
                        val wave = sin(c * 0.42f + r * 0.28f + phase)
                        val intensity = ((wave + 1f) * 0.5f)
                        val radius = baseDot + intensity * 1.1.dp.toPx()
                        val color = if (intensity > 0.72f) {
                            tokens.primary.copy(alpha = (0.14f + intensity * 0.22f) * alphaScale)
                        } else {
                            tokens.foreground.copy(alpha = (0.05f + intensity * 0.08f) * alphaScale)
                        }
                        drawCircle(color = color, radius = radius, center = Offset(x, y))
                    }
                }
            }

            "flow-waves" -> {
                val stroke = Stroke(width = 1.4.dp.toPx())
                val lines = 7
                for (i in 0 until lines) {
                    val path = Path()
                    val baseY = h * (0.16f + i * 0.11f)
                    val amp = 18.dp.toPx() + i * 4.dp.toPx()
                    val freq = 0.0045f + i * 0.0006f
                    val stepX = w / 48f
                    for (s in 0..48) {
                        val x = s * stepX
                        val y = baseY +
                            sin(x * freq + phase + i * 0.7f) * amp +
                            cos(x * freq * 0.5f - phase * 0.7f) * (amp * 0.45f)
                        if (s == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    val color = if (i % 2 == 0) {
                        tokens.primary.copy(alpha = (0.16f + (i % 3) * 0.05f) * alphaScale)
                    } else {
                        tokens.secondary.copy(alpha = 0.14f * alphaScale)
                    }
                    drawPath(path = path, color = color, style = stroke)
                }
            }

            "constellation" -> {
                val count = 24
                val pts = Array(count) { idx ->
                    val seed = idx * 1.6180339f
                    val bx = ((idx * 97 + 31) % 100) / 100f
                    val by = ((idx * 53 + 17) % 100) / 100f
                    val dx = cos(phase + seed * 3f) * 26.dp.toPx()
                    val dy = sin(phase * 0.8f + seed * 2f) * 26.dp.toPx()
                    Offset(bx * w + dx, by * h + dy)
                }
                val linkDist = 110.dp.toPx()
                for (i in 0 until count) {
                    for (j in i + 1 until count) {
                        val d = hypot(pts[i].x - pts[j].x, pts[i].y - pts[j].y)
                        if (d < linkDist) {
                            val a = (1f - d / linkDist) * 0.22f * alphaScale
                            drawLine(
                                color = tokens.primary.copy(alpha = a),
                                start = pts[i],
                                end = pts[j],
                                strokeWidth = 1.dp.toPx(),
                            )
                        }
                    }
                }
                pts.forEachIndexed { idx, p ->
                    val c = if (idx % 3 == 0) tokens.primary else tokens.foreground
                    drawCircle(
                        color = c.copy(alpha = (0.35f * alphaScale).coerceAtMost(0.9f)),
                        radius = (1.6f + (idx % 3) * 0.6f).dp.toPx(),
                        center = p,
                    )
                }
            }

            "karma-orb" -> {
                // 3D-projected rotating icosahedron orb + pulsing core glow + expanding shockwave + lightning arcs
                val cx = w * 0.5f
                val cy = h * 0.38f
                val baseR = minOf(w, h) * 0.34f
                val phi = 1.6180339f
                val rawVerts = arrayOf(
                    floatArrayOf(-1f, phi, 0f), floatArrayOf(1f, phi, 0f), floatArrayOf(-1f, -phi, 0f), floatArrayOf(1f, -phi, 0f),
                    floatArrayOf(0f, -1f, phi), floatArrayOf(0f, 1f, phi), floatArrayOf(0f, -1f, -phi), floatArrayOf(0f, 1f, -phi),
                    floatArrayOf(phi, 0f, -1f), floatArrayOf(phi, 0f, 1f), floatArrayOf(-phi, 0f, -1f), floatArrayOf(-phi, 0f, 1f),
                )
                val edges = arrayOf(
                    0 to 1, 0 to 5, 0 to 7, 0 to 10, 0 to 11,
                    1 to 5, 1 to 7, 1 to 8, 1 to 9,
                    2 to 3, 2 to 4, 2 to 6, 2 to 10, 2 to 11,
                    3 to 4, 3 to 6, 3 to 8, 3 to 9,
                    4 to 5, 4 to 9, 4 to 11, 5 to 9, 5 to 11,
                    6 to 7, 6 to 8, 6 to 10, 7 to 8, 7 to 10,
                    8 to 9, 10 to 11,
                )
                // Core radial glow
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            tokens.primary.copy(alpha = (0.28f * alphaScale).coerceAtMost(0.65f)),
                            tokens.secondary.copy(alpha = (0.10f * alphaScale).coerceAtMost(0.35f)),
                            Color.Transparent,
                        ),
                        center = Offset(cx, cy),
                        radius = baseR * 1.65f,
                    ),
                    radius = baseR * 1.65f,
                    center = Offset(cx, cy),
                )
                // Expanding shockwave rings
                for (rIdx in 0 until 2) {
                    val prog = ((phase / (2f * PI.toFloat())) + rIdx * 0.5f) % 1f
                    val ringR = baseR * (0.65f + prog * 1.15f)
                    val ringAlpha = ((1f - prog) * 0.28f * alphaScale).coerceIn(0f, 0.7f)
                    drawCircle(
                        color = tokens.primary.copy(alpha = ringAlpha),
                        radius = ringR,
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.5.dp.toPx()),
                    )
                }
                // Project 3D vertices with dual-axis rotation (2 nested icosahedron shells)
                val cosY = cos(phase)
                val sinY = sin(phase)
                val cosX = cos(phase * 0.65f)
                val sinX = sin(phase * 0.65f)
                fun project(scale: Float, tilt: Float): Array<Offset> = Array(rawVerts.size) { i ->
                    val v = rawVerts[i]
                    val len = kotlin.math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
                    val nx = v[0] / len
                    val ny = v[1] / len
                    val nz = v[2] / len
                    val x1 = nx * cosY - nz * sinY
                    val z1 = nx * sinY + nz * cosY
                    val y2 = ny * cosX - z1 * sinX
                    val z2 = ny * sinX + z1 * cosX
                    val persp = 2.6f / (2.6f - z2 * 0.65f)
                    Offset(cx + (x1 * cos(tilt) - y2 * sin(tilt)) * baseR * scale * persp, cy + (x1 * sin(tilt) + y2 * cos(tilt)) * baseR * scale * persp)
                }
                val outerPts = project(1.0f, 0f)
                val innerPts = project(0.62f, phase * 0.4f)
                edges.forEachIndexed { idx, (a, b) ->
                    val pulse = 0.5f + 0.5f * sin(phase * 3f + idx * 0.6f)
                    drawLine(
                        color = tokens.primary.copy(alpha = ((0.16f + pulse * 0.24f) * alphaScale).coerceAtMost(0.8f)),
                        start = outerPts[a],
                        end = outerPts[b],
                        strokeWidth = 1.2.dp.toPx(),
                    )
                    drawLine(
                        color = tokens.secondary.copy(alpha = ((0.12f + pulse * 0.16f) * alphaScale).coerceAtMost(0.65f)),
                        start = innerPts[a],
                        end = innerPts[b],
                        strokeWidth = 0.9.dp.toPx(),
                    )
                }
                // Subtle electric lightning jitter between 3 pulsing edges
                for (bIdx in 0 until 3) {
                    val e = edges[(bIdx * 9 + (phase * 4f).toInt().coerceAtLeast(0)) % edges.size]
                    val p0 = innerPts[e.first]
                    val p1 = outerPts[e.second]
                    val mid = Offset(
                        (p0.x + p1.x) * 0.5f + sin(phase * 19f + bIdx * 5f) * 14.dp.toPx(),
                        (p0.y + p1.y) * 0.5f + cos(phase * 17f + bIdx * 3f) * 14.dp.toPx(),
                    )
                    val bolt = Path().apply { moveTo(p0.x, p0.y); lineTo(mid.x, mid.y); lineTo(p1.x, p1.y) }
                    drawPath(
                        path = bolt,
                        color = tokens.secondary.copy(alpha = (0.45f * alphaScale).coerceAtMost(0.85f)),
                        style = Stroke(width = 1.4.dp.toPx()),
                    )
                }
            }

            "shockwave" -> {
                val cx = w * 0.5f
                val cy = h * 0.42f
                val maxR = hypot(w, h) * 0.62f
                for (i in 0 until 5) {
                    val p = ((phase / (2f * PI.toFloat())) + i * 0.2f) % 1f
                    val r = maxR * p
                    val a = ((1f - p) * 0.30f * alphaScale).coerceIn(0f, 0.75f)
                    drawCircle(
                        color = (if (i % 2 == 0) tokens.primary else tokens.secondary).copy(alpha = a),
                        radius = r,
                        center = Offset(cx, cy),
                        style = Stroke(width = (1.8f - p * 1.1f).coerceAtLeast(0.7f).dp.toPx()),
                    )
                }
                // Subtle radial compass ticks
                for (t in 0 until 12) {
                    val ang = t * (PI.toFloat() / 6f) + phase * 0.25f
                    val rIn = minOf(w, h) * 0.14f
                    val rOut = minOf(w, h) * 0.44f
                    drawLine(
                        color = tokens.primary.copy(alpha = (0.10f * alphaScale).coerceAtMost(0.4f)),
                        start = Offset(cx + cos(ang) * rIn, cy + sin(ang) * rIn),
                        end = Offset(cx + cos(ang) * rOut, cy + sin(ang) * rOut),
                        strokeWidth = 0.8.dp.toPx(),
                    )
                }
            }

            "lightning" -> {
                // Triangular geometric lattice with periodic pulsing energy edges
                val stepX = 76.dp.toPx()
                val stepY = 66.dp.toPx()
                val cols = (w / stepX).toInt() + 2
                val rows = (h / stepY).toInt() + 2
                fun vertex(r: Int, c: Int): Offset {
                    val shift = if (r % 2 == 0) 0f else stepX * 0.5f
                    val jx = sin(r * 2.1f + c * 1.7f + phase) * 8.dp.toPx()
                    val jy = cos(r * 1.3f + c * 2.3f - phase * 0.8f) * 8.dp.toPx()
                    return Offset(c * stepX + shift + jx, r * stepY + jy)
                }
                for (r in 0 until rows) {
                    for (c in 0 until cols) {
                        val p = vertex(r, c)
                        val right = vertex(r, c + 1)
                        val down = vertex(r + 1, c)
                        val pulse = 0.5f + 0.5f * sin(phase * 2.5f + r * 0.9f + c * 1.1f)
                        val isSpark = pulse > 0.86f
                        val col = if (isSpark) tokens.secondary else tokens.primary
                        val a = (if (isSpark) 0.36f else 0.08f + pulse * 0.07f) * alphaScale
                        drawLine(col.copy(alpha = a.coerceAtMost(0.8f)), p, right, strokeWidth = (if (isSpark) 1.5f else 0.8f).dp.toPx())
                        drawLine(col.copy(alpha = a.coerceAtMost(0.8f)), p, down, strokeWidth = (if (isSpark) 1.5f else 0.8f).dp.toPx())
                    }
                }
            }
        }
    }
}
