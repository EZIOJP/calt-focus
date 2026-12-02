package com.calt.focus.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calt.focus.MainActivity
import com.calt.focus.data.StudyShortsStore
import com.calt.focus.ui.screens.NoteSwipeDeck
import com.calt.focus.ui.screens.NotesPrefs
import com.calt.focus.ui.screens.ReaderToolsSheet
import com.calt.focus.ui.screens.TopicSheet
import com.calt.focus.ui.theme.LimeAccent
import com.calt.focus.ui.theme.MutedText
import com.calt.focus.ui.theme.PaperNote

/**
 * Block overlay for IG / Reddit / YouTube: last-read note with the full Focus Notes
 * swipe deck + header controls (page progress, topic dial, Aa reader tools).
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
        val initialStyle = NotesPrefs.readerStyle(this)
        val fallbackAccent = when (mode) {
            "BIBLE" -> Color(0xFF38BDF8)
            "BEDTIME" -> Color(0xFFA78BFA)
            else -> LimeAccent
        }

        setContent {
            MaterialTheme {
                var readerStyle by remember { mutableStateOf(initialStyle) }
                var selectedTopicId by remember {
                    mutableStateOf(
                        shorts?.let { (snap, cards) ->
                            snap.topicId.ifBlank { cards.firstOrNull()?.id.orEmpty() }
                        }.orEmpty(),
                    )
                }
                var showTopics by remember { mutableStateOf(false) }
                var showTools by remember { mutableStateOf(false) }

                val hostView = LocalView.current
                androidx.compose.runtime.DisposableEffect(readerStyle.keepAwake) {
                    hostView.keepScreenOn = readerStyle.keepAwake
                    onDispose { hostView.keepScreenOn = false }
                }

                val paper = readerStyle.paper
                val accent = if (shorts != null) readerStyle.accentColor else fallbackAccent
                val hdrText = if (shorts != null) readerStyle.textColor else PaperNote
                val hdrMuted = if (shorts != null) readerStyle.mutedColor else MutedText
                val hdrChipBg = if (shorts != null) readerStyle.cardBg else Color.White.copy(alpha = 0.08f)
                val borderBase = if (shorts != null) readerStyle.borderBase else Color.White.copy(alpha = 0.2f)
                val planLine = buildString {
                    if (title.isNotBlank()) {
                        append(title)
                        if (until.isNotBlank()) append(" · until $until")
                    }
                }

                val cards = shorts?.second.orEmpty()
                val topicIndex = cards.indexOfFirst { it.id == selectedTopicId }.let { if (it >= 0) it else 0 }
                val currentTopic = cards.getOrNull(topicIndex)
                val displayTitle = remember(shorts?.first?.title) {
                    (shorts?.first?.title ?: "Note")
                        .replace(Regex("""\.(md|markdown|txt)$""", RegexOption.IGNORE_CASE), "")
                        .replace('_', ' ')
                        .replace(Regex("""\s+"""), " ")
                        .trim()
                }

                Box(
                    Modifier
                        .fillMaxSize()
                        .background(if (shorts != null && readerStyle.isLight) paper.elevatedBg else Color(0xFF0A0D12))
                        .safeDrawingPadding(),
                ) {
                    Column(Modifier.fillMaxSize()) {
                        // Paused app strip
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Default.PauseCircle, null, tint = accent, modifier = Modifier.size(18.dp))
                            Text(
                                "$appLabel paused · $mode",
                                color = hdrMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (planLine.isNotBlank()) {
                                Text(
                                    planLine,
                                    color = hdrMuted.copy(alpha = 0.85f),
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1.2f),
                                )
                            }
                        }

                        // Same Notes reader header: back, title, N/M progress, Aa tools, Notes, Home
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(hdrChipBg.copy(alpha = 0.7f))
                                    .clickable { goHome() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Back",
                                    tint = hdrText,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    displayTitle,
                                    color = hdrText,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (cards.isNotEmpty()) {
                                Row(
                                    Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(hdrChipBg)
                                        .border(1.dp, borderBase.copy(alpha = 0.65f), RoundedCornerShape(999.dp))
                                        .clickable { showTopics = true }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        "${topicIndex + 1}/${cards.size}",
                                        color = accent,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Icon(
                                        Icons.Default.KeyboardArrowDown,
                                        contentDescription = "All cards",
                                        tint = hdrMuted,
                                        modifier = Modifier.size(15.dp),
                                    )
                                }
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(hdrChipBg)
                                        .border(1.dp, borderBase.copy(alpha = 0.65f), RoundedCornerShape(999.dp))
                                        .clickable { showTools = true }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("Aa", color = hdrText, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            Box(
                                Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(hdrChipBg.copy(alpha = 0.7f))
                                    .clickable { openMain() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Default.MenuBook,
                                    contentDescription = "Open Notes",
                                    tint = accent,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Box(
                                Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(hdrChipBg.copy(alpha = 0.7f))
                                    .clickable { goHome() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Default.Home,
                                    contentDescription = "Home",
                                    tint = hdrMuted,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }

                        if (shorts != null && cards.isNotEmpty()) {
                            NoteSwipeDeck(
                                cards = cards,
                                selectedTopicId = selectedTopicId.ifBlank { cards.first().id },
                                noteTitle = displayTitle,
                                nextFile = null,
                                bottomPadding = 8.dp,
                                onTopicChanged = {
                                    selectedTopicId = it
                                    StudyShortsStore.updateTopic(this@BlockOverlayActivity, it)
                                },
                                onAnswer = { },
                                onOpenNextFile = { openMain() },
                                onBack = { goHome() },
                                onOpenTopicSheet = { showTopics = true },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                style = readerStyle,
                                onFontScaleChanged = { newScale ->
                                    val next = readerStyle.copy(fontScale = newScale.coerceIn(0.75f, 1.65f))
                                    readerStyle = next
                                    NotesPrefs.saveReaderStyle(this@BlockOverlayActivity, next)
                                },
                            )
                        } else {
                            Column(
                                Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .padding(22.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    "No note open yet",
                                    color = PaperNote,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 20.sp,
                                )
                                Text(
                                    "Open a note in CALT Focus Notes first. Next block opens that same deck with page progress, topic jump, and Aa tools.",
                                    color = MutedText,
                                    fontSize = 14.sp,
                                    lineHeight = 21.sp,
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(fallbackAccent)
                                            .clickable { openMain() }
                                            .padding(horizontal = 16.dp, vertical = 10.dp),
                                    ) {
                                        Text("Open Notes", color = Color.Black, fontWeight = FontWeight.SemiBold)
                                    }
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(Color.White.copy(alpha = 0.14f))
                                            .clickable { goHome() }
                                            .padding(horizontal = 16.dp, vertical = 10.dp),
                                    ) {
                                        Text("Home", color = PaperNote, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }

                    if (showTopics && cards.isNotEmpty()) {
                        TopicSheet(
                            topics = cards,
                            currentId = selectedTopicId,
                            style = readerStyle,
                            onPick = {
                                selectedTopicId = it
                                StudyShortsStore.updateTopic(this@BlockOverlayActivity, it)
                                showTopics = false
                            },
                            onDismiss = { showTopics = false },
                        )
                    }

                    if (showTools) {
                        ReaderToolsSheet(
                            style = readerStyle,
                            onChange = { next ->
                                readerStyle = next
                                NotesPrefs.saveReaderStyle(this@BlockOverlayActivity, next)
                            },
                            onCopyPage = {
                                val text = buildString {
                                    currentTopic?.let {
                                        appendLine(it.title)
                                        appendLine()
                                        append(it.body)
                                    }
                                }.trim()
                                if (text.isNotBlank()) {
                                    val cm = getSystemService(ClipboardManager::class.java)
                                    cm?.setPrimaryClip(ClipData.newPlainText(displayTitle, text))
                                    Toast.makeText(this@BlockOverlayActivity, "Page copied to clipboard", Toast.LENGTH_SHORT).show()
                                }
                                showTools = false
                            },
                            onDismiss = { showTools = false },
                        )
                    }
                }
            }
        }
    }
}
