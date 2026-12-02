package com.calt.focus.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calt.focus.data.Destination
import com.calt.focus.selflog.SelfCollectors
import com.calt.focus.selflog.SelfEntry
import com.calt.focus.selflog.SelfLogStore
import com.calt.focus.selflog.SelfSource
import com.calt.focus.system.ScreenTimeTracker
import com.calt.focus.ui.theme.LimeAccent
import com.calt.focus.ui.theme.MutedText
import com.calt.focus.ui.theme.PaperNote
import com.calt.focus.ui.theme.SurfaceCard
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun permsFor(src: SelfSource): Array<String> = when (src) {
    SelfSource.PLACES -> arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    SelfSource.STEPS -> arrayOf(Manifest.permission.ACTIVITY_RECOGNITION)
    SelfSource.CALENDAR -> arrayOf(Manifest.permission.READ_CALENDAR)
    else -> emptyArray()
}

private fun formatAt(ms: Long): String =
    SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(ms))

@Composable
fun SelfLogScreen(contentPadding: PaddingValues, onNavigate: (Destination) -> Unit) {
    val ctx = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    val entries = remember(version) { SelfLogStore.load(ctx) }
    var status by remember { mutableStateOf("") }

    var energy by remember { mutableIntStateOf(3) }
    var mood by remember { mutableStateOf("") }
    var before by remember { mutableStateOf("") }
    var where by remember { mutableStateOf("") }
    var placeName by remember { mutableStateOf("") }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        status = "Permissions updated"
        version++
    }
    val snapLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bmp: Bitmap? ->
        if (bmp != null) {
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 70, out)
            val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            SelfLogStore.add(
                ctx,
                SelfEntry(SelfLogStore.newId(), SelfSource.SNAP.key, System.currentTimeMillis(), "Snap", "", mapOf("jpg_b64" to b64)),
            )
            status = "Snap saved"
            version++
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 12.dp,
            end = 12.dp,
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text("Self log", color = PaperNote, fontWeight = FontWeight.SemiBold, fontSize = 22.sp)
            Text(
                "Everything here is yours and stays on this phone. The location trail runs by itself once switched on; the other sources read when you tap. Nothing is sent to the PC from here.",
                color = MutedText,
                fontSize = 13.sp,
            )
            if (status.isNotBlank()) {
                Text(status, color = LimeAccent, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }
        item { TrailCard() }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    val text = SelfLogStore.exportText(ctx)
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, text)
                    }
                    ctx.startActivity(Intent.createChooser(send, "Export self log").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }) { Text("Export all") }
                TextButton(onClick = {
                    SelfLogStore.deleteAll(ctx)
                    status = "All self-log data deleted"
                    version++
                }) { Text("Delete everything") }
            }
        }

        SelfSource.entries.forEach { src ->
            item {
                val on = SelfLogStore.isOn(ctx, src)
                val mine = entries.filter { it.source == src.key }
                val perms = permsFor(src)
                val needsPerm = perms.isNotEmpty() && !perms.all { SelfCollectors.has(ctx, it) }
                val needsUsage = (src == SelfSource.UNLOCKS || src == SelfSource.APPFLOW) &&
                    !ScreenTimeTracker.hasUsagePermission(ctx)

                Card(
                    colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(src.label, color = PaperNote, fontWeight = FontWeight.SemiBold)
                                Text(src.hint, color = MutedText, fontSize = 12.sp)
                            }
                            Switch(
                                checked = on,
                                onCheckedChange = {
                                    SelfLogStore.setOn(ctx, src, it)
                                    version++
                                },
                            )
                        }

                        if (on && needsPerm) {
                            OutlinedButton(onClick = { permLauncher.launch(perms) }) { Text("Allow ${src.label.lowercase()}") }
                        }
                        if (on && needsUsage) {
                            OutlinedButton(onClick = { ScreenTimeTracker.openUsageSettings(ctx) }) { Text("Open usage access") }
                        }

                        when (src) {
                            SelfSource.CHECKIN -> {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    (1..5).forEach { n ->
                                        FilterChip(
                                            selected = energy == n,
                                            onClick = { energy = n },
                                            label = { Text("$n") },
                                            enabled = on,
                                        )
                                    }
                                }
                                OutlinedTextField(
                                    value = mood,
                                    onValueChange = { mood = it },
                                    label = { Text("Mood, one word") },
                                    singleLine = true,
                                    enabled = on,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                OutlinedTextField(
                                    value = before,
                                    onValueChange = { before = it },
                                    label = { Text("What happened just before") },
                                    enabled = on,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                OutlinedTextField(
                                    value = where,
                                    onValueChange = { where = it },
                                    label = { Text("Where you were") },
                                    singleLine = true,
                                    enabled = on,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Button(
                                    enabled = on,
                                    onClick = {
                                        val detail = listOf(
                                            "mood: $mood",
                                            "before: $before",
                                            "where: $where",
                                        ).joinToString("\n")
                                        SelfLogStore.add(
                                            ctx,
                                            SelfEntry(
                                                SelfLogStore.newId(),
                                                src.key,
                                                System.currentTimeMillis(),
                                                "Check-in, energy $energy",
                                                detail,
                                                mapOf("energy" to energy.toString()),
                                            ),
                                        )
                                        mood = ""
                                        before = ""
                                        where = ""
                                        status = "Check-in saved"
                                        version++
                                    },
                                ) { Text("Save check-in") }
                            }

                            SelfSource.PLACES -> {
                                OutlinedTextField(
                                    value = placeName,
                                    onValueChange = { placeName = it },
                                    label = { Text("Name this place") },
                                    singleLine = true,
                                    enabled = on,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Button(
                                    enabled = on && placeName.isNotBlank() && !needsPerm,
                                    onClick = {
                                        val loc = SelfCollectors.currentPlace(ctx)
                                        if (loc == null) {
                                            status = "No location fix yet. Open a map app once, then try again."
                                        } else {
                                            SelfLogStore.add(
                                                ctx,
                                                SelfEntry(
                                                    SelfLogStore.newId(),
                                                    src.key,
                                                    System.currentTimeMillis(),
                                                    placeName.trim(),
                                                    "",
                                                    mapOf("lat" to "%.3f".format(loc.first), "lon" to "%.3f".format(loc.second)),
                                                ),
                                            )
                                            placeName = ""
                                            status = "Place saved"
                                            version++
                                        }
                                    },
                                ) { Text("Save this place") }
                            }

                            SelfSource.STEPS -> Button(
                                enabled = on && !needsPerm,
                                onClick = {
                                    SelfCollectors.readSteps(ctx) { total ->
                                        if (total == null) {
                                            status = "No step sensor or permission on this phone"
                                        } else {
                                            SelfLogStore.add(ctx, SelfCollectors.stepsEntry(ctx, total))
                                            status = "Steps read"
                                        }
                                        version++
                                    }
                                },
                            ) { Text("Read steps now") }

                            SelfSource.CALENDAR -> Button(
                                enabled = on && !needsPerm,
                                onClick = {
                                    val items = SelfCollectors.calendarToday(ctx)
                                    items.forEach { SelfLogStore.add(ctx, it) }
                                    status = "${items.size} events read"
                                    version++
                                },
                            ) { Text("Read today's events") }

                            SelfSource.UNLOCKS -> Button(
                                enabled = on && !needsUsage,
                                onClick = {
                                    SelfCollectors.unlocksToday(ctx)?.let { SelfLogStore.add(ctx, it) }
                                    status = "Unlocks counted"
                                    version++
                                },
                            ) { Text("Count unlocks today") }

                            SelfSource.APPFLOW -> Button(
                                enabled = on && !needsUsage,
                                onClick = {
                                    SelfCollectors.appFlowToday(ctx)?.let { SelfLogStore.add(ctx, it) }
                                    status = "App flow read"
                                    version++
                                },
                            ) { Text("Read app flow today") }

                            SelfSource.SNAP -> Button(
                                enabled = on,
                                onClick = { snapLauncher.launch(null) },
                            ) { Text("Take snap") }
                        }

                        Text(
                            if (mine.isEmpty()) "Nothing saved yet" else "${mine.size} saved · last ${formatAt(mine.first().at)}",
                            color = MutedText,
                            fontSize = 12.sp,
                        )
                        mine.take(5).forEach { e ->
                            val bmp = remember(e.id) {
                                e.extra["jpg_b64"]?.let { b64 ->
                                    val bytes = Base64.decode(b64, Base64.NO_WRAP)
                                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                                }
                            }
                            Column(Modifier.fillMaxWidth()) {
                                Text(
                                    "${formatAt(e.at)} · ${e.title}",
                                    color = PaperNote,
                                    fontSize = 13.sp,
                                )
                                if (e.detail.isNotBlank()) {
                                    Text(e.detail, color = MutedText, fontSize = 12.sp)
                                }
                                if (bmp != null) {
                                    Image(bmp, contentDescription = "Snap", modifier = Modifier.size(120.dp))
                                }
                            }
                        }
                        TextButton(onClick = {
                            SelfLogStore.deleteSource(ctx, src)
                            status = "${src.label} data deleted"
                            version++
                        }) { Text("Delete ${src.label.lowercase()} data") }
                    }
                }
            }
        }
    }
}
