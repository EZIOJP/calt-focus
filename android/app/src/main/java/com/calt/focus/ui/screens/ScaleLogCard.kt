package com.calt.focus.ui.screens

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.core.content.ContextCompat
import com.calt.focus.capture.BluetoothScale
import com.calt.focus.capture.HealthConnectSync
import com.calt.focus.capture.NearbyDevice
import com.calt.focus.capture.ScaleLog
import com.calt.focus.data.CaltHubClient
import com.calt.focus.data.HubConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ScaleLogCard(config: HubConfig) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var readings by remember { mutableStateOf(ScaleLog.read(context)) }
    var weight by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var devices by remember { mutableStateOf<List<NearbyDevice>>(emptyList()) }
    var preferComposition by remember { mutableStateOf(true) }
    val dateFormat = remember { DateTimeFormatter.ofPattern("MMM d, HH:mm").withZone(ZoneId.systemDefault()) }

    fun perform(action: suspend () -> Unit) {
        busy = true
        status = ""
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status = error.message ?: "Could not update the weight log."
            } finally {
                busy = false
            }
        }
    }

    suspend fun importReadings() {
        val imported = ScaleLog.importHealthConnect(context)
        readings = withContext(Dispatchers.IO) { ScaleLog.store(context, imported) }
        status = if (imported.isEmpty()) "No weight readings found in Health Connect in the last 30 days."
        else "Imported ${imported.size} readings. Repeat imports update the same entries."
    }

    val permission = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        if (ScaleLog.weightPermission in it) perform { importReadings() }
        else status = "Weight access was not granted. You can still save a reading manually."
    }

    suspend fun scanDevices() {
        devices = emptyList()
        status = "Scanning for nearby devices…"
        devices = BluetoothScale.scan(context)
        status = if (devices.isEmpty()) "No devices found. Wake your scale and try again."
        else "Choose your device. Only connect to hardware you own."
    }
    val bluetoothPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (BluetoothScale.permissions.all { grants[it] == true }) perform { scanDevices() }
        else status = "Allow Nearby devices to scan for your scale."
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Scale readings", style = MaterialTheme.typography.titleMedium)
            Text("Connect a Bluetooth scale, import from Health Connect, or enter a weight.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = weight,
                onValueChange = { weight = it },
                label = { Text("Weight in kg") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                enabled = !busy,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow {
                TextButton(enabled = !busy, onClick = {
                    if (Build.VERSION.SDK_INT < 31) {
                        status = "Bluetooth discovery in CALT requires Android 12 or later."
                    } else if (BluetoothScale.permissions.all {
                            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
                        }) {
                        perform { scanDevices() }
                    } else {
                        bluetoothPermission.launch(BluetoothScale.permissions)
                    }
                }) { Text("Scan Bluetooth") }
                TextButton(enabled = !busy && weight.isNotBlank(), onClick = {
                    perform {
                        val kg = weight.trim().replace(',', '.').toDoubleOrNull()
                            ?: throw IllegalArgumentException("Enter weight in kilograms.")
                        val reading = ScaleLog.manual(kg)
                        readings = withContext(Dispatchers.IO) { ScaleLog.store(context, listOf(reading)) }
                        weight = ""
                        status = "Saved on this phone."
                    }
                }) { Text("Save") }
                TextButton(enabled = !busy, onClick = {
                    perform {
                        if (!HealthConnectSync.isAvailable(context)) {
                            status = "Health Connect is unavailable on this phone."
                        } else {
                            val client = HealthConnectClient.getOrCreate(context)
                            if (ScaleLog.weightPermission in client.permissionController.getGrantedPermissions()) {
                                importReadings()
                            } else {
                                permission.launch(setOf(ScaleLog.weightPermission))
                            }
                        }
                    }
                }) { Text("Import weight") }
                TextButton(enabled = !busy && readings.isNotEmpty(), onClick = {
                    perform {
                        status = if (CaltHubClient.syncScaleLog(config, readings)) "Synced to your PC."
                        else "PC sync failed. The readings are still saved on this phone."
                    }
                }) { Text("Sync to PC") }
            }
            if (status.isNotEmpty()) SelectionContainer {
                Text(status, style = MaterialTheme.typography.bodySmall)
            }
            if (devices.isNotEmpty()) {
                FlowRow {
                    Text("Prefer body composition", modifier = Modifier.padding(end = 8.dp))
                    Switch(checked = preferComposition, onCheckedChange = { preferComposition = it }, enabled = !busy)
                }
            }
            devices.forEach { nearby ->
                TextButton(enabled = !busy, onClick = {
                    perform {
                        devices = emptyList()
                        status = "Connecting. Step on the scale when it’s ready."
                        val reading = BluetoothScale.read(context, nearby.device, preferComposition)
                        readings = withContext(Dispatchers.IO) { ScaleLog.store(context, listOf(reading)) }
                        status = if (reading.metrics.containsKey("body_fat_percent"))
                            "Body composition saved on this phone." else "Weight saved on this phone."
                    }
                }) { Text(nearby.label) }
            }
            readings.take(5).forEach { reading ->
                val kg = reading.kilograms?.let { String.format(Locale.getDefault(), "%.2f kg", it) }
                val source = when (reading.source) {
                    "health_connect" -> "Health Connect"
                    "bluetooth" -> "Bluetooth"
                    else -> "Manual"
                }
                Text(listOfNotNull(kg, dateFormat.format(reading.measuredAt), source).joinToString(" · "))
                reading.metrics.forEach metric@{ (key, value) ->
                    val label = metricLabels[key] ?: return@metric
                    Text(
                        "$label ${String.format(Locale.getDefault(), "%.2f", value)}${metricUnits[key].orEmpty()}",
                        style = MaterialTheme.typography.bodySmall,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private val metricLabels = mapOf(
    "body_fat_percent" to "Body fat", "muscle_percent" to "Muscle", "muscle_kg" to "Muscle mass",
    "fat_free_kg" to "Fat-free mass", "soft_lean_kg" to "Soft lean mass", "body_water_kg" to "Body water",
    "basal_metabolism_kj" to "Basal metabolism", "impedance_ohm" to "Impedance", "bmi" to "BMI", "height_m" to "Height",
)
private val metricUnits = mapOf(
    "body_fat_percent" to "%", "muscle_percent" to "%", "muscle_kg" to " kg", "fat_free_kg" to " kg",
    "soft_lean_kg" to " kg", "body_water_kg" to " kg", "basal_metabolism_kj" to " kJ",
    "impedance_ohm" to " Ω", "height_m" to " m",
)
