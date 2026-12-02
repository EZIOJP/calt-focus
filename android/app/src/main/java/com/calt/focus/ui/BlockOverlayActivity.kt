package com.calt.focus.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calt.focus.MainActivity
import com.calt.focus.data.NoteTopic
import com.calt.focus.data.StudyShortsStore
import com.calt.focus.ui.theme.LimeAccent
import com.calt.focus.ui.theme.MutedText
import com.calt.focus.ui.theme.PaperNote
import com.calt.focus.ui.theme.SurfaceCard

/**
 * Shown when a blocked distraction app (IG / Reddit / YouTube, …) comes to the front.
 * Prefers a Study Shorts card deck from the last-read note instead of a blank wall.
 */
class BlockOverlayActivity : ComponentActivity() {
    companion object {
        const val EXTRA_APP_LABEL = "app_label"
        const val EXTRA_MODE = "mode"
        const val EXTRA_TITLE = "title"
        const val EXTRA_UNTIL = "until"
    }

    private fun goHome() {
        startActivity(
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        finish()
    }

    private fun openMain() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goHome()
        })

        val appLabel = intent.getStringExtra(EXTRA_APP_LABEL).orEmpty().ifBlank { "This app" }
        val mode = intent.getStringExtra(EXTRA_MODE).orEmpty().ifBlank { "focus" }.uppercase()
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val until = intent.getStringExtra(EXTRA_UNTIL).orEmpty()
        val shorts = StudyShortsStore.cards(this)

        val accent = when (mode) {
            "BIBLE" -> Color(0xFF38BDF8)
            "BEDTIME" -> Color(0xFFA78BFA)
            else -> LimeAccent
        }

        setContent {
            MaterialTheme {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF0A0D12))
                        .safeDrawingPadding()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Text(
                        text = "STUDY SHORTS · $mode",
                        color = accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.4.sp,
                    )
                    Text(
                        text = "$appLabel is paused",
                        color = PaperNote,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    if (title.isNotBlank()) {
                        Text(
                            text = buildString {
                                append(title)
                                if (until.isNotBlank()) append(" · until $until")
                            },
                            color = MutedText,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 2.dp, bottom = 10.dp),
                        )
                    } else {
                        Spacer(Modifier.height(10.dp))
                    }

                    if (shorts != null) {
                        val (snap, cards) = shorts
                        StudyShortsDeck(
                            noteTitle = snap.title,
                            cards = cards,
                            startTopicId = snap.topicId,
                            accent = accent,
                            onTopicChanged = { StudyShortsStore.updateTopic(this@BlockOverlayActivity, it) },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                        )
                    } else {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                            shape = RoundedCornerShape(22.dp),
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                        ) {
                            Column(
                                Modifier
                                    .fillMaxSize()
                                    .padding(22.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    "No Study Short yet",
                                    color = PaperNote,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 18.sp,
                                )
                                Text(
                                    "Open a note in CALT Focus (hub or Import from phone). Next time you hit a block, that last-read card deck replaces the scroll.",
                                    color = MutedText,
                                    fontSize = 13.sp,
                                )
                                Text(
                                    "Distracting apps unlock during FREE / lunch / break blocks.",
                                    color = MutedText,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = { openMain() },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (shorts != null) "Open notes in Focus" else "Open Calt Focus")
                    }
                    OutlinedButton(
                        onClick = { goHome() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                    ) {
                        Text("Go Home")
                    }
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun StudyShortsDeck(
    noteTitle: String,
    cards: List<NoteTopic>,
    startTopicId: String,
    accent: Color,
    onTopicChanged: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var cursor by remember(cards, startTopicId) {
        mutableIntStateOf(cards.indexOfFirst { it.id == startTopicId }.let { if (it >= 0) it else 0 })
    }
    var dragX by remember { mutableFloatStateOf(0f) }
    val current = cards.getOrNull(cursor) ?: return
    val shape = RoundedCornerShape(22.dp)

    fun step(delta: Int) {
        val next = (cursor + delta).coerceIn(0, cards.lastIndex)
        if (next == cursor) return
        cursor = next
        onTopicChanged(cards[next].id)
        dragX = 0f
    }

    Column(modifier = modifier) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                noteTitle.replace(Regex("""\.(md|markdown|txt)$""", RegexOption.IGNORE_CASE), ""),
                color = MutedText,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                "${cursor + 1} / ${cards.size}",
                color = accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .pointerInput(cursor, cards.size) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            when {
                                dragX < -72f -> step(+1)
                                dragX > 72f -> step(-1)
                                else -> dragX = 0f
                            }
                        },
                        onDragCancel = { dragX = 0f },
                        onHorizontalDrag = { _, dx ->
                            dragX = (dragX + dx).coerceIn(-220f, 220f)
                        },
                    )
                },
        ) {
            // Peek next card
            cards.getOrNull(cursor + 1)?.let { peek ->
                StudyShortCard(
                    topic = peek,
                    accent = accent,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = 0.94f
                            scaleY = 0.94f
                            translationY = 14f
                            alpha = 0.55f
                        },
                )
            }
            StudyShortCard(
                topic = current,
                accent = accent,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationX = dragX
                        rotationZ = dragX / 48f
                    },
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = { step(-1) },
                enabled = cursor > 0,
                modifier = Modifier.weight(1f),
            ) { Text("Prev") }
            Button(
                onClick = { step(+1) },
                enabled = cursor < cards.lastIndex,
                modifier = Modifier.weight(1f),
            ) { Text("Next short") }
        }
        Text(
            "Swipe cards · Study Shorts instead of the feed",
            color = MutedText,
            fontSize = 11.sp,
            modifier = Modifier
                .padding(top = 8.dp)
                .align(Alignment.CenterHorizontally),
        )
    }
}

@androidx.compose.runtime.Composable
private fun StudyShortCard(
    topic: NoteTopic,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier
            .clip(shape)
            .background(SurfaceCard)
            .border(1.5.dp, accent.copy(alpha = 0.55f), shape)
            .padding(18.dp),
    ) {
        Text(
            topic.id,
            color = accent,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
        )
        Text(
            topic.title,
            color = PaperNote,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 6.dp, bottom = 12.dp),
        )
        Text(
            topic.body
                .replace(Regex("""\*\*|__|`"""), "")
                .replace(Regex("""\n{3,}"""), "\n\n")
                .trim(),
            color = PaperNote.copy(alpha = 0.92f),
            fontSize = 14.sp,
            lineHeight = 21.sp,
            modifier = Modifier
                .weight(1f, fill = false)
                .heightIn(max = 420.dp)
                .verticalScroll(rememberScrollState()),
        )
    }
}
