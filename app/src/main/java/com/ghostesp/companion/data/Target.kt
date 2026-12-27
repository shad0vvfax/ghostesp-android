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
    /** OUI vendor the firmware prints for the station radio. "Unknown" and
     *  "Private address" (MAC randomization) are kept verbatim so we can
     *  show them as-is rather than silently dropping the field. */
    val stationVendor: String? = null,
    /** SSID the firmware prints for the AP the station is associated with.
     *  "(Unknown AP)" when the AP hasn't been seen in the AP scan yet. */
    val apSsid: String? = null,
    /** OUI vendor of the AP radio. Same verbatim treatment as stationVendor. */
    val apVendor: String? = null,
)

/**
 * The Wi-Fi band a channel belongs to.
 *
 * - 2.4 GHz covers channels 1-14 (ch 14 is JP-only).
 * - 5 GHz covers channels 32-196 in the global plan; common US/EU sets are
 *   36/40/44/48 (UNII-1), 52/56/60/64 (UNII-2, DFS), 100-144 (UNII-2E, DFS),
 *   149/153/157/161/165 (UNII-3). The ESP32-C5 and C6 can see every one of
 *   these; the S3, S2 and the classic ESP32 see only 2.4 GHz.
 *
 * `null` for anything outside those ranges (bad parse, Wi-Fi 6 6-GHz channels
 * the chips don't support, etc.).
 */
enum class WifiBand(val label: String) {
    Ghz24("2.4 GHz"),
    Ghz5("5 GHz");

    companion object {
        fun forChannel(channel: Int): WifiBand? = when (channel) {
            in 1..14 -> Ghz24
            in 32..196 -> Ghz5
            else -> null
        }
    }
}

val WifiAp.band: WifiBand? get() = channel?.let { WifiBand.forChannel(it) }
val WifiStation.band: WifiBand? get() = channel?.let { WifiBand.forChannel(it) }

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
