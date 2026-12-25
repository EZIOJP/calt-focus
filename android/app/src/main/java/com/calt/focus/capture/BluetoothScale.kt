package com.calt.focus.capture

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal data class NearbyDevice(val device: BluetoothDevice, val label: String, val signal: Int)

/** Foreground device discovery and the Bluetooth SIG Weight Scale profile. */
internal object BluetoothScale {
    val permissions = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    private val weightScale = UUID.fromString("0000181d-0000-1000-8000-00805f9b34fb")
    private val weightMeasurement = UUID.fromString("00002a9d-0000-1000-8000-00805f9b34fb")
    private val bodyCompositionService = UUID.fromString("0000181b-0000-1000-8000-00805f9b34fb")
    private val bodyCompositionMeasurement = UUID.fromString("00002a9c-0000-1000-8000-00805f9b34fb")
    private val clientConfiguration = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    @SuppressLint("MissingPermission")
    suspend fun scan(context: Context): List<NearbyDevice> {
        val bluetooth = context.getSystemService(BluetoothManager::class.java)?.adapter
        val scanner = bluetooth?.bluetoothLeScanner ?: error("Turn on Bluetooth and try again.")
        val found = ConcurrentHashMap<String, NearbyDevice>()
        val failure = CompletableDeferred<Int>()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (!result.isConnectable) return
                val name = result.scanRecord?.deviceName ?: result.device.name
                val suffix = result.device.address.takeLast(5)
                found[result.device.address] = NearbyDevice(
                    result.device, "${name ?: "Unnamed device"} · $suffix", result.rssi,
                )
            }

            override fun onScanFailed(errorCode: Int) {
                failure.complete(errorCode)
            }
        }
        scanner.startScan(callback)
        try {
            val errorCode = withTimeoutOrNull(6_000) { failure.await() }
            check(errorCode == null) { "Bluetooth scan failed. Try again." }
        } finally {
            runCatching { scanner.stopScan(callback) }
        }
        return found.values.sortedByDescending { it.signal }.take(24)
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    suspend fun read(context: Context, device: BluetoothDevice, preferComposition: Boolean): WeightReading {
        val result = CompletableDeferred<WeightReading>()
        val composition = ScaleMeasurementDecoder.BodyComposition()
        fun fail(message: String) {
            result.completeExceptionally(IllegalStateException(message))
        }
        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                    fail("The device disconnected. Wake it and try again.")
                } else if (newState == BluetoothProfile.STATE_CONNECTED && !gatt.discoverServices()) {
                    fail("Could not read this device’s Bluetooth services.")
                }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    fail("Could not read this device’s Bluetooth services.")
                    return
                }
                val body = gatt.getService(bodyCompositionService)?.getCharacteristic(bodyCompositionMeasurement)
                val weight = gatt.getService(weightScale)?.getCharacteristic(weightMeasurement)
                val characteristic = if (preferComposition) body else weight
                if (characteristic == null) {
                    val services = gatt.services.take(10).joinToString("\n") { service ->
                        val values = service.characteristics.take(8).joinToString(", ") { it.uuid.toString() }
                        "${service.uuid}: $values"
                    }
                    val profile = if (preferComposition) "body composition" else "weight"
                    val hint = if (preferComposition && weight != null)
                        " Scan again with Prefer body composition off to read weight." else ""
                    fail("No standard $profile characteristic.$hint\nBluetooth services and characteristics:\n$services")
                    return
                }
                val descriptor = characteristic.getDescriptor(clientConfiguration)
                if (descriptor == null || !gatt.setCharacteristicNotification(characteristic, true)) {
                    fail("The scale did not expose measurement indications.")
                    return
                }
                val enabled = if (Build.VERSION.SDK_INT >= 33) {
                    gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_INDICATION_VALUE) == 0
                } else {
                    descriptor.value = BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                    gatt.writeDescriptor(descriptor)
                }
                if (!enabled) fail("Could not subscribe to the scale’s measurements.")
            }

            override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) fail("The scale rejected the measurement subscription.")
            }

            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
            ) {
                val decoded = when (characteristic.uuid) {
                    bodyCompositionMeasurement -> composition.accept(value)
                    weightMeasurement -> ScaleMeasurementDecoder.weight(value)
                    else -> null
                } ?: return
                result.complete(
                    WeightReading(UUID.randomUUID().toString(), Instant.now(), decoded.kilograms,
                        "bluetooth", decoded.metrics),
                )
            }

            @Deprecated("Uses the value snapshot on Android 12")
            override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                if (Build.VERSION.SDK_INT < 33) {
                    characteristic.value?.let { onCharacteristicChanged(gatt, characteristic, it) }
                }
            }
        }
        val gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            ?: error("Could not connect to the selected device.")
        try {
            return withTimeoutOrNull(35_000) { result.await() }
                ?: error("No complete measurement arrived. Wake the scale and try again. If the scale exposes weight separately, scan with Prefer body composition off.")
        } finally {
            runCatching { gatt.disconnect() }
            runCatching { gatt.close() }
        }
    }

}
