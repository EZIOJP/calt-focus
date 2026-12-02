package com.calt.focus.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calt.focus.selflog.LocationTrail
import com.calt.focus.selflog.TrailStay
import com.calt.focus.ui.theme.LimeAccent
import com.calt.focus.ui.theme.MutedText
import com.calt.focus.ui.theme.PaperNote
import com.calt.focus.ui.theme.SurfaceCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private data class TrailView(val total: Int, val lastAt: Long?, val today: List<TrailStay>)

@Composable
fun TrailCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    var on by remember { mutableStateOf(LocationTrail.isOn(ctx)) }
    var status by remember { mutableStateOf("") }
    val view by produceState(TrailView(0, null, emptyList()), version) {
        value = withContext(Dispatchers.IO) {
            val pts = LocationTrail.load(ctx)
            val midnight = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
            }.timeInMillis
            TrailView(
                total = pts.size,
                lastAt = pts.lastOrNull()?.at,
                today = LocationTrail.stays(pts.filter { it.at >= midnight }, LocationTrail.namedPlaces(ctx)).reversed(),
            )
        }
    }
    val clock = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    val bgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        status = if (granted) "Background location allowed" else "Choose \"Allow all the time\" so the trail runs while the app is closed"
        version++
    }
    val fgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.any { it }) {
            LocationTrail.setOn(ctx, true)
            on = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !LocationTrail.hasBackground(ctx)) {
                bgLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            }
        } else {
            status = "Location permission is needed for the trail"
        }
        version++
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Location trail", color = PaperNote, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Automatic. One fix about every 15 minutes, grouped into stays. Encrypted on this phone only.",
                        color = MutedText,
                        fontSize = 12.sp,
                    )
                }
                Switch(
                    checked = on,
                    onCheckedChange = { want ->
                        if (want && !LocationTrail.hasForeground(ctx)) {
                            fgLauncher.launch(
                                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                            )
                        } else {
                            LocationTrail.setOn(ctx, want)
                            on = want
                            if (want && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !LocationTrail.hasBackground(ctx)) {
                                bgLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                            }
                        }
                    },
                )
            }
            if (on && !LocationTrail.hasBackground(ctx)) {
                OutlinedButton(onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        bgLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                    }
                }) { Text("Allow location all the time") }
            }
            Text(
                "${view.total} fixes saved" + (view.lastAt?.let { " · last at ${clock.format(Date(it))}" } ?: ""),
                color = MutedText,
                fontSize = 12.sp,
            )
            if (status.isNotBlank()) Text(status, color = LimeAccent, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    status = "Getting a fix…"
                    scope.launch {
                        val p = withContext(Dispatchers.IO) { LocationTrail.captureNow(ctx) }
                        status = if (p == null) "No location yet. Turn on location and try again." else "Saved (±${p.accuracyM.toInt()} m)"
                        version++
                    }
                }) { Text("Log now") }
                TextButton(onClick = {
                    scope.launch {
                        val csv = withContext(Dispatchers.IO) { LocationTrail.exportCsv(ctx) }
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/csv"
                            putExtra(Intent.EXTRA_TEXT, csv)
                        }
                        ctx.startActivity(Intent.createChooser(send, "Export trail").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }) { Text("Export") }
                TextButton(onClick = {
                    LocationTrail.clear(ctx)
                    status = "Trail deleted"
                    version++
                }) { Text("Delete") }
            }
            if (view.today.isNotEmpty()) {
                Text("Today", color = PaperNote, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                view.today.take(12).forEach { s ->
                    val label = s.place ?: "%.4f, %.4f".format(s.lat, s.lon)
                    Text(
                        "${clock.format(Date(s.start))}–${clock.format(Date(s.end))}  ·  $label",
                        color = if (s.place != null) LimeAccent else PaperNote,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val uri = Uri.parse("geo:${s.lat},${s.lon}?q=${s.lat},${s.lon}")
                                runCatching {
                                    ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                }
                            }
                            .padding(vertical = 2.dp),
                    )
                }
            }
        }
    }
}
