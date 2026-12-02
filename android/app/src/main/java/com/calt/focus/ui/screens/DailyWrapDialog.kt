package com.calt.focus.ui.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calt.focus.capture.SpendLedger
import com.calt.focus.data.GeminiVision
import com.calt.focus.ui.CaltUiState
import com.calt.focus.ui.theme.FocusLine
import com.calt.focus.ui.theme.LimeAccent
import com.calt.focus.ui.theme.MutedText
import com.calt.focus.ui.theme.PaperNote
import com.calt.focus.ui.theme.SurfaceCard
import com.calt.focus.ui.theme.SurfaceElevated
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.util.Locale

private const val WRAP_PREF = "calt_daily_wrap"

@Composable
fun DailyWrapDialog(
    state: CaltUiState,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val todayKey = LocalDate.now().toString()
    val prefs = remember { ctx.getSharedPreferences(WRAP_PREF, Context.MODE_PRIVATE) }
    var mood by remember { mutableStateOf(prefs.getInt("mood_$todayKey", 0)) }
    var reflection by remember { mutableStateOf(prefs.getString("refl_$todayKey", "").orEmpty()) }
    var loadingAi by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val today = LocalDate.now()
    val spendToday = remember(state.timelineEvents) { SpendLedger.total(state.timelineEvents, today, today) }
    val bibleDone = listOf(state.morningBible, state.afternoonBible, state.eveningBible).count { it }
    val kcal = state.meals.sumOf { it.kcal }
    val protein = state.meals.sumOf { it.proteinG.toDouble() }.toInt()
    val g = state.combinedGoals
    val phoneMin = state.usageRows.sumOf { it.minutesToday }
    val screenLabel = if (g != null) {
        "${g.combinedScreenMinutes / 60}h ${g.combinedScreenMinutes % 60}m (PC+Phone)"
    } else {
        "${phoneMin / 60}h ${phoneMin % 60}m (Phone)"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceCard,
        title = {
            Column {
                Text("Daily Wrap · $todayKey", color = PaperNote, fontWeight = FontWeight.Bold)
                Text(
                    if (g != null) "Goal Score ${g.score}/100" else "End-of-day summary",
                    color = LimeAccent,
                    fontSize = 12.sp,
                )
            }
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                WrapStat("Screen Time", screenLabel)
                if (g != null) {
                    WrapStat("PC Focus", "${g.focusMinutes}m / ${g.focusGoalMinutes}m")
                    WrapStat("Distraction", "${g.combinedDistractionMinutes}m / ${g.distractionCapMinutes}m cap")
                }
                WrapStat("Bible", "$bibleDone / 3 slots")
                WrapStat("Spend Today", "₹" + "%,.0f".format(Locale.US, spendToday))
                WrapStat("Nutrition", if (kcal > 0) "$kcal kcal · ${protein}g protein" else "No meals logged")

                HorizontalDivider(color = FocusLine)
                Text("Mood & Energy (1–5)", color = PaperNote, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (1..5).forEach { n ->
                        FilterChip(
                            selected = mood == n,
                            onClick = {
                                mood = n
                                prefs.edit().putInt("mood_$todayKey", n).apply()
                            },
                            label = { Text("$n", fontSize = 12.sp) },
                        )
                    }
                }

                if (reflection.isNotBlank()) {
                    Text(
                        reflection,
                        color = PaperNote.copy(alpha = 0.9f),
                        fontSize = 12.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SurfaceElevated, RoundedCornerShape(12.dp))
                            .padding(10.dp),
                    )
                }

                OutlinedButton(
                    onClick = {
                        if (loadingAi) return@OutlinedButton
                        loadingAi = true
                        scope.launch {
                            val prompt = "Write a warm, grounded 2-sentence evening reflection for my personal day summary: " +
                                "Screen=$screenLabel, Focus=${g?.focusMinutes ?: 0}m, Distraction=${g?.combinedDistractionMinutes ?: 0}m, " +
                                "Bible=$bibleDone/3, Spend=₹${spendToday.toInt()}, Meals=${kcal}kcal/${protein}gP, Mood=${if (mood > 0) "$mood/5" else "unrated"}."
                            val out = withContext(Dispatchers.IO) { runGeminiShort(ctx, prompt) }
                            reflection = out
                            if (!out.startsWith("Add your Gemini")) {
                                prefs.edit().putString("refl_$todayKey", out).apply()
                            }
                            loadingAi = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (loadingAi) "Reflecting…" else "Generate 2-sentence reflection", fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done", color = LimeAccent) }
        },
    )
}

@Composable
private fun WrapStat(label: String, value: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(SurfaceElevated, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = MutedText, fontSize = 12.sp)
        Text(value, color = PaperNote, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

private fun runGeminiShort(ctx: Context, prompt: String): String {
    val key = GeminiVision.savedKey(ctx)
    if (key.isBlank()) return "Add your Gemini key in Planner to generate on-device reflections."
    return runCatching {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=$key"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 8000
            readTimeout = 15000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
        val body = JSONObject().put(
            "contents",
            JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))),
        )
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        if (conn.responseCode !in 200..299) return "Gemini returned HTTP ${conn.responseCode}"
        val root = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        root.optJSONArray("candidates")
            ?.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts")
            ?.optJSONObject(0)
            ?.optString("text")
            ?.trim()
            .orEmpty()
            .ifBlank { "No reflection returned." }
    }.getOrElse { "Could not reach Gemini: ${it.localizedMessage ?: "offline"}" }
}
