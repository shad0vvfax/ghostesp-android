package com.ghostesp.companion.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.ghostesp.companion.data.ObservationKind
import com.ghostesp.companion.data.RawWdObservation

/**
 * Phone-side BLE scanner used in Dual-mode wardriving.
 *
 * The ESP32-S3 has a single 2.4 GHz radio shared between Wi-Fi and BLE;
 * ESP-IDF's SW coex scheduler is fragile when both are driven hard at
 * once, and we couldn't get reliable BLE reports with simultaneous
 * Wi-Fi scanning on-chip. Phones have a dedicated BT chip, so running
 * BLE scan on the phone while the board does Wi-Fi gives true parallel
 * dual capture with no coex concerns.
 *
 * Emits [RawWdObservation] with kind=Ble; the VM stamps the current
 * GPS fix and merges into the same observation map wdstream-sourced
 * observations land in.
 */
class PhoneBleScanner(private val context: Context) {

    private val manager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? = manager?.adapter

    private var callback: ScanCallback? = null

    fun isSupported(): Boolean = adapter != null && context.packageManager
        .hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)

    fun isEnabled(): Boolean = adapter?.isEnabled == true

    /**
     * Returns true if runtime perms needed to call startScan() are held.
     * The caller is expected to request them if this returns false.
     */
    fun hasScanPermission(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val scan = ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN)
            val connect = ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT)
            return scan == PackageManager.PERMISSION_GRANTED &&
                connect == PackageManager.PERMISSION_GRANTED
        }
        // Pre-API-31 BLE scan requires FINE_LOCATION (and legacy BLUETOOTH*
        // perms, which are install-time on these versions).
        return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    }

    /**
     * Start scanning. [onObservation] fires on every advertisement the
     * controller surfaces (duplicate-filtering is off so RSSI updates
     * come through, mirroring the firmware's BLE wardriving behavior).
     * Returns true on success, false if adapter missing / disabled /
     * permission missing.
     */
    @SuppressLint("MissingPermission") // gated by hasScanPermission()
    fun start(onObservation: (RawWdObservation) -> Unit): Boolean {
        if (!isSupported() || !isEnabled() || !hasScanPermission()) return false
        if (callback != null) return true // already running

        val scanner = adapter?.bluetoothLeScanner ?: return false

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            // Phone drivers often batch at LOW_POWER; wardriving wants
            // every advertisement as it arrives for accurate geotagging.
            .setReportDelay(0)
            .build()

        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val mac = result.device?.address?.uppercase() ?: return
                val name = try {
                    // Scan-record name is safer than device.name (the
                    // latter can hit the cache and misreport). device.name
                    // also requires BLUETOOTH_CONNECT on API 31+.
                    result.scanRecord?.deviceName ?: result.device?.name
                } catch (_: SecurityException) { null }
                onObservation(
                    RawWdObservation(
                        tMs = System.currentTimeMillis(),
                        kind = ObservationKind.Ble,
                        mac = mac,
                        name = name?.takeIf { it.isNotBlank() },
                        rssi = result.rssi,
                        channel = null,
                        security = null,
                    )
                )
            }
            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, it) }
            }
            override fun onScanFailed(errorCode: Int) {
                // Swallow: the scanner stops itself on failure and we
                // surface state via hasScanPermission()/isEnabled() on
                // the next start attempt.
            }
        }
        callback = cb
        scanner.startScan(null, settings, cb)
        return true
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        val cb = callback ?: return
        callback = null
        if (!isSupported() || !hasScanPermission()) return
        adapter?.bluetoothLeScanner?.stopScan(cb)
    }
}
