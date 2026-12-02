package com.calt.focus.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import com.calt.focus.data.NoteFile
import com.calt.focus.data.NoteTopic
import com.calt.focus.ui.theme.FocusLine
import com.calt.focus.ui.theme.FocusTeal
import com.calt.focus.ui.theme.LimeAccent
import com.calt.focus.ui.theme.MutedText
import com.calt.focus.ui.theme.PaperNote
import com.calt.focus.ui.theme.SurfaceCard
import com.calt.focus.ui.theme.SurfaceElevated
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Paper theme descriptor for note reader theming. */
data class PaperTheme(
    val id: Int,
    val label: String,
    val cardBg: Color,
    val elevatedBg: Color,
    val codeBg: Color,
    val textColor: Color,
    val mutedColor: Color,
    val borderColor: Color,
    val isLight: Boolean,
)

/** Accent color descriptor for note reader highlights. */
data class ReaderAccent(
    val id: Int,
    val label: String,
    val onDark: Color,
    val onLight: Color,
)

val ReaderPaperThemes: List<PaperTheme> = listOf(
    PaperTheme(
        id = 0,
        label = "Obsidian",
        cardBg = SurfaceCard,
        elevatedBg = SurfaceElevated,
        codeBg = Color(0xFF0A0D12),
        textColor = PaperNote,
        mutedColor = MutedText,
        borderColor = FocusLine,
        isLight = false,
    ),
    PaperTheme(
        id = 1,
        label = "OLED",
        cardBg = Color(0xFF000000),
        elevatedBg = Color(0xFF0E1116),
        codeBg = Color(0xFF080A0E),
        textColor = Color(0xFFF2F4F8),
        mutedColor = Color(0xFF8E96A4),
        borderColor = Color(0xFF262B34),
        isLight = false,
    ),
    PaperTheme(
        id = 2,
        label = "Sepia",
        cardBg = Color(0xFF1C1814),
        elevatedBg = Color(0xFF28221C),
        codeBg = Color(0xFF14110E),
        textColor = Color(0xFFEFE4D2),
        mutedColor = Color(0xFFA89984),
        borderColor = Color(0xFF3E3328),
        isLight = false,
    ),
    PaperTheme(
        id = 3,
        label = "Midnight",
        cardBg = Color(0xFF0D1524),
        elevatedBg = Color(0xFF152035),
        codeBg = Color(0xFF090F1A),
        textColor = Color(0xFFE6EEFA),
        mutedColor = Color(0xFF8CA0BC),
        borderColor = Color(0xFF243552),
        isLight = false,
    ),
    PaperTheme(
        id = 4,
        label = "Forest",
        cardBg = Color(0xFF0E1A16),
        elevatedBg = Color(0xFF162721),
        codeBg = Color(0xFF09120F),
        textColor = Color(0xFFE4F0EA),
        mutedColor = Color(0xFF8DA69B),
        borderColor = Color(0xFF243C33),
        isLight = false,
    ),
    PaperTheme(
        id = 5,
        label = "Parchment",
        cardBg = Color(0xFFF6EFE0),
        elevatedBg = Color(0xFFEBE1CC),
        codeBg = Color(0xFFE5DAC2),
        textColor = Color(0xFF251F19),
        mutedColor = Color(0xFF6B5E4E),
        borderColor = Color(0xFFD2C4A8),
        isLight = true,
    ),
    PaperTheme(
        id = 6,
        label = "Paper",
        cardBg = Color(0xFFF9FAFB),
        elevatedBg = Color(0xFFEDF0F5),
        codeBg = Color(0xFFE6EAF0),
        textColor = Color(0xFF161A22),
        mutedColor = Color(0xFF5D6675),
        borderColor = Color(0xFFD5DCE6),
        isLight = true,
    ),
)

val ReaderAccents: List<ReaderAccent> = listOf(
    ReaderAccent(0, "Lime", LimeAccent, Color(0xFF4D7C0F)),
    ReaderAccent(1, "Teal", FocusTeal, Color(0xFF0F766E)),
    ReaderAccent(2, "Amber", Color(0xFFF5A524), Color(0xFFB45309)),
    ReaderAccent(3, "Sky", Color(0xFF60A5FA), Color(0xFF1D4ED8)),
    ReaderAccent(4, "Rose", Color(0xFFFB7185), Color(0xFFBE123C)),
    ReaderAccent(5, "Violet", Color(0xFFC084FC), Color(0xFF7E22CE)),
)

/** Reader visual preferences shared between NoteSwipeDeck, MarkdownBlocksView, and ReaderToolsSheet. */
data class ReaderStyle(
    val fontScale: Float = 1.05f,
    val lineSpacing: Int = 1,       // 0 = Compact, 1 = Comfort, 2 = Airy
    val paragraphSpacing: Int = 1,  // 0 = Tight, 1 = Normal, 2 = Relaxed
    val justifyText: Boolean = false,
    val fontKind: Int = 0,          // 0 = Sans, 1 = Serif, 2 = Mono
    val surfaceKind: Int = 0,       // 0..6 index into ReaderPaperThemes
    val accentKind: Int = 0,        // 0..5 index into ReaderAccents
    val borderColorKind: Int = 0,   // 0 = Theme, 1 = Accent, 2 = Glow, 3 = None
    val borderWidthKind: Int = 1,   // 0 = Thin (1dp), 1 = Normal (1.5dp), 2 = Bold (2.5dp)
    val cardStyleKind: Int = 1,     // 0 = Flat, 1 = 3D Stack, 2 = 3D Neon
    val swipeVertical: Boolean = true, // true = Up/Down at end of card, false = Left/Right
    val keepAwake: Boolean = true,
) {
    val paper: PaperTheme
        get() = ReaderPaperThemes.getOrElse(surfaceKind) { ReaderPaperThemes.first() }

    val accent: ReaderAccent
        get() = ReaderAccents.getOrElse(accentKind) { ReaderAccents.first() }

    val lineMultiplier: Float
        get() = when (lineSpacing) {
            0 -> 1.42f
            2 -> 1.82f
            else -> 1.62f
        }

    val paragraphSpacingDp: Dp
        get() = when (paragraphSpacing) {
            0 -> 6.dp
            2 -> 17.dp
            else -> 11.dp
        }

    val textAlign: TextAlign
        get() = if (justifyText) TextAlign.Justify else TextAlign.Start

    val fontFamily: FontFamily
        get() = when (fontKind) {
            1 -> FontFamily.Serif
            2 -> FontFamily.Monospace
            else -> FontFamily.SansSerif
        }

    val cardBg: Color get() = paper.cardBg
    val elevatedBg: Color get() = paper.elevatedBg
    val codeBg: Color get() = paper.codeBg
    val textColor: Color get() = paper.textColor
    val mutedColor: Color get() = paper.mutedColor
    val borderBase: Color get() = paper.borderColor
    val isLight: Boolean get() = paper.isLight
    val accentColor: Color get() = if (paper.isLight) accent.onLight else accent.onDark
    val inlineCodeBg: Color get() = if (paper.isLight) Color(0x18000000) else Color(0x28FFFFFF)

    val borderWidthDp: Dp
        get() = when (borderWidthKind) {
            0 -> 1.dp
            2 -> 2.5.dp
            else -> 1.5.dp
        }

    val idleCardBorderColor: Color
        get() = when (borderColorKind) {
            1 -> accentColor.copy(alpha = 0.65f)
            2 -> accentColor.copy(alpha = 0.92f)
            3 -> Color.Transparent
            else -> borderBase.copy(alpha = 0.95f)
        }

    val is3dCard: Boolean get() = cardStyleKind >= 1
    val isNeonGlow: Boolean get() = cardStyleKind == 2 || borderColorKind == 2
}

/**
 * Full-space card stack reader for Markdown notes.
 * Every card is open and readable by default (no flip/reveal, no bottom bar).
 * - Vertical mode (default): scroll normally; at the bottom, an extra swipe up moves smoothly to the next card
 *   (and at the top, an extra swipe down moves to the previous card).
 * - Horizontal mode: Tinder-style left/right flick or drag.
 * - Compact ‹ / › corner arrows + double-tap right/left half jump next/prev in either mode.
 * - Two-finger pinch zooms text size smoothly in real time.
 */
@Composable
fun NoteSwipeDeck(
    cards: List<NoteTopic>,
    selectedTopicId: String,
    noteTitle: String,
    nextFile: NoteFile?,
    bottomPadding: Dp,
    onTopicChanged: (String) -> Unit,
    onAnswer: (Boolean) -> Unit,
    onOpenNextFile: (String) -> Unit,
    onBack: () -> Unit,
    onOpenTopicSheet: () -> Unit,
    modifier: Modifier = Modifier,
    style: ReaderStyle = ReaderStyle(),
    onFontScaleChanged: (Float) -> Unit = {},
) {
    var cursor by remember(cards) {
        mutableIntStateOf(cards.indexOfFirst { it.id == selectedTopicId }.coerceAtLeast(0))
    }
    var animating by remember { mutableStateOf(false) }
    var forcedPeekDelta by remember { mutableIntStateOf(0) }

    // Pinch-to-zoom live feedback state
    var pinchHudVisible by remember { mutableStateOf(false) }
    var pinchHudPercent by remember { mutableIntStateOf((style.fontScale * 100).toInt()) }
    var pinchPulse by remember { mutableIntStateOf(0) }
    val latestFontScale by androidx.compose.runtime.rememberUpdatedState(style.fontScale)
    val latestOnFontScale by androidx.compose.runtime.rememberUpdatedState(onFontScaleChanged)

    LaunchedEffect(pinchPulse) {
        if (pinchPulse > 0) {
            pinchHudVisible = true
            delay(950)
            pinchHudVisible = false
        }
    }

    LaunchedEffect(selectedTopicId, cards) {
        val idx = cards.indexOfFirst { it.id == selectedTopicId }
        if (idx >= 0 && idx != cursor) cursor = idx
    }

    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val thresholdPx = with(density) { 68.dp.toPx() }
    val flickMinPx = with(density) { 22.dp.toPx() }
    val flyX = with(density) { 520.dp.toPx() }
    val flyY = with(density) { 780.dp.toPx() }
    val dragX = remember { Animatable(0f) }
    val dragY = remember { Animatable(0f) }

    LaunchedEffect(style.swipeVertical) {
        dragX.snapTo(0f)
        dragY.snapTo(0f)
    }

    val current = cards.getOrNull(cursor) ?: return
    val rawProgress = ((cursor + 1).toFloat() / cards.size.coerceAtLeast(1)).coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
        targetValue = rawProgress,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
        label = "deckProgress",
    )

    val activeDrag = if (style.swipeVertical) dragY.value else dragX.value
    val peekDelta = when {
        forcedPeekDelta != 0 -> forcedPeekDelta
        activeDrag > 14f -> -1
        else -> +1
    }
    val peekCard = cards.getOrNull(cursor + peekDelta)
    val deepPeekCard = cards.getOrNull(cursor + peekDelta * 2)
    val dragRatio = (abs(activeDrag) / thresholdPx).coerceIn(0f, 1f)
    val isArmed = dragRatio >= 1f && (
        (activeDrag < 0f && (cursor < cards.lastIndex || nextFile != null)) ||
            (activeDrag > 0f && cursor > 0)
        )

    var wasArmed by remember { mutableStateOf(false) }
    LaunchedEffect(isArmed) {
        if (isArmed != wasArmed) {
            wasArmed = isArmed
            if (isArmed) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        }
    }

    fun stepTo(delta: Int) {
        if (animating) return
        val target = cursor + delta
        if (target !in cards.indices) {
            if (delta > 0 && nextFile != null) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onOpenNextFile(nextFile.path)
            } else {
                scope.launch {
                    if (style.swipeVertical) {
                        dragY.animateTo(0f, spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMediumLow))
                    } else {
                        dragX.animateTo(0f, spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMediumLow))
                    }
                }
            }
            return
        }
        animating = true
        forcedPeekDelta = delta
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        scope.launch {
            if (style.swipeVertical) {
                val outY = if (delta > 0) -flyY else flyY
                dragY.animateTo(outY, tween(185))
                cursor = target
                onTopicChanged(cards[target].id)
                dragY.snapTo(0f)
            } else {
                val outX = if (delta > 0) -flyX else flyX
                dragX.animateTo(outX, tween(180))
                cursor = target
                onTopicChanged(cards[target].id)
                dragX.snapTo(0f)
            }
            forcedPeekDelta = 0
            animating = false
        }
    }

    val cardShape = RoundedCornerShape(22.dp)
    val accent = style.accentColor
    val borderColor = when {
        isArmed -> accent
        dragRatio > 0.15f -> accent.copy(alpha = 0.45f + 0.50f * dragRatio)
        else -> style.idleCardBorderColor
    }
    val activeBorderWidth = when {
        style.borderColorKind == 3 && !isArmed && dragRatio <= 0.15f -> 0.dp
        isArmed -> (style.borderWidthDp + 0.5.dp)
        else -> style.borderWidthDp
    }
    val deckBackdrop = if (style.isLight) style.elevatedBg.copy(alpha = 0.72f) else Color.Transparent

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(deckBackdrop),
    ) {
        // Sleek inset capsule progress bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(style.borderBase.copy(alpha = 0.42f)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(animatedProgress.coerceAtLeast(0.02f))
                    .height(3.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(accent.copy(alpha = 0.72f), accent),
                        ),
                    ),
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = bottomPadding + 14.dp),
        ) {
            // Deep 3rd card in 3D stack mode for tactile depth
            if (style.is3dCard && deepPeekCard != null) {
                val deepScale = 0.88f + 0.05f * dragRatio
                val deepAlpha = 0.25f + 0.25f * dragRatio
                val deepOffsetY = 20f - 8f * dragRatio
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = deepScale
                            scaleY = deepScale
                            translationY = deepOffsetY * density.density
                            alpha = deepAlpha
                        }
                        .clip(cardShape)
                        .background(style.cardBg)
                        .border(1.dp, style.borderBase.copy(alpha = 0.6f), cardShape),
                )
            }

            // Immediate stacked peek card underneath — rises & scales smoothly as you pull
            if (peekCard != null) {
                val peekScale = (if (style.is3dCard) 0.93f else 0.96f) + (if (style.is3dCard) 0.07f else 0.04f) * dragRatio
                val peekAlpha = 0.50f + 0.50f * dragRatio
                val peekOffsetY = (if (style.is3dCard) 12f else 6f) * (1f - dragRatio)
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = peekScale
                            scaleY = peekScale
                            translationY = peekOffsetY * density.density
                            alpha = peekAlpha
                            if (style.is3dCard) {
                                shadowElevation = (4f * density.density)
                                shape = cardShape
                                clip = true
                            }
                        }
                        .clip(cardShape)
                        .background(style.cardBg)
                        .border(
                            if (style.borderColorKind == 3) 0.dp else 1.2.dp,
                            if (style.borderColorKind == 3) Color.Transparent else style.borderBase.copy(alpha = 0.85f),
                            cardShape,
                        )
                        .padding(horizontal = 18.dp, vertical = 15.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        peekCard.title,
                        color = style.textColor.copy(alpha = 0.88f),
                        fontSize = (16.5f * style.fontScale).sp,
                        fontFamily = style.fontFamily,
                        fontWeight = FontWeight.Bold,
                        lineHeight = (21.5f * style.fontScale).sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    HorizontalDivider(color = style.borderBase.copy(alpha = 0.6f))
                }
            }

            // Active top card
            key(current.id) {
                val scroll = rememberScrollState()
                var scrolledContentThisGesture by remember { mutableStateOf(false) }

                // Vertical mode: scroll content first; at the end, an extra swipe up pulls smoothly with light friction.
                val verticalOverscrollConnection = remember(cursor, cards.size, nextFile, style.swipeVertical) {
                    object : NestedScrollConnection {
                        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                            if (!style.swipeVertical || animating || source != NestedScrollSource.UserInput) {
                                return Offset.Zero
                            }
                            if (dragY.value < -0.5f && available.y > 0f) {
                                val next = (dragY.value + available.y).coerceAtMost(0f)
                                val used = next - dragY.value
                                scope.launch { dragY.snapTo(next) }
                                return Offset(0f, used)
                            }
                            if (dragY.value > 0.5f && available.y < 0f) {
                                val next = (dragY.value + available.y).coerceAtLeast(0f)
                                val used = next - dragY.value
                                scope.launch { dragY.snapTo(next) }
                                return Offset(0f, used)
                            }
                            return Offset.Zero
                        }

                        override fun onPostScroll(
                            consumed: Offset,
                            available: Offset,
                            source: NestedScrollSource,
                        ): Offset {
                            if (!style.swipeVertical || animating || source != NestedScrollSource.UserInput) {
                                return Offset.Zero
                            }
                            if (abs(consumed.y) > 0.5f) {
                                scrolledContentThisGesture = true
                                return Offset.Zero
                            }
                            if (scrolledContentThisGesture || abs(available.y) < 0.1f) {
                                return Offset.Zero
                            }
                            val atTopEdge = cursor == 0 && (dragY.value + available.y) > 0f
                            val atBottomEdge = cursor == cards.lastIndex &&
                                (dragY.value + available.y) < 0f && nextFile == null
                            // Light, silky friction so swiping up at the end feels effortless
                            val friction = if (atTopEdge || atBottomEdge) {
                                0.20f
                            } else {
                                0.94f / (1f + abs(dragY.value) / (thresholdPx * 5.0f))
                            }
                            scope.launch { dragY.snapTo(dragY.value + available.y * friction) }
                            return Offset(0f, available.y)
                        }

                        override suspend fun onPreFling(available: Velocity): Velocity {
                            scrolledContentThisGesture = false
                            if (!style.swipeVertical || animating) return Velocity.Zero
                            if (abs(dragY.value) > 0.5f) {
                                val goNext = dragY.value <= -thresholdPx ||
                                    (available.y < -520f && dragY.value <= -flickMinPx)
                                val goPrev = dragY.value >= thresholdPx ||
                                    (available.y > 520f && dragY.value >= flickMinPx)
                                when {
                                    goNext -> stepTo(+1)
                                    goPrev -> stepTo(-1)
                                    else -> scope.launch {
                                        dragY.animateTo(
                                            0f,
                                            spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMediumLow),
                                        )
                                    }
                                }
                                return available
                            }
                            return Velocity.Zero
                        }
                    }
                }

                val activeScale = 1f - (if (style.is3dCard) 0.035f else 0.018f) * dragRatio
                val tiltZ = if (style.swipeVertical) 0f else (dragX.value / 28f).coerceIn(-10f, 10f)
                val tiltX = if (style.is3dCard && style.swipeVertical) {
                    (-dragY.value / 46f).coerceIn(-6.5f, 6.5f)
                } else {
                    0f
                }
                val elevationPx = when {
                    style.isNeonGlow -> (14f + 6f * dragRatio) * density.density
                    style.is3dCard -> (10f + 4f * dragRatio) * density.density
                    else -> 0f
                }
                val glowColor = if (style.isNeonGlow) accent else Color.Black

                val baseCardMod = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationX = if (style.swipeVertical) 0f else dragX.value
                        translationY = if (style.swipeVertical) dragY.value else 0f
                        scaleX = activeScale
                        scaleY = activeScale
                        rotationZ = tiltZ
                        rotationX = tiltX
                        cameraDistance = 14f * density.density
                        shadowElevation = elevationPx
                        ambientShadowColor = glowColor
                        spotShadowColor = glowColor
                        shape = cardShape
                        clip = true
                    }
                    .background(style.cardBg)
                    .then(
                        if (activeBorderWidth > 0.dp) {
                            Modifier.border(activeBorderWidth, borderColor, cardShape)
                        } else {
                            Modifier
                        },
                    )
                    // Two-finger pinch-to-zoom (ignores 1-finger touches so scrolling & swipes stay untouched)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            var workingScale = latestFontScale
                            var pinched = false
                            do {
                                val event = awaitPointerEvent()
                                val pressedCount = event.changes.count { it.pressed }
                                if (pressedCount >= 2) {
                                    val zoom = event.calculateZoom()
                                    if (abs(zoom - 1f) > 0.008f) {
                                        pinched = true
                                        workingScale = (workingScale * zoom).coerceIn(0.75f, 1.65f)
                                        pinchHudPercent = (workingScale * 100).toInt()
                                        pinchPulse++
                                        latestOnFontScale(workingScale)
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                            if (pinched) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        }
                    }
                    .pointerInput(cursor, cards.size) {
                        detectTapGestures(
                            onDoubleTap = { pos ->
                                if (pos.x >= size.width * 0.5f) stepTo(+1) else stepTo(-1)
                            },
                        )
                    }

                val interactiveCardMod = if (style.swipeVertical) {
                    baseCardMod.nestedScroll(verticalOverscrollConnection)
                } else {
                    baseCardMod.pointerInput(cursor, cards.size) {
                        val velocityTracker = VelocityTracker()
                        detectHorizontalDragGestures(
                            onDragStart = { velocityTracker.resetTracking() },
                            onDragEnd = {
                                if (animating) return@detectHorizontalDragGestures
                                val vx = velocityTracker.calculateVelocity().x
                                val goNext = dragX.value <= -thresholdPx || (vx < -580f && dragX.value <= -flickMinPx)
                                val goPrev = dragX.value >= thresholdPx || (vx > 580f && dragX.value >= flickMinPx)
                                when {
                                    goNext -> stepTo(+1)
                                    goPrev -> stepTo(-1)
                                    else -> scope.launch {
                                        dragX.animateTo(
                                            0f,
                                            spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMediumLow),
                                        )
                                    }
                                }
                            },
                            onDragCancel = {
                                scope.launch {
                                    dragX.animateTo(0f, spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMediumLow))
                                }
                            },
                            onHorizontalDrag = { change, delta ->
                                if (animating) return@detectHorizontalDragGestures
                                velocityTracker.addPosition(change.uptimeMillis, change.position)
                                val atEdge = (cursor == 0 && dragX.value > 0f) ||
                                    (cursor == cards.lastIndex && dragX.value < 0f && nextFile == null)
                                val friction = if (atEdge) {
                                    0.22f
                                } else {
                                    0.92f / (1f + abs(dragX.value) / (thresholdPx * 4.5f))
                                }
                                scope.launch { dragX.snapTo(dragX.value + delta * friction) }
                            },
                        )
                    }
                }

                Box(modifier = interactiveCardMod) {
                    // Subtle top 3D rim sheen on 3D / Neon cards
                    if (style.is3dCard) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .align(Alignment.TopCenter)
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(
                                            Color.Transparent,
                                            (if (style.isNeonGlow) accent else Color.White).copy(alpha = if (style.isLight) 0.55f else 0.22f),
                                            Color.Transparent,
                                        ),
                                    ),
                                ),
                        )
                    }

                    Column(modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(scroll)
                                .padding(horizontal = 18.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                current.title,
                                color = style.textColor,
                                fontSize = (16.5f * style.fontScale).sp,
                                fontFamily = style.fontFamily,
                                fontWeight = FontWeight.Bold,
                                lineHeight = (21.5f * style.fontScale).sp,
                            )

                            HorizontalDivider(color = style.borderBase)

                            if (current.body.isNotBlank()) {
                                SelectionContainer {
                                    Column(verticalArrangement = Arrangement.spacedBy(style.paragraphSpacingDp)) {
                                        MarkdownBlocksView(current.body, style = style)
                                    }
                                }
                            }

                            if (cursor == cards.lastIndex && nextFile != null) {
                                Spacer(Modifier.height(8.dp))
                                OutlinedButton(
                                    onClick = { onOpenNextFile(nextFile.path) },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("Next note: ${nextFile.name}", color = accent)
                                }
                            }

                            // Minimal clean bottom breathing room (no static button or wasted space)
                            Spacer(Modifier.height(if (style.swipeVertical) 12.dp else 44.dp))
                        }

                        // Dedicated bottom free-movement swipe zone in horizontal mode
                        if (!style.swipeVertical) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(42.dp)
                                    .background(style.cardBg),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    Modifier
                                        .fillMaxWidth(0.18f)
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(accent.copy(alpha = 0.45f)),
                                )
                            }
                        }
                    }

                    // Compact floating left/right arrow controls at bottom corners
                    val canPrev = cursor > 0
                    val canNext = cursor < cards.lastIndex || nextFile != null
                    if (canPrev) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(start = 10.dp, bottom = 10.dp)
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(style.elevatedBg.copy(alpha = 0.82f))
                                .border(1.dp, style.borderBase.copy(alpha = 0.8f), CircleShape)
                                .clickable { stepTo(-1) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Default.ChevronLeft,
                                contentDescription = "Previous card",
                                tint = accent,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    if (canNext) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 10.dp, bottom = 10.dp)
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(style.elevatedBg.copy(alpha = 0.82f))
                                .border(1.dp, style.borderBase.copy(alpha = 0.8f), CircleShape)
                                .clickable { stepTo(+1) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Default.ChevronRight,
                                contentDescription = "Next card",
                                tint = accent,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    // Transient pinch-to-zoom percentage pill
                    if (pinchHudVisible) {
                        Text(
                            "$pinchHudPercent%",
                            color = accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 12.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(style.elevatedBg.copy(alpha = 0.94f))
                                .border(1.dp, accent.copy(alpha = 0.65f), RoundedCornerShape(999.dp))
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                        )
                    }

                    // Animated circular progress ring + directional arrow graphic while pulling
                    if (dragRatio > 0.14f) {
                        val goingNext = activeDrag < 0f
                        val canMove = if (goingNext) {
                            cursor < cards.lastIndex || nextFile != null
                        } else {
                            cursor > 0
                        }
                        if (canMove) {
                            val arrow = if (style.swipeVertical) {
                                if (goingNext) "↑" else "↓"
                            } else {
                                if (goingNext) "→" else "←"
                            }
                            val label = when {
                                goingNext && cursor < cards.lastIndex -> if (isArmed) "Release · Next" else "Next card"
                                goingNext && nextFile != null -> if (isArmed) "Release · Next note" else "Next note"
                                else -> if (isArmed) "Release · Prev" else "Previous"
                            }
                            val badgeAlign = if (style.swipeVertical) {
                                if (goingNext) Alignment.BottomCenter else Alignment.TopCenter
                            } else {
                                if (goingNext) Alignment.TopEnd else Alignment.TopStart
                            }
                            PullProgressPill(
                                ratio = dragRatio,
                                armed = isArmed,
                                arrow = arrow,
                                label = label,
                                style = style,
                                modifier = Modifier
                                    .align(badgeAlign)
                                    .padding(14.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Animated radial-ring + arrow pull indicator that fills and pops when the swipe threshold is reached. */
@Composable
private fun PullProgressPill(
    ratio: Float,
    armed: Boolean,
    arrow: String,
    label: String,
    style: ReaderStyle,
    modifier: Modifier = Modifier,
) {
    val accent = style.accentColor
    val pillScale by animateFloatAsState(
        targetValue = if (armed) 1.07f else 0.96f + 0.06f * ratio,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
        label = "pullPillScale",
    )
    val pillBg = if (style.isLight) style.cardBg.copy(alpha = 0.96f) else style.elevatedBg.copy(alpha = 0.94f)

    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = pillScale
                scaleY = pillScale
                alpha = (ratio * 2.2f).coerceIn(0f, 1f)
            }
            .clip(RoundedCornerShape(999.dp))
            .background(pillBg)
            .border(
                width = if (armed) 1.5.dp else 1.dp,
                color = accent.copy(alpha = if (armed) 0.95f else 0.45f),
                shape = RoundedCornerShape(999.dp),
            )
            .padding(start = 8.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(modifier = Modifier.size(22.dp), contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val stroke = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
                val pad = 2.dp.toPx()
                val arcSize = Size(size.width - pad * 2, size.height - pad * 2)
                val topLeft = Offset(pad, pad)
                if (armed) {
                    drawCircle(color = accent, radius = size.minDimension / 2f)
                } else {
                    drawArc(
                        color = style.borderBase,
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = stroke,
                    )
                    drawArc(
                        color = accent,
                        startAngle = -90f,
                        sweepAngle = 360f * ratio,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = stroke,
                    )
                }
            }
            Text(
                arrow,
                color = if (armed) style.cardBg else accent,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
            )
        }
        Text(
            label,
            color = if (armed) accent else style.textColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
