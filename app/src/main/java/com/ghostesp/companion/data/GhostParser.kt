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
    private val bleStatusWords = setOf(
        "CONNECTABLE", "NONCONN", "NON-CONN", "CONN", "WHITE", "FOUND",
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

    /**
     * Extract a GPS fix from a `gpsinfo` line or an embedded wdstream line.
     * Accepts "Lat: 37.123 Lon: -122.456" variants, "lat=... lon=..." pairs,
     * and "37.123,-122.456" bare decimal pairs.
     *
     * NMEA raw sentences are NOT fully parsed — GhostESP emits formatted
     * values for `gpsinfo`.
     */
    fun parseGpsLine(raw: String): GpsFix? {
        val line = stripAnsi(raw).trim()
        if (line.isBlank()) return null

        var lat: Double? = null
        var lon: Double? = null

        val labeled = Regex(
            """(?i)lat(?:itude)?\s*[:=]\s*(-?\d+\.\d+).{0,40}?lon(?:gitude)?\s*[:=]\s*(-?\d+\.\d+)"""
        ).find(line)
        if (labeled != null) {
            lat = labeled.groupValues[1].toDoubleOrNull()
            lon = labeled.groupValues[2].toDoubleOrNull()
        } else {
            val labeledShort = Regex(
                """(?i)\blat\s*[:=]\s*(-?\d+\.\d+).{0,80}?\blon\s*[:=]\s*(-?\d+\.\d+)"""
            ).find(line)
            if (labeledShort != null) {
                lat = labeledShort.groupValues[1].toDoubleOrNull()
                lon = labeledShort.groupValues[2].toDoubleOrNull()
            } else {
                // Bare decimal pair: "37.123, -122.456"
                val bare = Regex("""(-?\d{1,2}\.\d{3,8})[\s,;|]+(-?\d{1,3}\.\d{3,8})""").find(line)
                if (bare != null) {
                    val a = bare.groupValues[1].toDoubleOrNull()
                    val b = bare.groupValues[2].toDoubleOrNull()
                    if (a != null && b != null && a in -90.0..90.0 && b in -180.0..180.0) {
                        lat = a; lon = b
                    }
                }
            }
        }
        if (lat == null || lon == null) return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null

        val sats = Regex("""(?i)sat(?:ellites)?\s*[:=]?\s*(\d{1,2})""").find(line)
            ?.groupValues?.get(1)?.toIntOrNull()
        val alt = Regex("""(?i)alt(?:itude)?\s*[:=]?\s*(-?\d+\.?\d*)""").find(line)
            ?.groupValues?.get(1)?.toDoubleOrNull()
        val speed = Regex("""(?i)speed\s*[:=]?\s*(-?\d+\.?\d*)""").find(line)
            ?.groupValues?.get(1)?.toDoubleOrNull()

        return GpsFix(
            tMs = System.currentTimeMillis(),
            lat = lat,
            lon = lon,
            altM = alt,
            speedMps = speed,
            satellites = sats,
            hasFix = true,
        )
    }

    /**
     * Parse a wdstream observation line. Accepts a few shapes:
     *   "WIFI,AA:BB:CC:DD:EE:FF,SSID,-45,6,WPA2,37.123,-122.123"
     *   "BLE,11:22:33:44:55:66,Name,-67,37.123,-122.123"
     *   "wifi bssid=... ssid=... rssi=-45 ch=6 lat=37.1 lon=-122.1"
     *   "{\"type\":\"wifi\",\"bssid\":\"...\",\"ssid\":\"...\",\"rssi\":-45,\"ch\":6,\"lat\":37.1,\"lon\":-122.1}"
     */
    /**
     * Parse a native `WD:AP` / `WD:BLE` line from GhostESP's wdstream.
     * Example lines (SSID / name are hex-encoded UTF-8):
     *   WD:AP ts=12345 bssid=AA:BB:CC:DD:EE:FF ssid_hex=48656C6C6F rssi=-45 ch=6 auth=WPA2 hidden=0
     *   WD:BLE ts=12345 mac=AA:BB:CC:DD:EE:FF name_hex=4E616D65 rssi=-70 type=random mfg=4C00
     */
    fun parseWdstreamNative(raw: String): RawWdObservation? {
        val line = stripAnsi(raw).trim()
        val isAp = line.startsWith("WD:AP", ignoreCase = true)
        val isBle = line.startsWith("WD:BLE", ignoreCase = true)
        if (!isAp && !isBle) return null

        val fields = line.substringAfter(' ', "").split(' ')
            .mapNotNull {
                val eq = it.indexOf('='); if (eq <= 0) null
                else it.substring(0, eq).lowercase() to it.substring(eq + 1)
            }.toMap()

        val mac = (fields["bssid"] ?: fields["mac"])?.uppercase()?.takeIf {
            macRegex.matches(it)
        } ?: return null
        val rssi = fields["rssi"]?.toIntOrNull()?.takeIf { it in -110..0 }
        val channel = fields["ch"]?.toIntOrNull()
        val auth = fields["auth"]?.uppercase()?.takeIf { it.isNotBlank() }
        val hidden = fields["hidden"] == "1"
        val nameHex = fields["ssid_hex"] ?: fields["name_hex"]
        val name = nameHex?.let { decodeHexUtf8(it) }?.takeIf { it.isNotBlank() && !hidden }

        return RawWdObservation(
            tMs = System.currentTimeMillis(),
            kind = if (isAp) ObservationKind.WifiAp else ObservationKind.Ble,
            mac = mac,
            name = name,
            rssi = rssi,
            channel = channel,
            security = auth,
        )
    }

    private fun decodeHexUtf8(hex: String): String? {
        val clean = hex.trim()
        if (clean.isEmpty() || clean.length % 2 != 0) return null
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(clean[i * 2], 16)
            val lo = Character.digit(clean[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return runCatching { String(out, Charsets.UTF_8) }.getOrNull()
    }

    /**
     * Same as [parseWdstreamLine] but with lat/lon as the caller's business:
     * returns the device + radio fields, leaving GPS to be stamped by the VM
     * from phone-side fixes when the board itself has no GPS.
     */
    fun parseWdstreamLineRaw(raw: String): RawWdObservation? {
        val line = stripAnsi(raw).trim()
        if (line.length < 20) return null
        val mac = macRegex.find(line)?.value?.uppercase() ?: return null

        val kind = when {
            Regex("(?i)\\bwifi\\b|\\bbssid\\b").containsMatchIn(line) -> ObservationKind.WifiAp
            Regex("(?i)\\bsta\\b|\\bstation\\b").containsMatchIn(line) -> ObservationKind.WifiStation
            Regex("(?i)\\bble\\b").containsMatchIn(line) -> ObservationKind.Ble
            Regex("(?i)\\bap\\b").containsMatchIn(line) -> ObservationKind.WifiAp
            else -> ObservationKind.WifiAp
        }

        val rssi = rssiRegex.find(line)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in -110..0 }
        val channel = Regex("""(?i)\bch(?:annel)?\s*[:=]?\s*(\d{1,3})""").find(line)
            ?.groupValues?.get(1)?.toIntOrNull()
        val security = securityWords.firstOrNull { line.uppercase().contains(Regex("\\b${Regex.escape(it)}\\b")) }

        val quotedName = Regex("[\"']([^\"']{1,80})[\"']").find(line)?.groupValues?.get(1)
        val name = quotedName ?: run {
            val fields = line.split(',', '|').map { it.trim() }
            fields.firstOrNull { f ->
                f.isNotBlank() &&
                    macRegex.find(f) == null &&
                    f.toDoubleOrNull() == null &&
                    f.uppercase() !in securityWords &&
                    f.uppercase() !in setOf("WIFI", "WIFIAP", "AP", "STA", "STATION", "BLE") &&
                    Regex("""-?\d+\.\d+""").matches(f).not()
            }
        }
        return RawWdObservation(
            tMs = System.currentTimeMillis(),
            kind = kind,
            mac = mac,
            name = name?.takeIf { it.isNotBlank() },
            rssi = rssi,
            channel = channel,
            security = security?.uppercase(),
        )
    }

    fun parseWdstreamLine(raw: String): WardriveObservation? {
        val line = stripAnsi(raw).trim()
        if (line.length < 20) return null
        val mac = macRegex.find(line)?.value?.uppercase() ?: return null

        val lat: Double
        val lon: Double
        val gpsPair = Regex(
            """(?i)(?:lat(?:itude)?\s*[:=]\s*)?(-?\d{1,2}\.\d{3,8})[\s,;|"]+(?:lon(?:gitude)?\s*[:=]\s*)?(-?\d{1,3}\.\d{3,8})"""
        ).findAll(line).firstOrNull { m ->
            val a = m.groupValues[1].toDoubleOrNull()
            val b = m.groupValues[2].toDoubleOrNull()
            a != null && b != null && a in -90.0..90.0 && b in -180.0..180.0
        } ?: return null
        lat = gpsPair.groupValues[1].toDouble()
        lon = gpsPair.groupValues[2].toDouble()

        val kind = when {
            Regex("(?i)\\bwifi\\b|\\bap\\b|\\bbssid\\b").containsMatchIn(line) -> ObservationKind.WifiAp
            Regex("(?i)\\bsta\\b|\\bstation\\b").containsMatchIn(line) -> ObservationKind.WifiStation
            Regex("(?i)\\bble\\b").containsMatchIn(line) -> ObservationKind.Ble
            else -> ObservationKind.WifiAp
        }

        val rssi = rssiRegex.find(line)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in -110..0 }
        val channel = Regex("""(?i)\bch(?:annel)?\s*[:=]?\s*(\d{1,3})""").find(line)
            ?.groupValues?.get(1)?.toIntOrNull()
        val security = securityWords.firstOrNull { line.uppercase().contains(Regex("\\b${Regex.escape(it)}\\b")) }

        val quotedName = Regex("[\"']([^\"']{1,80})[\"']").find(line)?.groupValues?.get(1)
        val name = quotedName ?: run {
            val fields = line.split(',', '|').map { it.trim() }
            fields.firstOrNull { f ->
                f.isNotBlank() &&
                    macRegex.find(f) == null &&
                    f.toDoubleOrNull() == null &&
                    f.uppercase() !in securityWords &&
                    f.uppercase() !in setOf("WIFI", "WIFIAP", "AP", "STA", "STATION", "BLE") &&
                    Regex("""-?\d+\.\d+""").matches(f).not()
            }
        }

        return WardriveObservation(
            tMs = System.currentTimeMillis(),
            kind = kind,
            id = mac,
            name = name?.takeIf { it.isNotBlank() },
            rssi = rssi,
            channel = channel,
            security = security?.uppercase(),
            lat = lat,
            lon = lon,
        )
    }

    /**
     * Pull a portal filename out of a `listportals` response line.
     * Matches any `.html` / `.htm` filename, optionally preceded by a path.
     */
    fun parsePortalLine(raw: String): String? {
        val line = stripAnsi(raw).trim()
        if (line.isBlank()) return null
        val m = Regex("""([A-Za-z0-9_.\-/]+\.html?)(?!\w)""").find(line) ?: return null
        return m.groupValues[1]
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

    // ── Block-oriented parsing ─────────────────────────────────────────────
    //
    // GhostESP's `list -a` / `list -s` output is a multi-line block per entry:
    //
    //     [0] SSID: TPL-sfx-5,
    //         BSSID: 92:07:1D:6E:36:C4,
    //         RSSI: -64,
    //         Channel: 10,
    //
    // The block parsers below take the lines of ONE entry (already aggregated
    // by the ViewModel) joined with spaces and extract the fields by label.

    fun parseApBlock(joined: String): WifiAp? {
        val line = stripAnsi(joined).trim()
        if (line.isBlank()) return null

        val idx = leadingIndex.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val bssid = Regex("(?i)\\bbssid\\s*[:=]\\s*(${macRegex.pattern})").find(line)
            ?.groupValues?.get(1)?.uppercase()
            ?: macRegex.find(line)?.value?.uppercase()
            ?: return null

        val ssidRaw = Regex("(?i)\\bssid\\s*[:=]\\s*(.+?)(?=\\s*,\\s*(?:bssid|rssi|channel|security)|\\s*,?\\s*$)")
            .find(line)
            ?.groupValues?.get(1)
            ?.trim()
            ?.trimEnd(',', '\'', '"')
            ?.trim('\'', '"')
        val ssid = when {
            ssidRaw.isNullOrBlank() -> null
            ssidRaw.equals("(Hidden)", ignoreCase = true) -> null
            ssidRaw.equals("hidden", ignoreCase = true) -> null
            ssidRaw.equals("(null)", ignoreCase = true) -> null
            else -> ssidRaw
        }

        val rssi = Regex("(?i)\\brssi\\s*[:=]\\s*(-?\\d{1,3})").find(line)
            ?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in -110..0 }
        val channel = Regex("(?i)\\bchannel\\s*[:=]\\s*(\\d{1,3})").find(line)
            ?.groupValues?.get(1)?.toIntOrNull()
        val security = Regex("(?i)\\bsecurity\\s*[:=]\\s*([A-Za-z0-9/+\\-_]+)").find(line)
            ?.groupValues?.get(1)?.uppercase()

        return WifiAp(index = idx, ssid = ssid, bssid = bssid, rssi = rssi, channel = channel, security = security)
    }

    /**
     * Parse one BLE device block (header line + any continuation lines joined
     * with spaces). Handles two shapes:
     *
     *   [0] Advertiser | 64:fe:2c:85:c8:62 | -86 dBm | Connectable | MFG 0x004C Apple
     *
     *   [0] White Flipper Found:  MAC: 3c:c5:71:26:e1:80,  Name: N9el1ite,  RSSI: -53 dBm
     */
    fun parseBleBlock(joined: String, defaultKind: BleKind = BleKind.Unknown): BleDevice? {
        val line = stripAnsi(joined).trim()
        if (line.isBlank()) return null

        val idx = leadingIndex.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val macLabelled = Regex("(?i)\\bmac\\s*[:=]\\s*(${macRegex.pattern})").find(line)
            ?.groupValues?.get(1)
        val mac = (macLabelled ?: macRegex.find(line)?.value)?.uppercase() ?: return null

        val rssiLabelled = Regex("(?i)\\brssi\\s*[:=]?\\s*(-?\\d{1,3})").find(line)
            ?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in -110..0 }
        val rssi = rssiLabelled ?: rssiRegex.find(line)?.groupValues?.get(1)
            ?.toIntOrNull()?.takeIf { it in -110..0 }

        // Explicit Name: label wins.
        var name: String? = Regex("(?i)\\bname\\s*[:=]\\s*([^,|\\n]+?)(?=\\s*[,|]|\\s*$)").find(line)
            ?.groupValues?.get(1)
            ?.trim()
            ?.trimEnd(',')
            ?.trim()

        // Vendor from "MFG 0x#### <Vendor>" pattern, else keyword scan.
        val mfg = Regex("(?i)\\bMFG\\s+0x[0-9A-Fa-f]+(?:\\s+([^|,\\n]+?))?(?=\\s*[|,]|\\s*$)").find(line)
        val vendor = mfg?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() && it.uppercase() !in bleStatusWords }
            ?: detectVendor(line)

        // If still no name, pick the first "|" field that isn't a status /
        // vendor marker / SVC / MFG / dBm / MAC.
        if (name.isNullOrBlank()) {
            val pipeFields = if ('|' in line) line.split('|').drop(1).map { it.trim() } else emptyList()
            name = pipeFields.firstOrNull { f ->
                f.isNotBlank() &&
                    macRegex.find(f) == null &&
                    f.uppercase() !in bleStatusWords &&
                    f.uppercase() !in bleKindWords &&
                    !Regex("^MFG\\s+0x", RegexOption.IGNORE_CASE).containsMatchIn(f) &&
                    !Regex("^SVC\\s+", RegexOption.IGNORE_CASE).containsMatchIn(f) &&
                    !Regex("-?\\d+\\s*dBm", RegexOption.IGNORE_CASE).containsMatchIn(f) &&
                    !Regex("^-?\\d+$").matches(f) &&
                    // iBeacon payload fields like "Major 1 Minor 0" aren't a
                    // device name.
                    !Regex("^(?:Major|Minor)\\s+\\d+", RegexOption.IGNORE_CASE).containsMatchIn(f)
            }
        }
        if (name != null && macRegex.containsMatchIn(name!!)) name = null

        val kind = detectKind(line) ?: defaultKind

        return BleDevice(
            index = idx,
            name = name?.takeIf { it.isNotBlank() },
            mac = mac,
            rssi = rssi,
            vendor = vendor,
            kind = kind,
        )
    }

    /**
     * Parse one station block. Handles two shapes:
     *
     *   [0] MAC: AA:..., AP: BB:..., RSSI: -50, Channel: 6   (classic)
     *
     *   New Station:  Station: 7C:57:58:27:BC:9B,  STA Vendor: Unknown,
     *                 Associated AP: TPL-sfx-5,  AP BSSID: 92:07:1D:6E:36:C4,
     *                 AP Vendor: Unknown                       (scansta live)
     *
     * When no "[N]" index is present, index is returned as -1 so the caller
     * can assign a synthesized one.
     */
    fun parseStationBlock(joined: String): WifiStation? {
        val line = stripAnsi(joined).trim()
        if (line.isBlank()) return null

        val idx = leadingIndex.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: -1

        // Prefer labeled "Station:" / "MAC:" for the client MAC.
        val macMatch = Regex("(?i)\\b(?:station|sta|mac)\\s*[:=]\\s*(${macRegex.pattern})").find(line)
            ?.groupValues?.get(1)
        // Prefer labeled "AP BSSID:" / "AP:" / "BSSID:" for the AP MAC.
        val apMatch = Regex("(?i)\\b(?:ap\\s+bssid|bssid|ap)\\s*[:=]\\s*(${macRegex.pattern})").find(line)
            ?.groupValues?.get(1)

        val macs = macRegex.findAll(line).map { it.value.uppercase() }.toList()
        val mac = (macMatch ?: macs.getOrNull(0))?.uppercase() ?: return null
        val apMac = (apMatch ?: macs.firstOrNull { it.uppercase() != mac })?.uppercase()

        val rssi = Regex("(?i)\\brssi\\s*[:=]\\s*(-?\\d{1,3})").find(line)
            ?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in -110..0 }
        val channel = Regex("(?i)\\bchannel\\s*[:=]\\s*(\\d{1,3})").find(line)
            ?.groupValues?.get(1)?.toIntOrNull()

        // Scansta's newer block prints OUI lookups and the AP SSID. These
        // fields are comma-terminated in the firmware output and every value
        // we want to capture may itself contain commas and spaces (e.g.
        // "Samsung Electronics Co.,Ltd", "Apple, Inc."). Match up to the
        // next labeled field, OR end of string, so vendor strings with their
        // own commas survive intact.
        val labelStop = "(?=,\\s*(?:STA\\s+Vendor|Station\\s+Vendor|Associated\\s+AP|AP\\s+BSSID|BSSID|AP\\s+Vendor|RSSI|Channel)\\s*[:=])|$"
        fun capture(label: String): String? =
            Regex("(?i)\\b$label\\s*[:=]\\s*(.+?)(?:$labelStop)").find(line)
                ?.groupValues?.get(1)
                ?.trim()
                ?.trimEnd(',')
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        val stationVendor = capture("(?:sta|station)\\s+vendor")
        val apSsid = capture("associated\\s+ap")
            ?.removeSurrounding("(", ")")
            ?.takeIf { it.isNotBlank() && !it.equals("Unknown AP", ignoreCase = true) }
        val apVendor = capture("ap\\s+vendor")

        return WifiStation(
            index = idx,
            mac = mac,
            apBssid = apMac,
            rssi = rssi,
            channel = channel,
            stationVendor = stationVendor,
            apSsid = apSsid,
            apVendor = apVendor,
        )
    }

    // ── GhostLink (board-to-board UART link) ───────────────────────────────

    /**
     * Firmware prints `Communication Status: <STATE>` on `commstatus`
     * (cmd_comm.c:handle_comm_status). Returns the state enum or null
     * if this line isn't a status line.
     */
    fun parseGhostLinkStatus(line: String): GhostLinkState? {
        val m = Regex("""(?i)Communication Status:\s*([A-Z_]+)""").find(stripAnsi(line))
            ?: return null
        return GhostLinkState.fromFirmware(m.groupValues[1])
    }

    /**
     * "Discovered peer: NAME" line (esp_comm_manager.c:919). Returns the
     * peer name or null. Peer names look like "ESP_A1B2C3" -- letters,
     * digits, underscore -- we keep whatever the firmware printed.
     */
    fun parseGhostLinkDiscovered(line: String): String? =
        Regex("""(?i)Discovered peer:\s*(\S+)""").find(stripAnsi(line))?.groupValues?.get(1)

    /**
     * "Connecting to peer: NAME" / "Attempting to connect to peer: NAME"
     * -- the firmware emits both wordings from different code paths
     * (esp_comm_manager.c:1877 and cmd_comm.c:54). Match either.
     */
    fun parseGhostLinkConnecting(line: String): String? =
        Regex("""(?i)(?:Attempting to connect|Connecting) to peer:\s*(\S+)""")
            .find(stripAnsi(line))?.groupValues?.get(1)

    /** "Connected to peer. Ready to send commands." (cmd_comm.c:132). */
    fun isGhostLinkConnectedLine(line: String): Boolean =
        Regex("""(?i)Connected to peer\.""").containsMatchIn(stripAnsi(line))

    /** "Disconnected from peer." (cmd_comm.c:143). */
    fun isGhostLinkDisconnectedLine(line: String): Boolean =
        Regex("""(?i)Disconnected from peer""").containsMatchIn(stripAnsi(line))

    internal fun stripAnsi(s: String): String = s
        .replace(Regex("""\u001B\[[0-?]*[ -/]*[@-~]"""), "")
        // Bare ANSI SGR sequences without the ESC byte (seen in GhostESP output
        // when the leading \u001B is dropped by the display layer but the
        // "[0;32m" style tail is still in the stream).
        .replace(Regex("""\[\d+(?:;\d+)*m"""), "")
        // Drop a prompt echo at the start of a line so an embedded
        // "ghost> [1] Advertiser ..." still lets leadingIndex catch [1].
        .replace(Regex("""^\s*ghost>\s*"""), "")
}
