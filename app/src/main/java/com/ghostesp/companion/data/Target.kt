package com.ghostesp.companion.data

data class WifiAp(
    val index: Int,
    val ssid: String?,
    val bssid: String,
    val rssi: Int?,
    val channel: Int?,
    val security: String?,
)

data class WifiStation(
    val index: Int,
    val mac: String,
    val apBssid: String?,
    val rssi: Int?,
    val channel: Int?,
)

/**
 * The attacks we expose from the Targets tab. Each maps directly to a GhostESP
 * `attack -x` flag. Order matches firmware help output.
 */
enum class WifiAttack(val flag: String, val label: String, val needsAp: Boolean, val description: String) {
    Deauth("-d", "Deauth", true, "Deauthenticate stations on selected APs."),
    HandshakeDeauth("-hsd", "Handshake + Deauth", true, "Force handshake capture by deauth."),
    ChannelSwitch("-c", "Channel switch", true, "Force clients to a new channel."),
    EapolLogoff("-e", "EAPOL logoff", true, "Send EAPOL logoff frames."),
    ProbeFlood("-p", "Probe flood", true, "Flood probe requests."),
    BadMsg("-b", "Bad msg", true, "EAPOL key install + zero MIC."),
    AuthFlood("-a", "Auth flood", true, "Flood authentication frames."),
    SaeFlood("-s", "SAE flood", true, "SAE flood (ESP32-C5/C6 only)."),
}
