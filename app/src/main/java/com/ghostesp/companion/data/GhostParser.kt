package com.ghostesp.companion.data

/**
 * Tolerant parser for GhostESP's `list -a` and `list -s` output.
 *
 * We don't know the firmware's exact column layout for every build, so we match
 * loosely: pull index, MAC(s), RSSI, channel, security and SSID out of a line
 * using several alternative formats (pipe-separated table, whitespace-separated
 * table, or bracketed `[idx]` list). False positives are managed in the
 * ViewModel by only accepting matches while a listing is actively in progress.
 */
object GhostParser {

    private val macRegex = Regex("[0-9A-Fa-f]{2}(?::[0-9A-Fa-f]{2}){5}")
    private val leadingIndex = Regex("""^\s*\[?(\d{1,4})\]?[\s:.)|-]""")
    private val rssiRegex = Regex("""(-\d{2,3})(?!\d)""")
    private val chRegex = Regex("""(?i)(?:^|\b)ch(?:annel)?\s*[:=]?\s*(\d{1,3})""")
    private val securityWords = setOf(
        "OPEN", "WEP", "WPA", "WPA2", "WPA3",
        "WPA/WPA2", "WPA2/WPA3", "WPA2+WPA3", "WPA-ENT", "WPA2-ENT", "ENT",
        "PSK", "SAE", "OWE",
    )

    fun parseApLine(raw: String): WifiAp? {
        val line = stripAnsi(raw).trimEnd()
        if (line.isBlank()) return null

        val idx = leadingIndex.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val mac = macRegex.find(line)?.value?.uppercase() ?: return null
        val rssi = rssiRegex.find(line)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in -110..0 }
        var channel: Int? = chRegex.find(line)?.groupValues?.get(1)?.toIntOrNull()
        var security: String? = null
        var ssid: String? = null

        val fields = if ('|' in line) line.split('|').map { it.trim() } else emptyList()
        if (fields.isNotEmpty()) {
            security = fields.firstOrNull { it.uppercase() in securityWords }
            if (channel == null) {
                channel = fields.asSequence()
                    .mapNotNull { it.toIntOrNull() }
                    .firstOrNull { it in 1..196 && it != idx && it != rssi }
            }
            ssid = fields.lastOrNull { f ->
                f.isNotBlank() &&
                    macRegex.find(f) == null &&
                    f.toIntOrNull() == null &&
                    f.uppercase() !in securityWords &&
                    !rssiRegex.matches(f)
            }
        } else {
            val parts = line.split(Regex("""\s{2,}|\t""")).map { it.trim() }.filter { it.isNotEmpty() }
            security = parts.firstOrNull { it.uppercase() in securityWords }
            ssid = parts.asReversed().firstOrNull { p ->
                macRegex.find(p) == null &&
                    p.toIntOrNull() == null &&
                    p.uppercase() !in securityWords &&
                    !p.startsWith("-") &&
                    p != "dBm"
            }
        }

        // SSID should not be the MAC itself
        if (ssid != null && macRegex.containsMatchIn(ssid!!)) ssid = null

        return WifiAp(
            index = idx,
            ssid = ssid?.takeIf { it.isNotBlank() },
            bssid = mac,
            rssi = rssi,
            channel = channel,
            security = security?.uppercase(),
        )
    }

    fun parseStationLine(raw: String): WifiStation? {
        val line = stripAnsi(raw).trimEnd()
        if (line.isBlank()) return null

        val idx = leadingIndex.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val macs = macRegex.findAll(line).map { it.value.uppercase() }.toList()
        val mac = macs.getOrNull(0) ?: return null
        val apMac = macs.getOrNull(1)
        val rssi = rssiRegex.find(line)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in -110..0 }
        val channel = chRegex.find(line)?.groupValues?.get(1)?.toIntOrNull()
        return WifiStation(idx, mac, apMac, rssi, channel)
    }

    private fun stripAnsi(s: String): String = s.replace(Regex("""\u001B\[[0-?]*[ -/]*[@-~]"""), "")
}
