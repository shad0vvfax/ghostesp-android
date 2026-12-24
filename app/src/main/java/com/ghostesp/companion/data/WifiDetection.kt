package com.ghostesp.companion.data

enum class WifiDetectionKind(val label: String) {
    Flock("Flock"),
    Pineap("Pineapple"),
}

data class WifiDetection(
    val id: String,              // normalized MAC, used for dedupe + list key
    val kind: WifiDetectionKind,
    val mac: String,
    val rssi: Int?,
    val channel: Int?,
    val label: String,           // method ("oui-flock-mac" / "ssid-pattern") or SSIDs
    val ssid: String?,
    val hits: Int,
    val confidence: String?,     // "HIGH" / "LOW" (flock); null for pineap
    val lastSeen: Long,
)
