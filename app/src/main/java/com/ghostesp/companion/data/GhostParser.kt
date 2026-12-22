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

    /**
     * Parse a BLE device line. Covers `listadv`, `list -airtags`,
     * `bledetect -l` and `blescan -f|-g` outputs: index, MAC, RSSI,
     * name (quoted or trailing), optional vendor / kind token.
     */
    fun parseBleLine(raw: String, defaultKind: BleKind = BleKind.Unknown): BleDevice? {
        val line = stripAnsi(raw).trimEnd()
        if (line.isBlank()) return null

        val idx = leadingIndex.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val mac = macRegex.find(line)?.value?.uppercase() ?: return null
        val rssi = rssiRegex.find(line)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in -110..0 }

        // Try to pick out a quoted name first.
        var name: String? = Regex("[\"']([^\"']{1,80})[\"']").find(line)?.groupValues?.get(1)

        val kind = detectKind(line) ?: defaultKind
        var vendor: String? = detectVendor(line)

        if (name == null) {
            val fields = if ('|' in line) line.split('|').map { it.trim() }
            else line.split(Regex("""\s{2,}|\t""")).map { it.trim() }
            name = fields.asReversed().firstOrNull { f ->
                f.isNotBlank() &&
                    macRegex.find(f) == null &&
                    f.toIntOrNull() == null &&
                    !f.startsWith("-") &&
                    f != "dBm" &&
                    f.uppercase() !in bleKindWords &&
                    f.uppercase() !in bleVendorWords
            }
        }
        if (name != null && macRegex.containsMatchIn(name!!)) name = null

        return BleDevice(
            index = idx,
            name = name?.takeIf { it.isNotBlank() },
            mac = mac,
            rssi = rssi,
            vendor = vendor,
            kind = kind,
        )
    }

    private val bleKindWords = setOf(
        "AIRTAG", "TRACKER", "SKIMMER", "BEACON", "FLIPPER", "GATT", "ADV", "ADVERTISER",
    )
    private val bleVendorWords = setOf(
        "APPLE", "MICROSOFT", "MS", "SAMSUNG", "GOOGLE", "TILE", "CHIPOLO", "FINDMY",
    )

    private fun detectKind(line: String): BleKind? {
        val upper = line.uppercase()
        return when {
            "AIRTAG" in upper || "FINDMY" in upper -> BleKind.AirTag
            "SKIMMER" in upper -> BleKind.Skimmer
            "TRACKER" in upper -> BleKind.Tracker
            "FLIPPER" in upper -> BleKind.Flipper
            "BEACON" in upper -> BleKind.Beacon
            "GATT" in upper -> BleKind.Gatt
            else -> null
        }
    }

    private fun detectVendor(line: String): String? {
        val upper = line.uppercase()
        return when {
            "APPLE" in upper -> "Apple"
            "MICROSOFT" in upper || "MS SWIFT" in upper -> "Microsoft"
            "SAMSUNG" in upper -> "Samsung"
            "GOOGLE" in upper -> "Google"
            "TILE" in upper -> "Tile"
            "CHIPOLO" in upper -> "Chipolo"
            else -> null
        }
    }

    /**
     * Extract an RSSI value from a streaming `trackap` / `tracksta` /
     * `bledetect -t` line. Returns the dBm value in [-110, 0] or null.
     *
     * We require either the line to be short (tracker output tends to be
     * terse) or to mention "dBm" / "rssi" to avoid picking up stray
     * negative numbers from unrelated log lines.
     */
    fun parseRssiLine(raw: String): Int? {
        val line = stripAnsi(raw).trim()
        if (line.isBlank()) return null
        val hasHint = line.length < 80 ||
            line.contains("dBm", ignoreCase = true) ||
            line.contains("rssi", ignoreCase = true)
        if (!hasHint) return null
        val v = rssiRegex.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        return v.takeIf { it in -110..0 }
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
