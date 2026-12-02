package com.calt.focus.ui.screens

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.calt.focus.data.CaltHubClient
import com.calt.focus.data.FoodHit
import com.calt.focus.data.GeminiVision
import com.calt.focus.data.NutriMeal
import com.calt.focus.data.PhotoGuess
import com.calt.focus.data.QuickFood
import com.calt.focus.ui.CaltUiState
import com.calt.focus.ui.theme.FocusLine
import com.calt.focus.ui.theme.FocusTeal
import com.calt.focus.ui.theme.LimeAccent
import com.calt.focus.ui.theme.MutedText
import com.calt.focus.ui.theme.PaperNote
import com.calt.focus.ui.theme.SurfaceCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

private const val KCAL_GOAL = 2200
private const val PROTEIN_GOAL = 100f

private fun loadThumb(file: File): ImageBitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    var sample = 1
    while (bounds.outWidth / sample > 900) sample *= 2
    BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}.getOrNull()

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NutriNodeScreen(
    state: CaltUiState,
    contentPadding: PaddingValues,
    onToggleReminders: (Boolean) -> Unit,
    onRequestNotifications: () -> Unit,
    onTestPing: () -> Unit,
    onLogFood: (QuickFood, Int) -> Unit,
    onDeleteMeal: (NutriMeal) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var apiKey by remember { mutableStateOf(GeminiVision.savedKey(ctx)) }
    var askKey by remember { mutableStateOf(false) }
    var keyDraft by remember { mutableStateOf("") }
    var afterKey by remember { mutableStateOf<(() -> Unit)?>(null) }

    var photo by remember { mutableStateOf<File?>(null) }
    var pendingFile by remember { mutableStateOf<File?>(null) }
    var busy by remember { mutableStateOf(false) }
    var photoStatus by remember { mutableStateOf("") }
    var guesses by remember { mutableStateOf<List<PhotoGuess>>(emptyList()) }

    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<FoodHit>>(emptyList()) }
    var searched by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }

    fun analyze(file: File) {
        photo = file
        busy = true
        guesses = emptyList()
        photoStatus = "Reading your plate…"
        scope.launch {
            GeminiVision.analyzeFood(apiKey, file)
                .onSuccess { list ->
                    guesses = list
                    photoStatus = if (list.isEmpty()) "No food found. Try a closer, brighter photo." else "Check the grams, then log."
                }
                .onFailure { e -> photoStatus = e.message ?: "Gemini request failed" }
            busy = false
        }
    }

    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = pendingFile
        if (ok && f != null && f.exists() && f.length() > 0) {
            analyze(f)
        } else {
            photoStatus = "Photo cancelled"
        }
    }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val f = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(ctx.cacheDir, "meals").apply { mkdirs() }
                    val out = File(dir, "pick_${System.currentTimeMillis()}.jpg")
                    ctx.contentResolver.openInputStream(uri)?.use { input -> out.outputStream().use { input.copyTo(it) } }
                    out
                }.getOrNull()
            }
            if (f != null) {
                analyze(f)
            } else {
                photoStatus = "Couldn't read that photo"
            }
        }
    }

    fun withKey(action: () -> Unit) {
        if (apiKey.isBlank()) {
            afterKey = action
            askKey = true
        } else {
            action()
        }
    }

    val openCamera = {
        withKey {
            val dir = File(ctx.cacheDir, "meals").apply { mkdirs() }
            val f = File(dir, "meal_${System.currentTimeMillis()}.jpg")
            pendingFile = f
            takePhoto.launch(FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f))
        }
    }
    val openGallery = {
        withKey { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    }

    fun runSearch() {
        val q = query.trim()
        if (q.isEmpty()) return
        scope.launch {
            val remote = CaltHubClient.searchFoods(state.hubConfig, q)
            hits = remote.ifEmpty {
                CaltHubClient.quickFoods
                    .filter { it.name.contains(q, ignoreCase = true) }
                    .map { FoodHit("local-${it.name}", it.name, 100, it.kcalPer100g.toFloat(), it.proteinPer100g) }
            }
            searched = true
        }
    }

    val thumb by produceState<ImageBitmap?>(null, photo) {
        value = photo?.let { f -> withContext(Dispatchers.IO) { loadThumb(f) } }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 12.dp,
            end = 12.dp,
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Today: ring + protein bar
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(SurfaceCard, RoundedCornerShape(20.dp))
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val kcal = state.totalKcalToday
                val frac = (kcal / KCAL_GOAL.toFloat()).coerceIn(0f, 1f)
                Box(Modifier.size(104.dp), contentAlignment = Alignment.Center) {
                    val track = FocusLine
                    val fill = if (kcal > KCAL_GOAL) Color(0xFFEA4335) else LimeAccent
                    Canvas(Modifier.size(104.dp)) {
                        val stroke = 11.dp.toPx()
                        val inset = stroke / 2
                        val arcSize = Size(size.width - stroke, size.height - stroke)
                        drawArc(track, -90f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                        drawArc(fill, -90f, 360f * frac, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("$kcal", color = PaperNote, fontWeight = FontWeight.Bold, fontSize = 22.sp)
                        Text("of $KCAL_GOAL kcal", color = MutedText, fontSize = 10.sp)
                    }
                }
                Column(Modifier.weight(1f).padding(start = 16.dp)) {
                    Text("Today", color = MutedText, fontSize = 12.sp)
                    val p = state.totalProteinToday
                    Text(
                        String.format(Locale.US, "%.0f g protein", p),
                        color = PaperNote,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 17.sp,
                    )
                    Box(
                        Modifier.padding(top = 6.dp).fillMaxWidth().height(8.dp)
                            .background(FocusLine, RoundedCornerShape(4.dp)),
                    ) {
                        Box(
                            Modifier.fillMaxWidth((p / PROTEIN_GOAL).coerceIn(0.02f, 1f)).height(8.dp)
                                .background(FocusTeal, RoundedCornerShape(4.dp)),
                        )
                    }
                    Text(
                        "${state.meals.size} item${if (state.meals.size == 1) "" else "s"} logged",
                        color = MutedText,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    if (state.lastActionMessage.isNotBlank()) {
                        Text(state.lastActionMessage, color = LimeAccent, fontSize = 11.sp, maxLines = 2)
                    }
                }
            }
        }

        // Camera first
        item {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(SurfaceCard)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = openCamera,
                        enabled = !busy,
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = LimeAccent, contentColor = Color.Black),
                        contentPadding = PaddingValues(vertical = 18.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.PhotoCamera, null, modifier = Modifier.size(26.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("Snap meal", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    }
                    OutlinedButton(
                        onClick = openGallery,
                        enabled = !busy,
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(vertical = 18.dp, horizontal = 16.dp),
                    ) {
                        Icon(Icons.Default.PhotoLibrary, "Pick from gallery")
                    }
                }
                Text(
                    if (apiKey.isBlank()) "Gemini reads the photo and guesses food and grams. You'll be asked for your key once." else
                        "Gemini guesses food and grams. Always check the grams before logging.",
                    color = MutedText,
                    fontSize = 11.sp,
                )
                thumb?.let { img ->
                    Box {
                        Image(
                            img,
                            contentDescription = "Meal photo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(14.dp)),
                        )
                        if (busy) {
                            Box(
                                Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(14.dp))
                                    .background(Color.Black.copy(alpha = 0.45f)),
                                contentAlignment = Alignment.Center,
                            ) { CircularProgressIndicator(color = LimeAccent) }
                        } else {
                            IconButton(
                                onClick = { photo = null; guesses = emptyList(); photoStatus = "" },
                                modifier = Modifier.align(Alignment.TopEnd),
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    "Clear photo",
                                    tint = Color.White,
                                    modifier = Modifier.background(Color.Black.copy(alpha = 0.5f), CircleShape).padding(4.dp),
                                )
                            }
                        }
                    }
                }
                if (photoStatus.isNotBlank()) Text(photoStatus, color = LimeAccent, fontSize = 12.sp)
                guesses.forEach { g -> GuessRow(g, onLogFood) }
                if (guesses.size > 1) {
                    TextButton(onClick = {
                        guesses.forEach { g -> onLogFood(QuickFood(g.name, g.kcalPer100g, g.proteinPer100g), g.grams) }
                        guesses = emptyList()
                        photoStatus = "Logged all"
                    }) { Text("Log all as guessed") }
                }
            }
        }

        // Search
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text("Search food: rice, dal, egg…") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = ""; hits = emptyList(); searched = false }) {
                            Icon(Icons.Default.Close, "Clear")
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { runSearch() }),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            if (searched && hits.isEmpty()) {
                Text("No matches.", color = MutedText, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }
        items(hits, key = { "hit-" + it.id }) { hit ->
            val food = QuickFood(hit.name, hit.kcalPer100g.roundToInt(), hit.proteinPer100g)
            Row(
                Modifier.fillMaxWidth().background(SurfaceCard, RoundedCornerShape(14.dp)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(hit.name, color = PaperNote, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${food.kcalPer100g} kcal · ${String.format(Locale.US, "%.1f", hit.proteinPer100g)} g protein / 100 g",
                        color = MutedText,
                        fontSize = 11.sp,
                    )
                }
                TextButton(onClick = { onLogFood(food, 100) }) { Text("100 g") }
                if (hit.defaultServingG != 100) {
                    TextButton(onClick = { onLogFood(food, hit.defaultServingG) }) { Text("${hit.defaultServingG} g") }
                }
            }
        }

        // Quick add
        item {
            Text("Quick add · 100 g", color = MutedText, fontSize = 12.sp)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(top = 4.dp),
            ) {
                CaltHubClient.quickFoods.forEach { food ->
                    AssistChip(onClick = { onLogFood(food, 100) }, label = { Text(food.name) })
                }
            }
        }

        // Today's meals grouped by type
        item { Text("Today's meals", color = PaperNote, fontWeight = FontWeight.SemiBold, fontSize = 17.sp) }
        if (state.meals.isEmpty()) {
            item { Text("Nothing logged yet. Snap your next plate.", color = MutedText, fontSize = 13.sp) }
        } else {
            state.meals.groupBy { it.mealType.ifBlank { "meal" } }.forEach { (type, list) ->
                item(key = "type-$type") {
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                        Text(type.replaceFirstChar { it.uppercase() }, color = LimeAccent, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text("${list.sumOf { it.kcal }} kcal", color = MutedText, fontSize = 12.sp)
                    }
                }
                items(list, key = { "meal-" + it.id }) { meal ->
                    Row(
                        Modifier.fillMaxWidth().background(SurfaceCard, RoundedCornerShape(14.dp))
                            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(meal.foodName, color = PaperNote, fontWeight = FontWeight.Medium)
                            Text(
                                "${meal.grams} g · ${String.format(Locale.US, "%.0f", meal.proteinG)} g protein · ${meal.loggedAt}",
                                color = MutedText,
                                fontSize = 11.sp,
                            )
                        }
                        Text("${meal.kcal}", color = PaperNote, fontWeight = FontWeight.Bold)
                        IconButton(onClick = { onDeleteMeal(meal) }) { Icon(Icons.Default.Close, "Remove", tint = MutedText) }
                    }
                }
            }
        }

        // Settings, tucked away
        item {
            Row(
                Modifier.fillMaxWidth().clickable { showSettings = !showSettings }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Reminders and key", color = MutedText, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Icon(if (showSettings) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, tint = MutedText)
            }
            if (showSettings) {
                Column(
                    Modifier.fillMaxWidth().background(SurfaceCard, RoundedCornerShape(14.dp)).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Meal reminders", color = PaperNote)
                            Text("07:00, 13:00, 17:00, 20:30", color = MutedText, fontSize = 11.sp)
                        }
                        Switch(checked = state.nutriRemindersArmed, onCheckedChange = onToggleReminders)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!state.hasNotificationPermission) {
                            OutlinedButton(onClick = onRequestNotifications) { Text("Allow notifications") }
                        }
                        OutlinedButton(onClick = onTestPing) { Text("Test ping") }
                    }
                    Text(
                        if (apiKey.isBlank()) "No Gemini key saved." else "Gemini key saved, encrypted on this phone.",
                        color = MutedText,
                        fontSize = 12.sp,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { afterKey = null; askKey = true }) {
                            Text(if (apiKey.isBlank()) "Add key" else "Replace key")
                        }
                        if (apiKey.isNotBlank()) {
                            TextButton(onClick = { GeminiVision.clearKey(ctx); apiKey = "" }) { Text("Remove key") }
                        }
                    }
                }
            }
        }
    }

    if (askKey) {
        AlertDialog(
            onDismissRequest = { askKey = false },
            title = { Text("Gemini API key") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Get one free at aistudio.google.com → Get API key. It's encrypted with this phone's keystore and never leaves it except to call Gemini.")
                    OutlinedTextField(
                        value = keyDraft,
                        onValueChange = { keyDraft = it },
                        singleLine = true,
                        label = { Text("AIza…") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = keyDraft.isNotBlank(),
                    onClick = {
                        if (GeminiVision.saveKey(ctx, keyDraft)) {
                            apiKey = keyDraft.trim()
                            keyDraft = ""
                            askKey = false
                            afterKey?.invoke()
                            afterKey = null
                        } else {
                            photoStatus = "Could not save the key on this phone"
                            askKey = false
                        }
                    },
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { askKey = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun GuessRow(g: PhotoGuess, onLogFood: (QuickFood, Int) -> Unit) {
    var grams by remember(g) { mutableStateOf(g.grams.toString()) }
    var logged by remember(g) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().background(FocusLine.copy(alpha = 0.35f), RoundedCornerShape(12.dp)).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(g.name, color = PaperNote, fontWeight = FontWeight.SemiBold)
            val gi = grams.toIntOrNull() ?: g.grams
            Text(
                "${(g.kcalPer100g * gi / 100f).roundToInt()} kcal · ${(g.confidence * 100).toInt()}% sure",
                color = MutedText,
                fontSize = 11.sp,
            )
        }
        OutlinedTextField(
            value = grams,
            onValueChange = { v -> grams = v.filter { it.isDigit() }.take(4) },
            singleLine = true,
            suffix = { Text("g") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.width(92.dp),
        )
        TextButton(
            enabled = !logged,
            onClick = {
                onLogFood(QuickFood(g.name, g.kcalPer100g, g.proteinPer100g), grams.toIntOrNull() ?: g.grams)
                logged = true
            },
        ) { Text(if (logged) "Done" else "Log") }
    }
}
