package com.ghostesp.companion.data

enum class ObservationKind(val label: String) {
    WifiAp("Wi-Fi AP"),
    WifiStation("Wi-Fi station"),
    Ble("BLE"),
}

data class GpsFix(
    val tMs: Long,
    val lat: Double,
    val lon: Double,
    val altM: Double? = null,
    val speedMps: Double? = null,
    val satellites: Int? = null,
    val hasFix: Boolean = true,
)

data class WardriveObservation(
    val tMs: Long,
    val kind: ObservationKind,
    val id: String,              // MAC / BSSID, uppercase
    val name: String?,           // SSID or BLE advertised name
    val rssi: Int?,
    val channel: Int?,
    val security: String?,
    val lat: Double,
    val lon: Double,
)

/** An ungeolocated wdstream row; the VM stamps the fix on it. */
data class RawWdObservation(
    val tMs: Long,
    val kind: ObservationKind,
    val mac: String,
    val name: String?,
    val rssi: Int?,
    val channel: Int?,
    val security: String?,
)
