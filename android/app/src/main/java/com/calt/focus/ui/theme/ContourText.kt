package com.calt.focus.ui.theme

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import com.calt.focus.R

data class ContourStyle(
    val enabled: Boolean = true,
    val font: String = "calligraphy",   // calligraphy, script, editorial, serif
    val palette: String = "gold",       // gold, accent, silver, ember, rose-gold, neon
    val coreFill: String = "ink",       // ink, black, white, accent
    val scale: Float = 1.0f,            // 0.65f .. 1.4f
    val thickness: Float = 1.0f,        // 0.55f .. 1.6f
)

object ContourOptions {
    val fonts: List<Pair<String, String>> = listOf(
        "calligraphy" to "Calligraphy",
        "script" to "Script",
        "editorial" to "Editorial",
        "serif" to "Classic Serif",
        "cyberpunk" to "Cyberpunk",
        "scifi" to "Sci-Fi",
        "modern" to "Modern",
        "pixel" to "Nothing Pixel",
        "edgy" to "Edgy Stencil",
    )

    val palettes: List<Pair<String, String>> = listOf(
        "gold" to "Gold",
        "accent" to "Accent",
        "silver" to "Silver",
        "ember" to "Ember",
        "rose-gold" to "Rose Gold",
        "neon" to "Neon",
        "cyber-acid" to "Cyber Acid",
        "synthwave" to "Synthwave",
    )

    val coreFills: List<Pair<String, String>> = listOf(
        "ink" to "Dark Ink",
        "black" to "Black",
        "white" to "White",
        "accent" to "Accent",
    )

    private val tfCache = mutableMapOf<String, Typeface>()

    fun typefaceFor(context: Context, fontId: String): Typeface {
        tfCache[fontId]?.let { return it }
        val loaded = runCatching {
            when (fontId) {
                "calligraphy" -> ResourcesCompat.getFont(context, R.font.great_vibes)
                "script" -> ResourcesCompat.getFont(context, R.font.dancing_script)
                "editorial" -> ResourcesCompat.getFont(context, R.font.playfair_italic)
                "cyberpunk" -> ResourcesCompat.getFont(context, R.font.orbitron)
                "scifi" -> ResourcesCompat.getFont(context, R.font.audiowide)
                "modern" -> ResourcesCompat.getFont(context, R.font.syne)
                "pixel" -> ResourcesCompat.getFont(context, R.font.silkscreen)
                "edgy" -> ResourcesCompat.getFont(context, R.font.black_ops)
                else -> Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC)
            }
        }.getOrNull() ?: Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC)
        tfCache[fontId] = loaded
        return loaded
    }

    fun ringsFor(palette: String, accent: Color): Triple<Int, Int, Int> = when (palette) {
        "accent" -> Triple(
            android.graphics.Color.parseColor("#F8FAFC"),
            accent.toArgb(),
            android.graphics.Color.parseColor("#FFFFFF"),
        )
        "silver" -> Triple(
            android.graphics.Color.parseColor("#F1F5F9"),
            android.graphics.Color.parseColor("#94A3B8"),
            android.graphics.Color.parseColor("#FFFFFF"),
        )
        "ember" -> Triple(
            android.graphics.Color.parseColor("#FFF7ED"),
            android.graphics.Color.parseColor("#EA580C"),
            android.graphics.Color.parseColor("#FFEDD5"),
        )
        "rose-gold" -> Triple(
            android.graphics.Color.parseColor("#FFF1F2"),
            android.graphics.Color.parseColor("#E11D48"),
            android.graphics.Color.parseColor("#FFE4E6"),
        )
        "neon" -> Triple(
            android.graphics.Color.parseColor("#ECFEFF"),
            android.graphics.Color.parseColor("#06B6D4"),
            android.graphics.Color.parseColor("#CFFAFE"),
        )
        "cyber-acid" -> Triple(
            android.graphics.Color.parseColor("#F7FEE7"),
            android.graphics.Color.parseColor("#84CC16"),
            android.graphics.Color.parseColor("#ECFCCB"),
        )
        "synthwave" -> Triple(
            android.graphics.Color.parseColor("#FDF4FF"),
            android.graphics.Color.parseColor("#D946EF"),
            android.graphics.Color.parseColor("#FAE8FF"),
        )
        else -> Triple(
            android.graphics.Color.parseColor("#FFF8E7"),
            android.graphics.Color.parseColor("#C9A227"),
            android.graphics.Color.parseColor("#FFFAF0"),
        )
    }

    fun coreColorFor(coreFill: String, accent: Color): Int = when (coreFill) {
        "black" -> android.graphics.Color.parseColor("#000000")
        "white" -> android.graphics.Color.parseColor("#F8FAFC")
        "accent" -> accent.toArgb()
        else -> android.graphics.Color.parseColor("#111827")
    }
}

/**
 * Multi-ring contour sticker text matching the PC CALT Focus calligraphy brand.
 * Uses FILL_AND_STROKE on every ring layer so counters and inter-letter gaps stay solid
 * with zero hollow holes.
 */
@Composable
fun ContourText(
    text: String,
    style: ContourStyle,
    baseFontSp: Float = 24f,
    modifier: Modifier = Modifier,
) {
    if (!style.enabled) {
        Text(
            text = text,
            fontWeight = FontWeight.SemiBold,
            fontSize = (baseFontSp * 0.85f * style.scale.coerceIn(0.75f, 1.3f)).sp,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = modifier,
        )
        return
    }
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val accent = FocusTeal
    val s = style.scale.coerceIn(0.65f, 1.4f)
    val t = style.thickness.coerceIn(0.55f, 1.6f)
    val fontBoost = when (style.font) {
        "calligraphy" -> 1.24f
        "script" -> 1.12f
        "cyberpunk", "scifi", "modern" -> 0.88f
        "pixel" -> 0.82f
        "edgy" -> 0.94f
        else -> 1.0f
    }
    val fontPx = with(density) { (baseFontSp * fontBoost * s).sp.toPx() }
    val outerStrokePx = with(density) { (12.5f * s * t).dp.toPx() }
    val tf = remember(style.font) { ContourOptions.typefaceFor(ctx, style.font) }

    val measured = remember(text, fontPx, outerStrokePx, tf) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = tf
            textSize = fontPx
        }
        val tw = p.measureText(text)
        val fm = p.fontMetrics
        val th = (fm.descent - fm.ascent)
        val padX = outerStrokePx * 1.15f
        val padY = outerStrokePx * 0.62f
        Triple(tw + padX * 2f, th + padY * 2f, -fm.ascent + padY)
    }
    val wDp = with(density) { measured.first.toDp() }
    val hDp = with(density) { measured.second.toDp() }
    val baselineY = measured.third
    val (outerC, midC, innerC) = ContourOptions.ringsFor(style.palette, accent)
    val coreC = ContourOptions.coreColorFor(style.coreFill, accent)

    Canvas(modifier = modifier.width(wDp).height(hDp)) {
        val rings = listOf(
            outerStrokePx to outerC,
            (outerStrokePx * 0.66f) to midC,
            (outerStrokePx * 0.34f) to innerC,
        )
        val x = outerStrokePx * 1.05f
        val nc = drawContext.canvas.nativeCanvas
        rings.forEachIndexed { idx, (strokeW, color) ->
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = tf
                textSize = fontPx
                // FILL_AND_STROKE fills both the glyph body and the rounded contour,
                // preventing hollow gaps inside letter counters and between adjacent letters.
                this.style = Paint.Style.FILL_AND_STROKE
                strokeWidth = strokeW
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
                this.color = color
                if (idx == 0) {
                    setShadowLayer(6f, 0f, 3.5f, android.graphics.Color.argb(95, 0, 0, 0))
                }
            }
            nc.drawText(text, x, baselineY, p)
        }
        val core = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = tf
            textSize = fontPx
            this.style = Paint.Style.FILL
            color = coreC
        }
        nc.drawText(text, x, baselineY, core)
    }
}
