package com.calt.focus.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calt.focus.data.BibleBook
import com.calt.focus.data.BiblePlace
import com.calt.focus.data.BibleRepository
import com.calt.focus.ui.CaltUiState
import com.calt.focus.ui.theme.FocusLine
import com.calt.focus.ui.theme.LimeAccent
import com.calt.focus.ui.theme.MutedText
import com.calt.focus.ui.theme.PaperNote
import com.calt.focus.ui.theme.SurfaceCard
import java.time.LocalTime

private val Slots = listOf("morning" to "Morning", "afternoon" to "Afternoon", "evening" to "Evening", "browse" to "Browse")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BibleScreen(
    state: CaltUiState,
    contentPadding: PaddingValues,
    onMark: (String, Boolean) -> Unit,
) {
    val ctx = LocalContext.current
    val books by produceState<List<BibleBook>?>(null) { value = BibleRepository.books(ctx) }
    val hour = LocalTime.now().hour
    var slot by remember {
        mutableStateOf(
            when {
                hour >= 17 -> "evening"
                hour >= 12 -> "afternoon"
                else -> "morning"
            },
        )
    }
    var fontSp by remember { mutableFloatStateOf(BibleRepository.fontSize(ctx)) }
    var place by remember { mutableStateOf<BiblePlace?>(null) }
    var picker by remember { mutableStateOf(false) }
    var pickerBook by remember { mutableStateOf<Int?>(null) }
    val listState = rememberLazyListState()

    val all = books
    val pcSlot = when (slot) {
        "morning" -> state.pcBible?.morning
        "afternoon" -> state.pcBible?.afternoon
        "evening" -> state.pcBible?.evening
        else -> null
    }
    var fromPc by remember { mutableStateOf(false) }
    LaunchedEffect(all, slot, pcSlot) {
        if (all == null) return@LaunchedEffect
        val pcPlace = pcSlot?.let { BibleRepository.placeFor(all, it.book, it.chapter) }
        fromPc = pcPlace != null
        if (pcPlace != null && slot != "afternoon") BibleRepository.saveSlotPlace(ctx, slot, pcPlace)
        place = pcPlace ?: BibleRepository.slotPlace(ctx, all, slot)
    }
    LaunchedEffect(place) { listState.scrollToItem(0) }

    fun done(s: String) = when (s) {
        "morning" -> state.morningBible
        "afternoon" -> state.afternoonBible
        "evening" -> state.eveningBible
        else -> false
    }

    fun move(p: BiblePlace) {
        place = p
        fromPc = false
        if (slot != "afternoon") BibleRepository.saveSlotPlace(ctx, slot, p)
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(top = contentPadding.calculateTopPadding(), bottom = contentPadding.calculateBottomPadding()),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Slots.forEach { (key, label) ->
                val sel = key == slot
                Row(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (sel) LimeAccent else SurfaceCard)
                        .clickable { slot = key }
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (done(key)) {
                        Icon(
                            Icons.Default.CheckCircle,
                            null,
                            tint = if (sel) Color.Black else LimeAccent,
                            modifier = Modifier.size(14.dp).padding(end = 2.dp),
                        )
                    }
                    Text(
                        label,
                        color = if (sel) Color.Black else PaperNote,
                        fontSize = 12.sp,
                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                    )
                }
            }
        }

        if (all == null || place == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = LimeAccent)
                    Text("Opening the Bible…", color = MutedText, modifier = Modifier.padding(top = 10.dp))
                }
            }
            return@Column
        }
        val p = place!!
        val book = all[p.book.coerceIn(0, all.lastIndex)]
        val verses = book.chapters.getOrElse(p.chapter - 1) { emptyList() }

        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { move(BibleRepository.prev(all, p)) }) {
                Icon(Icons.Default.ChevronLeft, "Previous chapter", tint = PaperNote)
            }
            Column(
                Modifier.weight(1f).clickable { pickerBook = null; picker = true },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("${book.name} ${p.chapter}", color = PaperNote, fontWeight = FontWeight.Bold, fontSize = 22.sp)
                Text(
                    if (fromPc) "Today's reading from your PC plan · tap to choose" else "World English Bible · tap to choose",
                    color = MutedText,
                    fontSize = 11.sp,
                )
            }
            IconButton(onClick = { move(BibleRepository.next(all, p)) }) {
                Icon(Icons.Default.ChevronRight, "Next chapter", tint = PaperNote)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "A−",
                color = PaperNote,
                modifier = Modifier.clickable {
                    fontSp = (fontSp - 1f).coerceAtLeast(13f)
                    BibleRepository.setFontSize(ctx, fontSp)
                }.padding(8.dp),
            )
            Text(
                "A+",
                color = PaperNote,
                fontSize = 18.sp,
                modifier = Modifier.clickable {
                    fontSp = (fontSp + 1f).coerceAtMost(30f)
                    BibleRepository.setFontSize(ctx, fontSp)
                }.padding(8.dp),
            )
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp),
        ) {
            itemsIndexed(verses, key = { i, v -> "${p.book}-${p.chapter}-$i-${v.number}" }) { _, v ->
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = LimeAccent, fontSize = (fontSp * 0.62f).sp, fontWeight = FontWeight.Bold)) {
                            append("${v.number}  ")
                        }
                        append(v.text)
                    },
                    color = PaperNote,
                    fontSize = fontSp.sp,
                    lineHeight = (fontSp * 1.55f).sp,
                    fontFamily = FontFamily.Serif,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }
            item {
                Spacer(Modifier.padding(top = 12.dp))
                val prayer = when (slot) {
                    "morning" -> "Lord's Prayer" to BibleRepository.LORDS_PRAYER
                    "afternoon" -> "Afternoon prayer" to BibleRepository.AFTERNOON_PRAYER
                    "evening" -> "Evening prayer" to BibleRepository.EVENING_PRAYER + "\n\n" + BibleRepository.LORDS_PRAYER
                    else -> null
                }
                if (prayer != null) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(SurfaceCard, RoundedCornerShape(16.dp))
                            .padding(16.dp),
                    ) {
                        Text(prayer.first, color = LimeAccent, fontWeight = FontWeight.SemiBold)
                        Text(
                            prayer.second,
                            color = PaperNote,
                            fontFamily = FontFamily.Serif,
                            fontSize = (fontSp - 2f).sp,
                            lineHeight = (fontSp * 1.4f).sp,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
                Spacer(Modifier.padding(top = 12.dp))
                if (slot != "browse") {
                    val isDone = done(slot)
                    Button(
                        onClick = {
                            onMark(slot, !isDone)
                            if (!isDone && slot != "afternoon") {
                                BibleRepository.saveSlotPlace(ctx, slot, BibleRepository.next(all, p))
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isDone) SurfaceCard else LimeAccent,
                            contentColor = if (isDone) PaperNote else Color.Black,
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    ) {
                        Text(
                            if (isDone) "Done today · tap to undo" else "Mark ${Slots.first { it.first == slot }.second.lowercase()} done",
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    if (!isDone && slot != "afternoon") {
                        Text(
                            "Tomorrow continues from the next chapter.",
                            color = MutedText,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }
        }
    }

    if (picker && all != null) {
        AlertDialog(
            onDismissRequest = { picker = false },
            confirmButton = { TextButton(onClick = { picker = false }) { Text("Close") } },
            dismissButton = {
                if (pickerBook != null) TextButton(onClick = { pickerBook = null }) { Text("Books") }
            },
            title = { Text(pickerBook?.let { all[it].name } ?: "Choose a book") },
            text = {
                val chosen = pickerBook
                if (chosen == null) {
                    Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                        listOf("OT" to "Old Testament", "NT" to "New Testament").forEach { (code, title) ->
                            val group = all.withIndex().filter { it.value.testament.equals(code, true) }
                            if (group.isNotEmpty()) {
                                Text(title, color = MutedText, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    group.forEach { (i, b) ->
                                        Text(
                                            b.name,
                                            fontSize = 13.sp,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(FocusLine.copy(alpha = 0.4f))
                                                .clickable { pickerBook = i }
                                                .padding(horizontal = 8.dp, vertical = 5.dp),
                                        )
                                    }
                                }
                            }
                        }
                        val other = all.withIndex().filter { it.value.testament.uppercase() !in setOf("OT", "NT") }
                        if (other.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                other.forEach { (i, b) ->
                                    Text(
                                        b.name,
                                        fontSize = 13.sp,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(FocusLine.copy(alpha = 0.4f))
                                            .clickable { pickerBook = i }
                                            .padding(horizontal = 8.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            (1..all[chosen].chapters.size).forEach { ch ->
                                Box(
                                    Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(FocusLine.copy(alpha = 0.4f))
                                        .clickable {
                                            slot = "browse"
                                            val target = BiblePlace(chosen, ch)
                                            BibleRepository.saveSlotPlace(ctx, "browse", target)
                                            place = target
                                            picker = false
                                        },
                                    contentAlignment = Alignment.Center,
                                ) { Text("$ch", fontSize = 14.sp) }
                            }
                        }
                    }
                }
            },
        )
    }
}
