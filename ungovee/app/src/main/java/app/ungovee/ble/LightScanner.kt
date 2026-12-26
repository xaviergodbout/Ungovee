package app.ungovee.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withTimeoutOrNull

data class FoundLight(
    val device: BluetoothDevice,
    val broadcastName: String,
    val advertisement: Advertisement,
    val rssi: Int,
) {
    val address: String get() = device.address
}

class ScanFailedException(val code: Int) : Exception("Bluetooth scan failed ($code)")

@SuppressLint("MissingPermission") // Callers check the permission first.
class LightScanner(context: Context) {
    private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter

    private fun results(filters: List<ScanFilter>): Flow<ScanResult> = callbackFlow {
        val scanner = adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner
        if (scanner == null) {
            close(ScanFailedException(-1))
            return@callbackFlow
        }
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                trySend(result)
            }

            override fun onScanFailed(errorCode: Int) {
                close(ScanFailedException(errorCode))
            }
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(filters, settings, callback)
        // Stopping throws if Bluetooth was switched off in the meantime.
        awaitClose { runCatching { scanner.stopScan(callback) } }
    }

    /** Every Govee light in range, again each time it broadcasts. */
    fun lights(): Flow<FoundLight> = results(emptyList()).mapNotNull { result ->
        val record = result.scanRecord ?: return@mapNotNull null
        val name = record.deviceName ?: return@mapNotNull null
        val raw = record.manufacturerSpecificData
        val data = buildMap { for (i in 0 until raw.size()) put(raw.keyAt(i), raw.valueAt(i)) }
        Advertisement.parse(name, data)
            ?.takeIf { Advertisement.looksLikeLight(it.model) }
            ?.let { FoundLight(result.device, name, it, result.rssi) }
    }

    /** Waits for one known light to broadcast. */
    suspend fun find(address: String, timeoutMs: Long): BluetoothDevice? = withTimeoutOrNull(timeoutMs) {
        results(listOf(ScanFilter.Builder().setDeviceAddress(address).build())).first().device
    }
}
