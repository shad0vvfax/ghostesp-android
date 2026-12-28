package com.ghostesp.companion.vm

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ghostesp.companion.data.BleDevice
import com.ghostesp.companion.data.BleKind
import com.ghostesp.companion.data.BleSpamType
import com.ghostesp.companion.data.GhostLinkState
import com.ghostesp.companion.data.GhostLinkStatus
import com.ghostesp.companion.data.GhostParser
import com.ghostesp.companion.data.GpsFix
import com.ghostesp.companion.data.RssiSample
import com.ghostesp.companion.data.TrackingKind
import com.ghostesp.companion.data.TrackingTarget
import com.ghostesp.companion.data.RawWdObservation
import com.ghostesp.companion.data.WardriveObservation
import com.ghostesp.companion.data.WifiAp
import com.ghostesp.companion.ble.PhoneBleScanner
import com.ghostesp.companion.gps.PhoneGpsSource
import com.ghostesp.companion.data.WifiAttack
import com.ghostesp.companion.data.WifiStation
import android.content.Context
import android.hardware.usb.UsbManager
import com.ghostesp.companion.flash.EspRomFlasher
import com.ghostesp.companion.flash.FlashState
import com.hoho.android.usbserial.driver.UsbSerialPort
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.OutputStreamWriter
import java.util.zip.ZipInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import com.ghostesp.companion.serial.ConnectionState
import com.ghostesp.companion.serial.DeviceInfo
import com.ghostesp.companion.serial.UsbSerialManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val MAX_LINES = 2000
private const val MAX_RSSI_SAMPLES = 240
private const val MAX_TRAIL_POINTS = 2000

enum class ParseMode { None, Aps, Stations, BleAdv, BleAirtags, BleDetect, BleFlippers, BleGatt, PortalList, FlockList, BadusbList }

/** One line of terminal output with a monotonic id so LazyColumn can key stably across drops. */
data class LogEntry(val id: Long, val text: String)

enum class BleMode { Advertisers, AirTags, Detected, Flippers }

class GhostViewModel(app: Application) : AndroidViewModel(app) {

    private val serial = UsbSerialManager(app.applicationContext)

    val state: StateFlow<ConnectionState> = serial.state
    val device: StateFlow<DeviceInfo?> = serial.device

    // Set when detectChip succeeds during flash. Persists for the life of
    // the VM so the header can show "ESP32-S3" etc. on subsequent connects
    // without re-running detect (which needs ROM access).
    private val _detectedChip = MutableStateFlow<EspRomFlasher.ChipType?>(null)
    val detectedChip: StateFlow<EspRomFlasher.ChipType?> = _detectedChip.asStateFlow()

    // Log buffer uses a coalescing publisher: a background ArrayDeque collects
    // every incoming line under a sync lock, and a 16ms coroutine ticks a
    // snapshot into _log at most once per frame. This keeps ingest cheap
    // during bursts (hundreds of lines/sec from monitor/wdstream): ingestion
    // allocates one LogEntry per line, no full-list copies per-append, and
    // the UI only recomposes once per frame no matter the rate.
    private val _log = MutableStateFlow<List<LogEntry>>(emptyList())
    val log: StateFlow<List<LogEntry>> = _log.asStateFlow()
    private val logLock = Any()
    private val logBuffer = ArrayDeque<LogEntry>(MAX_LINES + 32)
    private var logSeq = 0L
    private var logDirty = false
    private var logCoalescerStarted = false

    val errors = serial.errors.stateIn(viewModelScope, SharingStarted.Eagerly, "")

    private var lineBuffer: StringBuilder = StringBuilder()

    private val _baud = MutableStateFlow(115200)
    val baud: StateFlow<Int> = _baud.asStateFlow()

    private val _history = MutableStateFlow<List<String>>(emptyList())
    val history: StateFlow<List<String>> = _history.asStateFlow()

    // Targets state
    private val apStaging: MutableMap<Int, WifiAp> = linkedMapOf()
    // Keyed by station MAC so scansta's live blocks and list -s's [N] entries
    // dedupe instead of landing in different slots.
    private val stationStaging: MutableMap<String, WifiStation> = linkedMapOf()

    // Block aggregators: GhostESP emits each AP / station / BLE device across
    // several lines.
    private val apBlockLines: MutableList<String> = mutableListOf()
    private val stationBlockLines: MutableList<String> = mutableListOf()
    private val bleBlockLines: MutableList<String> = mutableListOf()
    private var bleBlockMode: BleMode? = null
    private var bleBlockDefaultKind: BleKind = BleKind.Unknown
    // Tolerant block-start: match "[N]" anywhere in a normalized line so a
    // prompt echo that gets concatenated with the first AP header
    // ("ghost> list -a[0] SSID: ...") still fires.
    // Block-start detector. Matches any firmware header that begins with
    // "[N]" followed by either:
    //   - a known keyword right after the bracket (SSID / Advertiser /
    //     iBeacon / Beacon / Station / White Flipper / Hidden), OR
    //   - any text that CONTAINS the word "found"/"Found" (so bledetect's
    //     "[0] Apple Watch found", airtag_scan's "[0] AirTag Found (Total: 1)"
    //     and flipper_scan's "[0] White Flipper Found:" all qualify), OR
    //   - a bare "[N]" header for formats that print the meta fields
    //     (MAC/RSSI/...) on their own continuation lines.
    //
    // The old pattern only matched the first form, so AirTag and
    // bledetect blocks never started buffering and parseBleBlock never
    // ran -- the Detected list stayed empty even with results in the
    // serial log.
    private val blockStart = Regex(
        """\[(\d+)\](?:\s*(?:SSID|BSSID|MAC|Advertiser|iBeacon|Beacon|Station|Hidden)|\s+[A-Za-z].*\b[Ff]ound\b|\s*$)""",
        RegexOption.IGNORE_CASE,
    )
    // Station-mode blocks must mention Station/STA/MAC. scansta prints a
    // "Known AP BSSIDs for Station Scan" preamble with lines like
    //   [0] BSSID: aa:bb:... , SSID: foo
    // which are APs, not stations. Using `blockStart` here would open false
    // station blocks for each of those, so we restrict Station mode.
    private val stationBlockStart = Regex("""\[(\d+)\]\s*(?:Station|STA|MAC)""", RegexOption.IGNORE_CASE)
    // GhostESP emits stations during `scansta` as "New Station:" blocks with
    // labeled fields but no "[N]" index. The first one is on the same line as
    // the colored `ghost>` prompt echo, so ANSI strip is applied before match.
    private val stationHeader = Regex("""^\s*(?:ghost>\s*)?New\s+Station\s*:""", RegexOption.IGNORE_CASE)
    private var nextSynthStationIndex: Int = 0
    private val continuationField = Regex(
        """^\s*(SSID|BSSID|RSSI|Channel|Security|MAC|AP|STA(?:TION)?|VENDOR|KIND|TYPE|NAME|SVC|MFG|Associated\s+AP)\s*[:=]""",
        RegexOption.IGNORE_CASE,
    )

    private val _aps = MutableStateFlow<List<WifiAp>>(emptyList())
    val aps: StateFlow<List<WifiAp>> = _aps.asStateFlow()

    private val _stations = MutableStateFlow<List<WifiStation>>(emptyList())
    val stations: StateFlow<List<WifiStation>> = _stations.asStateFlow()

    private val _selectedApIndices = MutableStateFlow<Set<Int>>(emptySet())
    val selectedApIndices: StateFlow<Set<Int>> = _selectedApIndices.asStateFlow()

    private val _selectedStationIndex = MutableStateFlow<Int?>(null)
    val selectedStationIndex: StateFlow<Int?> = _selectedStationIndex.asStateFlow()

    private val _parseMode = MutableStateFlow(ParseMode.None)
    val parseMode: StateFlow<ParseMode> = _parseMode.asStateFlow()

    private var parseTimeoutJob: Job? = null
    private var parseFlushJob: Job? = null

    // GhostLink (board-to-board UART link) state ──────────────────────────
    //
    // Mirrors what `commstatus` reports plus any peer names we see fly by
    // in Discovered / Connecting / Connected / Disconnected lines. The
    // firmware is the source of truth; we just cache the latest snapshot
    // for the status chip + the pane. Updated by feedGhostLinkLines().
    private val _ghostLink = MutableStateFlow(GhostLinkStatus())
    val ghostLink: StateFlow<GhostLinkStatus> = _ghostLink.asStateFlow()

    // BLE state ────────────────────────────────────────────────────────────
    private val bleStaging: MutableMap<BleMode, MutableMap<Int, BleDevice>> = mutableMapOf(
        BleMode.Advertisers to linkedMapOf(),
        BleMode.AirTags to linkedMapOf(),
        BleMode.Detected to linkedMapOf(),
        BleMode.Flippers to linkedMapOf(),
    )
    private val _bleDevices: Map<BleMode, MutableStateFlow<List<BleDevice>>> = mapOf(
        BleMode.Advertisers to MutableStateFlow(emptyList()),
        BleMode.AirTags to MutableStateFlow(emptyList()),
        BleMode.Detected to MutableStateFlow(emptyList()),
        BleMode.Flippers to MutableStateFlow(emptyList()),
    )
    fun bleDevicesFor(mode: BleMode): StateFlow<List<BleDevice>> = _bleDevices.getValue(mode).asStateFlow()

    private val _bleSelected: Map<BleMode, MutableStateFlow<Int?>> = mapOf(
        BleMode.Advertisers to MutableStateFlow(null),
        BleMode.AirTags to MutableStateFlow(null),
        BleMode.Detected to MutableStateFlow(null),
        BleMode.Flippers to MutableStateFlow(null),
    )
    fun bleSelectedFor(mode: BleMode): StateFlow<Int?> = _bleSelected.getValue(mode).asStateFlow()

    fun selectBle(mode: BleMode, index: Int?) { _bleSelected.getValue(mode).value = index }

    private val _bleScanRunning = MutableStateFlow<BleMode?>(null)
    val bleScanRunning: StateFlow<BleMode?> = _bleScanRunning.asStateFlow()

    private val _bleFollowing = MutableStateFlow<Int?>(null)
    val bleFollowing: StateFlow<Int?> = _bleFollowing.asStateFlow()

    private val _bleSpamActive = MutableStateFlow<BleSpamType?>(null)
    val bleSpamActive: StateFlow<BleSpamType?> = _bleSpamActive.asStateFlow()

    // Tracking state ───────────────────────────────────────────────────────
    private val _tracking = MutableStateFlow<TrackingTarget?>(null)
    val tracking: StateFlow<TrackingTarget?> = _tracking.asStateFlow()

    private val _rssiSamples = MutableStateFlow<List<RssiSample>>(emptyList())
    val rssiSamples: StateFlow<List<RssiSample>> = _rssiSamples.asStateFlow()

    // Wardriving state ─────────────────────────────────────────────────────
    private val _wardrivingActive = MutableStateFlow(false)
    val wardrivingActive: StateFlow<Boolean> = _wardrivingActive.asStateFlow()

    // ── Wi-Fi detectors (flockscan, pineap) ────────────────────────────────
    private val _flockActive = MutableStateFlow(false)
    val flockActive: StateFlow<Boolean> = _flockActive.asStateFlow()
    private val _pineapActive = MutableStateFlow(false)
    val pineapActive: StateFlow<Boolean> = _pineapActive.asStateFlow()
    private val wifiDetMap = linkedMapOf<String, com.ghostesp.companion.data.WifiDetection>()
    private val _wifiDetections = MutableStateFlow<List<com.ghostesp.companion.data.WifiDetection>>(emptyList())
    val wifiDetections: StateFlow<List<com.ghostesp.companion.data.WifiDetection>> = _wifiDetections.asStateFlow()

    // ── Karma lure (karma start / stop + probe-request seeding) ────────────
    private val _karmaActive = MutableStateFlow(false)
    val karmaActive: StateFlow<Boolean> = _karmaActive.asStateFlow()
    private val _karmaListening = MutableStateFlow(false)
    val karmaListening: StateFlow<Boolean> = _karmaListening.asStateFlow()
    private val karmaSsidSet = linkedSetOf<String>()
    private val _karmaProbedSsids = MutableStateFlow<List<String>>(emptyList())
    val karmaProbedSsids: StateFlow<List<String>> = _karmaProbedSsids.asStateFlow()
    private val _karmaStatus = MutableStateFlow<String?>(null)
    val karmaStatus: StateFlow<String?> = _karmaStatus.asStateFlow()
    private var karmaProbeJob: Job? = null
    // Line-by-line pineap block accumulator (block spans 4 lines).
    private var pineapBlock: PineapBlock? = null
    private data class PineapBlock(var mac: String? = null, var ch: Int? = null, var rssi: Int? = null, var ssids: String? = null)

    private val _gpsFix = MutableStateFlow<GpsFix?>(null)
    val gpsFix: StateFlow<GpsFix?> = _gpsFix.asStateFlow()

    private val _gpsTrail = MutableStateFlow<List<GpsFix>>(emptyList())
    val gpsTrail: StateFlow<List<GpsFix>> = _gpsTrail.asStateFlow()

    private val _observations = MutableStateFlow<Map<String, WardriveObservation>>(emptyMap())
    val observations: StateFlow<Map<String, WardriveObservation>> = _observations.asStateFlow()

    private var gpsPollJob: Job? = null

    enum class GpsSource { Device, Phone }
    private val _gpsSource = MutableStateFlow(GpsSource.Phone)
    val gpsSource: StateFlow<GpsSource> = _gpsSource.asStateFlow()

    enum class WdMode { WiFi, Ble, Dual }
    private val _wdMode = MutableStateFlow(WdMode.WiFi)
    val wdMode: StateFlow<WdMode> = _wdMode.asStateFlow()
    fun setWdMode(mode: WdMode) {
        if (_wdMode.value == mode) return
        val prev = _wdMode.value
        _wdMode.value = mode
        if (_wardrivingActive.value) {
            if (prev == WdMode.Dual && mode != WdMode.Dual) stopPhoneBle()
            send("wdstream stop")
            send("wdstream start ${wdModeFlags(mode)} -i 1000")
            if (mode == WdMode.Dual && prev != WdMode.Dual) startPhoneBle()
        }
    }

    /**
     * wdstream flags for the BOARD. In Dual mode we only ask the board
     * for Wi-Fi -- phone BLE scanner handles the BLE half, because the
     * ESP32-S3's single 2.4 GHz radio can't reliably coexist Wi-Fi scan
     * + BLE scan simultaneously. WiFi-only and BLE-only modes still
     * drive everything on the board (single-radio, no coex concern).
     */
    private fun wdModeFlags(mode: WdMode): String = when (mode) {
        WdMode.WiFi -> "-wifi"
        WdMode.Ble -> "-ble"
        WdMode.Dual -> "-wifi"
    }

    private val _wdError = MutableStateFlow<String?>(null)
    val wdError: StateFlow<String?> = _wdError.asStateFlow()
    fun clearWdError() { _wdError.value = null }
    fun setGpsSource(src: GpsSource) {
        if (_gpsSource.value == src) return
        _gpsSource.value = src
        if (_wardrivingActive.value) {
            // Restart the GPS side only.
            stopGps()
            startGps()
        }
    }

    private val phoneGps = PhoneGpsSource(app.applicationContext)
    fun phoneGpsPermissionGranted(): Boolean = phoneGps.hasPermission()

    private val phoneBle = PhoneBleScanner(app.applicationContext)
    fun phoneBlePermissionGranted(): Boolean = phoneBle.hasScanPermission()
    fun phoneBleSupported(): Boolean = phoneBle.isSupported()
    fun phoneBleEnabled(): Boolean = phoneBle.isEnabled()

    // Portal state ─────────────────────────────────────────────────────────
    private val portalStaging: MutableSet<String> = linkedSetOf()
    private val _portalFiles = MutableStateFlow<List<String>>(emptyList())
    val portalFiles: StateFlow<List<String>> = _portalFiles.asStateFlow()

    private val _portalRunning = MutableStateFlow(false)
    val portalRunning: StateFlow<Boolean> = _portalRunning.asStateFlow()

    private val _portalHasBuffer = MutableStateFlow(false)
    val portalHasBuffer: StateFlow<Boolean> = _portalHasBuffer.asStateFlow()

    private val _portalUploading = MutableStateFlow(false)
    val portalUploading: StateFlow<Boolean> = _portalUploading.asStateFlow()

    init {
        viewModelScope.launch {
            serial.incoming.collect { chunk -> appendIncoming(chunk) }
        }
        viewModelScope.launch {
            serial.errors.collect { e -> appendLine("! $e") }
        }
    }

    fun connect() = serial.connect()
    fun connect(device: android.hardware.usb.UsbDevice) = serial.connect(device)
    fun disconnect() = serial.disconnect()

    fun setBaud(value: Int) {
        _baud.value = value
        serial.baudRate = value
    }

    fun send(line: String) {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return
        appendLine("> $trimmed")
        serial.send(trimmed)
        _history.update { (listOf(trimmed) + it).distinct().take(50) }
    }

    fun clearLog() {
        synchronized(logLock) {
            logBuffer.clear()
            logDirty = false
        }
        _log.value = emptyList()
        lineBuffer = StringBuilder()
    }

    // ── Targets: listings ──────────────────────────────────────────────────

    fun refreshAps() = startListing(ParseMode.Aps) {
        apStaging.clear()
        apBlockLines.clear()
        _aps.value = emptyList()
        send("list -a")
    }

    fun refreshStations() = startListing(ParseMode.Stations) {
        stationStaging.clear()
        stationBlockLines.clear()
        _stations.value = emptyList()
        send("list -s")
    }

    fun scanAndListAps(seconds: Int = 10) {
        viewModelScope.launch {
            // Prime the AP parser BEFORE the scan so that scanap's live
            // "[0] SSID: ...," blocks are consumed. The follow-up list -a was
            // dropping [0] because its header line was missing in some
            // firmware builds.
            startListing(ParseMode.Aps) {
                apStaging.clear()
                apBlockLines.clear()
                _aps.value = emptyList()
                nextSynthStationIndex = 0
                send("scanap $seconds")
            }
            delay(seconds * 1000L + 500L)
            send("list -a")
        }
    }

    fun scanAndListStations(seconds: Int = 20) {
        viewModelScope.launch {
            // Prime the station parser BEFORE scansta so the live
            // "New Station:" blocks are captured; list -s is often incomplete.
            startListing(ParseMode.Stations) {
                stationStaging.clear()
                stationBlockLines.clear()
                _stations.value = emptyList()
                nextSynthStationIndex = 0
                send("scansta")
            }
            delay(seconds * 1000L)
            send("stopscan")
            delay(300)
            send("list -s")
        }
    }

    fun stopScan() = send("stopscan")

    private fun startListing(mode: ParseMode, action: () -> Unit) {
        _parseMode.value = mode
        action()
        armParseTimeout()
    }

    // ── Wi-Fi detectors ────────────────────────────────────────────────────
    fun startFlockScan() { _flockActive.value = true; send("flockscan") }
    fun stopFlockScan() { send("flockstop"); _flockActive.value = false }
    fun refreshFlockList() = startListing(ParseMode.FlockList) {
        // Drop stale flock rows so the refresh reflects firmware state 1:1.
        wifiDetMap.values.filter { it.kind == com.ghostesp.companion.data.WifiDetectionKind.Flock }
            .forEach { wifiDetMap.remove(it.id) }
        _wifiDetections.value = wifiDetMap.values.toList()
        send("flocklist")
    }
    fun startPineap() { _pineapActive.value = true; send("pineap") }
    fun stopPineap() { send("pineap -s"); _pineapActive.value = false }
    fun clearWifiDetections() {
        wifiDetMap.clear()
        _wifiDetections.value = emptyList()
        pineapBlock = null
    }

    // ── Karma lure ────────────────────────────────────────────────────────
    fun startKarma(ssids: List<String>) {
        val clean = ssids.map { it.trim() }
            .filter { it.isNotEmpty() && it.length in 1..32 }
            .distinct()
            .take(32)
        if (clean.isEmpty()) { appendLine("! Karma needs at least one SSID (1-32 chars each)"); return }
        _karmaStatus.value = "Starting karma with ${clean.size} SSID(s)…"
        _karmaActive.value = true
        // Firmware splits argv on whitespace; an SSID with a space would be
        // split into two "SSIDs". Strip spaces defensively.
        val safe = clean.map { it.replace(Regex("\\s+"), "_") }
        send("karma start " + safe.joinToString(" "))
    }

    fun stopKarma() {
        send("karma stop")
        _karmaActive.value = false
        _karmaStatus.value = null
    }

    /** Listen for probe requests for [durationMs] and collect unique SSIDs. */
    fun startKarmaProbeSniff(durationMs: Long = 15_000L) {
        if (_karmaListening.value || _karmaActive.value) return
        karmaProbeJob?.cancel()
        karmaSsidSet.clear()
        _karmaProbedSsids.value = emptyList()
        _karmaListening.value = true
        send("listenprobes")
        karmaProbeJob = viewModelScope.launch {
            delay(durationMs)
            // listenprobes stops via monitor-mode stop; the generic stopscan
            // handler tears down the promiscuous callback.
            send("stopscan")
            _karmaListening.value = false
        }
    }

    fun cancelKarmaProbeSniff() {
        if (!_karmaListening.value) return
        karmaProbeJob?.cancel()
        send("stopscan")
        _karmaListening.value = false
    }

    private fun feedKarmaProbe(line: String) {
        val m = Regex("Probe Req:\\s+\\S+\\s+->\\s+\\S+\\s+for\\s+(.+?)\\s*$").find(line.trim()) ?: return
        val ssid = m.groupValues[1].trim()
        if (ssid.isEmpty() || ssid == "Broadcast") return
        if (karmaSsidSet.add(ssid)) _karmaProbedSsids.value = karmaSsidSet.toList()
    }

    private fun feedKarmaStatus(line: String) {
        val t = line.trim()
        when {
            t.startsWith("Karma using single SSID:") ->
                _karmaStatus.value = "Spoofing: ${t.substringAfter(":").trim()}"
            t.startsWith("Karma rotating to SSID:") ->
                _karmaStatus.value = "Rotating → ${t.substringAfter(":").trim()}"
            t.startsWith("Karma: start failed") || t.startsWith("Karma: set_mode failed") ||
                t.startsWith("Karma: set_config failed") -> _karmaStatus.value = t
        }
    }

    // ── BadUSB (DuckyScript + HID keyboard/mouse) ─────────────────────────
    //
    // When BadUSB is active on the Lonely Binary S3 Gold, TinyUSB takes the
    // native USB-OTG peripheral for HID + MSC and the console moves to the
    // CH343 bridge port. The companion app has to be connected via the
    // bridge for serial comms to survive -- so we surface that as a
    // prominent warning in the UI rather than trying to detect the port
    // type automatically.
    private val _badusbScripts = MutableStateFlow<List<String>>(emptyList())
    val badusbScripts: StateFlow<List<String>> = _badusbScripts.asStateFlow()
    private val _badusbRunning = MutableStateFlow(false)
    val badusbRunning: StateFlow<Boolean> = _badusbRunning.asStateFlow()
    private val _badusbJiggler = MutableStateFlow(false)
    val badusbJiggler: StateFlow<Boolean> = _badusbJiggler.asStateFlow()
    private val _badusbKeyboard = MutableStateFlow(false)
    val badusbKeyboard: StateFlow<Boolean> = _badusbKeyboard.asStateFlow()
    private val _badusbTrackpad = MutableStateFlow(false)
    val badusbTrackpad: StateFlow<Boolean> = _badusbTrackpad.asStateFlow()

    fun refreshBadusbScripts() = startListing(ParseMode.BadusbList) {
        badusbStaging.clear()
        _badusbScripts.value = emptyList()
        send("badusb list")
    }
    fun runBadusbScript(name: String) {
        if (name.isBlank()) return
        _badusbRunning.value = true
        send("badusb run $name")
    }
    fun runBadusbBuiltin() {
        _badusbRunning.value = true
        send("badusb run builtin")
    }
    fun stopBadusb() {
        send("badusb stop")
        _badusbRunning.value = false
    }
    fun typeBadusbText(text: String) {
        if (text.isEmpty()) return
        send("badusb type $text")
    }
    fun startBadusbJiggler() { _badusbJiggler.value = true; send("badusb jiggle_start") }
    fun stopBadusbJiggler() { send("badusb jiggle_stop"); _badusbJiggler.value = false }
    fun startBadusbKeyboard() { _badusbKeyboard.value = true; send("badusb keyboard_start") }
    fun stopBadusbKeyboard() { send("badusb keyboard_stop"); _badusbKeyboard.value = false }
    fun startBadusbTrackpad() { _badusbTrackpad.value = true; send("badusb trackpad_start") }
    fun stopBadusbTrackpad() { send("badusb trackpad_stop"); _badusbTrackpad.value = false }
    fun badusbMouseMove(dx: Int, dy: Int) {
        send("badusb trackpad_move ${dx.coerceIn(-127, 127)} ${dy.coerceIn(-127, 127)}")
    }
    fun badusbMouseButton(mask: Int) { send("badusb trackpad_button ${mask and 0x7}") }
    fun badusbMouseWheel(delta: Int) { send("badusb trackpad_wheel ${delta.coerceIn(-127, 127)}") }
    fun badusbSetIdentity(vid: String?, pid: String?, mfr: String?, prod: String?, randomize: Boolean?) {
        vid?.takeIf { it.isNotBlank() }?.let { send("badusb set_vid $it") }
        pid?.takeIf { it.isNotBlank() }?.let { send("badusb set_pid $it") }
        mfr?.takeIf { it.isNotBlank() }?.let { send("badusb set_mfr $it") }
        prod?.takeIf { it.isNotBlank() }?.let { send("badusb set_prod $it") }
        randomize?.let { send("badusb set_rand ${if (it) 1 else 0}") }
    }
    fun badusbSetLayout(layout: Int) { send("badusb set_layout $layout") }

    private val badusbStaging = linkedSetOf<String>()
    private fun feedBadusbList(line: String) {
        // Firmware prints: "  [N] filename.txt"
        val m = Regex("^\\s*\\[(\\d+)]\\s+(.+)$").find(line.trim()) ?: return
        val name = m.groupValues[2].trim()
        if (name.isEmpty()) return
        if (badusbStaging.add(name)) _badusbScripts.value = badusbStaging.toList()
    }

    /**
     * Parse one serial line for a live Wi-Fi-detector event. These lines
     * can arrive at any time (not gated by ParseMode), so this is called
     * from the always-on side of tryParse.
     */
    private fun feedWifiDetector(line: String) {
        val now = System.currentTimeMillis()
        val clean = line.trim()

        // [FLOCK] Surveillance device detected: <method> | MAC: aa:bb:... |
        //   Signal: Strong (-42dBm) | Ch: 6[ | SSID: name] | Hits: 42
        if (clean.startsWith("[FLOCK]")) {
            val macRx = Regex("MAC:\\s*([0-9a-fA-F:]{17})").find(clean) ?: return
            val mac = macRx.groupValues[1].uppercase()
            val rssi = Regex("\\((-?\\d+)dBm\\)").find(clean)?.groupValues?.get(1)?.toIntOrNull()
            val ch = Regex("Ch:\\s*(\\d+)").find(clean)?.groupValues?.get(1)?.toIntOrNull()
            val ssid = Regex("SSID:\\s*([^|]+?)(?:\\s*\\||$)").find(clean)?.groupValues?.get(1)?.trim()
            val hits = Regex("Hits:\\s*(\\d+)").find(clean)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            // Method token is the first field after the ": " heading.
            val method = Regex("]\\s*[^:]+:\\s*([^|]+?)\\s*\\|").find(clean)?.groupValues?.get(1)?.trim() ?: "flock"
            wifiDetMap[mac] = com.ghostesp.companion.data.WifiDetection(
                id = mac, kind = com.ghostesp.companion.data.WifiDetectionKind.Flock,
                mac = mac, rssi = rssi, channel = ch, label = method, ssid = ssid,
                hits = hits, confidence = "HIGH", lastSeen = now,
            )
            _wifiDetections.value = wifiDetMap.values.toList()
            return
        }

        // Pineap block (4 lines starting from "Pineapple detected!" or
        // "Pineapple OUI match!"):
        //   BSSID: aa:bb:...
        //   Channel: N
        //   RSSI: -N
        //   SSIDs (N): foo,bar,...
        if (clean.startsWith("Pineapple detected!") || clean.startsWith("Pineapple OUI match!")) {
            pineapBlock = PineapBlock()
            return
        }
        val pb = pineapBlock
        if (pb != null) {
            when {
                clean.startsWith("BSSID:") -> pb.mac = clean.removePrefix("BSSID:").trim().uppercase()
                clean.startsWith("Channel:") -> pb.ch = clean.removePrefix("Channel:").trim().toIntOrNull()
                clean.startsWith("RSSI:") -> pb.rssi = clean.removePrefix("RSSI:").trim().toIntOrNull()
                clean.startsWith("SSIDs") -> {
                    pb.ssids = clean.substringAfter(":", "").trim()
                    val mac = pb.mac
                    if (mac != null && mac.length == 17) {
                        wifiDetMap[mac] = com.ghostesp.companion.data.WifiDetection(
                            id = mac, kind = com.ghostesp.companion.data.WifiDetectionKind.Pineap,
                            mac = mac, rssi = pb.rssi, channel = pb.ch,
                            label = pb.ssids ?: "", ssid = null,
                            hits = (wifiDetMap[mac]?.hits ?: 0) + 1,
                            confidence = null, lastSeen = now,
                        )
                        _wifiDetections.value = wifiDetMap.values.toList()
                    }
                    pineapBlock = null
                }
            }
        }
    }

    /**
     * Parse one row of the `flocklist` table:
     *   "%-3d %-18s %-17s %-4s %-8s %3d %5d %s"
     *   e.g. "  0 AA:BB:CC:DD:EE:FF  oui-flock-mac     HIGH Strong (-42dBm)  11    42 MyAP"
     * The signal field contains a space + parens, so parse with a regex
     * rather than whitespace split.
     */
    private fun feedFlockList(line: String) {
        val m = Regex(
            "^\\s*(\\d+)\\s+([0-9a-fA-F:]{17})\\s+(\\S+)\\s+(HIGH|LOW)\\s+(\\S+)\\s*\\(\\s*(-?\\d+)d\\s*\\)\\s+(\\d+)\\s+(\\d+)\\s+(.*)$"
        ).find(line) ?: return
        val mac = m.groupValues[2].uppercase()
        val method = m.groupValues[3]
        val conf = m.groupValues[4]
        val rssi = m.groupValues[6].toIntOrNull()
        val ch = m.groupValues[7].toIntOrNull()
        val hits = m.groupValues[8].toIntOrNull() ?: 0
        val ssid = m.groupValues[9].trim().takeUnless { it == "-" || it.isEmpty() }
        wifiDetMap[mac] = com.ghostesp.companion.data.WifiDetection(
            id = mac, kind = com.ghostesp.companion.data.WifiDetectionKind.Flock,
            mac = mac, rssi = rssi, channel = ch, label = method, ssid = ssid,
            hits = hits, confidence = conf, lastSeen = System.currentTimeMillis(),
        )
        _wifiDetections.value = wifiDetMap.values.toList()
    }

    private fun armParseTimeout() {
        // Two timers, both reset on every incoming data line:
        //
        //   parseFlushJob (600 ms): flush whatever block is still buffered
        //     into the staged list and push the StateFlow so the UI shows it.
        //     Short so that a one-shot command ("list -s", "list -a") doesn't
        //     leave its LAST entry stuck in the buffer waiting for a
        //     subsequent line to serve as a boundary. 600 ms is well under
        //     the human "the command is done" threshold and well above the
        //     inter-packet gap of a chip actively reporting -- during an
        //     active scansta the timer keeps getting reset, so we only
        //     actually fire once the chip has gone quiet.
        //
        //   parseTimeoutJob (12 s): hard cap that resets the parse mode.
        //     Prevents stray MACs in later unrelated output from drifting
        //     into the table after the user has moved on to another
        //     command. Must stay long because scans can emit sparsely
        //     (one station every few seconds) and we don't want to leave
        //     Stations mode mid-scan.
        parseFlushJob?.cancel()
        parseFlushJob = viewModelScope.launch {
            delay(600)
            flushPendingBlocksForMode(_parseMode.value)
        }
        parseTimeoutJob?.cancel()
        parseTimeoutJob = viewModelScope.launch {
            delay(12_000)
            flushPendingBlocksForMode(_parseMode.value)
            _parseMode.value = ParseMode.None
        }
    }

    private fun flushPendingBlocksForMode(mode: ParseMode) {
        when (mode) {
            ParseMode.Aps -> if (flushApBlock()) _aps.value = apStaging.values.sortedBy { it.index }
            ParseMode.Stations -> if (flushStationBlock()) _stations.value = stationStaging.values.sortedBy { it.index }
            ParseMode.BleAdv, ParseMode.BleAirtags, ParseMode.BleDetect,
            ParseMode.BleFlippers, ParseMode.BleGatt -> {
                val bm = bleBlockMode
                if (bm != null && flushBleBlock(bm)) {
                    _bleDevices.getValue(bm).value = bleStaging.getValue(bm).values.sortedBy { it.index }
                }
            }
            else -> {}
        }
    }

    // ── Targets: selection ─────────────────────────────────────────────────

    fun toggleAp(index: Int) {
        _selectedApIndices.update { set ->
            if (index in set) set - index else set + index
        }
    }

    fun clearApSelection() { _selectedApIndices.value = emptySet() }

    fun selectAllAps() {
        _selectedApIndices.value = _aps.value.map { it.index }.toSet()
    }

    fun selectStation(index: Int?) { _selectedStationIndex.value = index }

    // ── Targets: actions ───────────────────────────────────────────────────

    fun runAttack(attack: WifiAttack) {
        val indices = _selectedApIndices.value.sorted()
        if (attack.needsAp && indices.isEmpty()) {
            appendLine("! Select at least one AP first.")
            return
        }
        viewModelScope.launch {
            if (attack.needsAp) {
                send("select -a ${indices.joinToString(",")}")
                delay(200)
            }
            send("attack ${attack.flag}")
        }
    }

    fun stopDeauth() = send("stopdeauth")

    // ── GhostLink actions ──────────────────────────────────────────────────

    /** Poll the firmware for a fresh `commstatus` reading. */
    fun refreshGhostLink() = send("commstatus")

    /**
     * Start discovery. The firmware auto-connects to the
     * lexicographically-smaller peer name once both boards see each
     * other, so this is often the only action the user needs.
     */
    fun startGhostLinkDiscovery() {
        // Clear the stale discovered list so the pane doesn't show
        // peers from a previous session that may no longer be present.
        _ghostLink.update { it.copy(discovered = emptySet()) }
        send("commdiscovery")
    }

    /** Explicit pair-up with a peer name from the discovered list. */
    fun connectGhostLinkPeer(peerName: String) {
        send("commconnect $peerName")
    }

    fun disconnectGhostLink() = send("commdisconnect")

    fun trackSelectedAp() {
        val one = _selectedApIndices.value.singleOrNull()
        if (one == null) {
            appendLine("! Track AP needs exactly one AP selected.")
            return
        }
        val ap = _aps.value.firstOrNull { it.index == one }
        beginTracking(
            TrackingTarget(
                kind = TrackingKind.WifiAp,
                index = one,
                label = "AP #$one${ap?.ssid?.let { " · $it" }.orEmpty()}",
                subLabel = buildString {
                    ap?.bssid?.let { append(it) }
                    ap?.channel?.let { if (isNotEmpty()) append(" · "); append("ch $it") }
                },
            )
        )
        viewModelScope.launch {
            send("select -a $one")
            delay(200)
            send("trackap")
        }
    }

    fun trackSelectedStation() {
        val sta = _selectedStationIndex.value
        if (sta == null) {
            appendLine("! Select a station first.")
            return
        }
        val row = _stations.value.firstOrNull { it.index == sta }
        beginTracking(
            TrackingTarget(
                kind = TrackingKind.WifiStation,
                index = sta,
                label = "STA #$sta · ${row?.mac ?: "?"}",
                subLabel = buildString {
                    row?.apBssid?.let { append("→ $it") }
                    row?.channel?.let { if (isNotEmpty()) append(" · "); append("ch $it") }
                },
            )
        )
        viewModelScope.launch {
            send("select -s $sta")
            delay(200)
            send("tracksta")
        }
    }

    private fun beginTracking(target: TrackingTarget) {
        _rssiSamples.value = emptyList()
        _tracking.value = target
    }

    fun stopTracking() {
        val t = _tracking.value ?: return
        when (t.kind) {
            TrackingKind.WifiAp, TrackingKind.WifiStation -> send("stopscan")
            TrackingKind.Ble -> send("bledetect -u")
        }
        _tracking.value = null
        _bleFollowing.value = null
    }

    // ── BLE actions ────────────────────────────────────────────────────────

    fun scanBle(mode: BleMode) {
        _bleScanRunning.value = mode
        val (parseMode, cmd) = when (mode) {
            BleMode.Advertisers -> ParseMode.BleAdv to "blescan -adv"
            BleMode.AirTags -> ParseMode.BleAirtags to "blescan -a"
            BleMode.Detected -> ParseMode.BleDetect to "bledetect"
            BleMode.Flippers -> ParseMode.BleFlippers to "blescan -f"
        }
        clearBle(mode)
        resetBleBlock(mode)
        _parseMode.value = parseMode
        send(cmd)
        armParseTimeout()
    }

    fun refreshBle(mode: BleMode) {
        // Treat refresh the same as scan for UI purposes: both drive the
        // "scan is active" spinner until the user explicitly stops. The
        // old code left _bleScanRunning untouched, so a refresh spun the
        // spinner only while parseMode had fresh output -- once the chip
        // went quiet for 12 s (the parseMode hard cap) the spinner
        // vanished even though the user hadn't stopped anything.
        _bleScanRunning.value = mode
        val (parseMode, cmd) = when (mode) {
            BleMode.Advertisers -> ParseMode.BleAdv to "listadv"
            BleMode.AirTags -> ParseMode.BleAirtags to "list -airtags"
            BleMode.Detected -> ParseMode.BleDetect to "bledetect -l"
            BleMode.Flippers -> ParseMode.BleFlippers to "listadv"
        }
        clearBle(mode)
        resetBleBlock(mode)
        _parseMode.value = parseMode
        send(cmd)
        armParseTimeout()
    }

    private fun resetBleBlock(mode: BleMode) {
        bleBlockLines.clear()
        bleBlockMode = mode
        bleBlockDefaultKind = when (mode) {
            BleMode.Advertisers -> BleKind.Advertiser
            BleMode.AirTags -> BleKind.AirTag
            BleMode.Detected -> BleKind.Tracker
            BleMode.Flippers -> BleKind.Flipper
        }
    }

    fun stopBle(mode: BleMode) {
        _bleScanRunning.value = null
        // Flush the last buffered device before telling the firmware to stop.
        if (flushBleBlock(mode)) {
            _bleDevices.getValue(mode).value = bleStaging.getValue(mode).values.sortedBy { it.index }
        }
        when (mode) {
            BleMode.Detected -> send("bledetect -s")
            else -> send("blescan -s")
        }
    }

    fun clearBle(mode: BleMode) {
        bleStaging.getValue(mode).clear()
        _bleDevices.getValue(mode).value = emptyList()
        _bleSelected.getValue(mode).value = null
    }

    fun followBle(index: Int) {
        val row = BleMode.entries.firstNotNullOfOrNull { mode ->
            _bleDevices.getValue(mode).value.firstOrNull { it.index == index }
        }
        beginTracking(
            TrackingTarget(
                kind = TrackingKind.Ble,
                index = index,
                label = "BLE #$index${row?.name?.let { " · $it" }.orEmpty()}",
                subLabel = buildString {
                    row?.mac?.let { append(it) }
                    row?.vendor?.let { if (isNotEmpty()) append(" · "); append(it) }
                },
            )
        )
        viewModelScope.launch {
            send("bledetect -t $index")
            _bleFollowing.value = index
        }
    }

    fun unfollowBle() {
        send("bledetect -u")
        _bleFollowing.value = null
        if (_tracking.value?.kind == TrackingKind.Ble) _tracking.value = null
    }

    fun spoofAirtag(index: Int) {
        viewModelScope.launch {
            send("bledetect -sp $index")
        }
    }

    fun stopSpoof() = send("stopspoof")

    fun startBleSpam(type: BleSpamType, name: String? = null) {
        val extra = name?.trim().takeUnless { it.isNullOrEmpty() }?.let { " -name \"$it\"" } ?: ""
        send("blespam ${type.flag}$extra")
        _bleSpamActive.value = type
    }

    fun renameBleSpam(name: String) {
        if (name.isBlank()) return
        send("blespam -name \"${name.trim()}\"")
    }

    fun stopBleSpam() {
        send("blespam -s")
        _bleSpamActive.value = null
    }

    // ── Wardriving ─────────────────────────────────────────────────────────

    fun startWardriving(intervalMs: Int = 1000) {
        if (_wardrivingActive.value) return
        _wardrivingActive.value = true
        _wdError.value = null
        send("wdstream start ${wdModeFlags(_wdMode.value)} -i $intervalMs")
        startGps()
        if (_wdMode.value == WdMode.Dual) startPhoneBle()
    }

    fun stopWardriving() {
        _wardrivingActive.value = false
        stopGps()
        stopPhoneBle()
        send("wdstream stop")
    }

    private fun startPhoneBle() {
        val started = phoneBle.start { raw ->
            val fx = _gpsFix.value ?: return@start
            val obs = WardriveObservation(
                tMs = raw.tMs,
                kind = raw.kind,
                id = raw.mac,
                name = raw.name,
                rssi = raw.rssi,
                channel = null,
                security = null,
                lat = fx.lat,
                lon = fx.lon,
            )
            _observations.update { prev ->
                val m = prev.toMutableMap()
                m[obs.id] = obs
                m
            }
        }
        if (!started) {
            // Keep the board half running; just surface why BLE won't fill.
            val reason = when {
                !phoneBle.isSupported() -> "phone has no BLE radio"
                !phoneBle.isEnabled() -> "Bluetooth is off on the phone"
                !phoneBle.hasScanPermission() -> "missing Bluetooth permission"
                else -> "unknown"
            }
            _wdError.value = "Phone BLE unavailable: $reason"
        }
    }

    private fun stopPhoneBle() {
        phoneBle.stop()
    }

    private fun startGps() {
        stopGps()
        when (_gpsSource.value) {
            GpsSource.Device -> {
                gpsPollJob = viewModelScope.launch {
                    while (_wardrivingActive.value) {
                        send("gpsinfo -s")
                        delay(2000)
                    }
                }
            }
            GpsSource.Phone -> {
                val ok = phoneGps.start(intervalMs = 1000L) { fix ->
                    ingestFix(fix)
                }
                if (!ok) {
                    // No permission yet; fall back to device polling so the
                    // UI isn't completely idle, and surface a hint via log.
                    appendLine("! Location permission not granted; using device GPS polling.")
                    gpsPollJob = viewModelScope.launch {
                        while (_wardrivingActive.value) {
                            send("gpsinfo -s")
                            delay(2000)
                        }
                    }
                }
            }
        }
    }

    private fun stopGps() {
        gpsPollJob?.cancel()
        gpsPollJob = null
        phoneGps.stop()
    }

    private fun ingestFix(fix: GpsFix) {
        _gpsFix.value = fix
        _gpsTrail.update { prev ->
            val last = prev.lastOrNull()
            if (last != null && distanceM(last, fix) < 1.5) prev
            else (prev + fix).takeLast(MAX_TRAIL_POINTS)
        }
    }

    fun clearWardriveData() {
        _gpsTrail.value = emptyList()
        _observations.value = emptyMap()
    }

    /**
     * Write observations as CSV to the given URI (chosen via SAF).
     * Returns the row count on success, or null on failure.
     */
    fun exportWardriveCsv(uri: Uri): Int? {
        val app = getApplication<Application>()
        val isoUtc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val rows = _observations.value.values
        return runCatching {
            app.contentResolver.openOutputStream(uri, "w")?.use { out ->
                OutputStreamWriter(out, Charsets.UTF_8).use { w ->
                    w.append("Type,ID,Name,RSSI,Channel,Security,Lat,Lon,Timestamp\n")
                    rows.forEach { o ->
                        w.append(o.kind.name).append(',')
                        w.append(csv(o.id)).append(',')
                        w.append(csv(o.name ?: "")).append(',')
                        w.append(o.rssi?.toString().orEmpty()).append(',')
                        w.append(o.channel?.toString().orEmpty()).append(',')
                        w.append(csv(o.security ?: "")).append(',')
                        w.append(String.format(Locale.US, "%.7f", o.lat)).append(',')
                        w.append(String.format(Locale.US, "%.7f", o.lon)).append(',')
                        w.append(isoUtc.format(Date(o.tMs))).append('\n')
                    }
                }
                rows.size
            }
        }.onFailure { appendLine("! CSV export failed: ${it.message}") }.getOrNull()
    }

    private fun csv(s: String): String {
        val needsQuote = s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (!needsQuote) s else "\"${s.replace("\"", "\"\"")}\""
    }

    // ── Evil Portal ────────────────────────────────────────────────────────

    fun listPortals() {
        portalStaging.clear()
        _portalFiles.value = emptyList()
        _parseMode.value = ParseMode.PortalList
        send("listportals")
        armParseTimeout()
    }

    fun startPortalFromFile(file: String, ssid: String, psk: String? = null) {
        if (ssid.isBlank()) { appendLine("! Portal needs an SSID."); return }
        val pskArg = psk?.trim().takeUnless { it.isNullOrEmpty() }?.let { " \"$it\"" }.orEmpty()
        send("startportal \"$file\" \"${ssid.trim()}\"$pskArg")
        _portalRunning.value = true
    }

    fun startDefaultPortal(ssid: String, psk: String? = null) =
        startPortalFromFile("default", ssid, psk)

    fun startPortalFromBuffer(ssid: String, psk: String? = null) {
        if (!_portalHasBuffer.value) {
            appendLine("! HTML buffer is empty. Load HTML first.")
            return
        }
        if (ssid.isBlank()) { appendLine("! Portal needs an SSID."); return }
        val pskArg = psk?.trim().takeUnless { it.isNullOrEmpty() }?.let { " \"$it\"" }.orEmpty()
        send("startportal \"${ssid.trim()}\"$pskArg")
        _portalRunning.value = true
    }

    fun stopPortal() {
        send("stopportal")
        _portalRunning.value = false
    }

    /**
     * Push HTML into the firmware's UART buffer using the documented
     * handshake: `evilportal -c sethtmlstr`, [HTML/BEGIN], body lines,
     * [HTML/CLOSE]. The firmware captures lines between markers.
     */
    fun loadHtmlBuffer(html: String) {
        if (html.isBlank()) { appendLine("! HTML is empty."); return }
        viewModelScope.launch {
            _portalUploading.value = true
            try {
                send("evilportal -c sethtmlstr")
                delay(150)
                send("[HTML/BEGIN]")
                delay(50)
                html.split('\n').forEach { line ->
                    send(line.trimEnd('\r'))
                }
                delay(50)
                send("[HTML/CLOSE]")
                _portalHasBuffer.value = true
                appendLine("* HTML buffer loaded (${html.length} chars).")
            } finally {
                _portalUploading.value = false
            }
        }
    }

    // ── Incoming / parsing ─────────────────────────────────────────────────

    private fun appendIncoming(chunk: String) {
        lineBuffer.append(chunk)
        val text = lineBuffer.toString()
        if (text.isEmpty()) return
        val lines = text.split('\n')
        val finishedCount = if (text.endsWith('\n')) lines.size - 1 else lines.size - 1
        val finished = (0 until finishedCount).map { lines[it].trimEnd('\r') }
        lineBuffer = StringBuilder(if (text.endsWith('\n')) "" else lines.last())
        if (finished.isNotEmpty()) {
            appendLines(finished)
            tryParse(finished)
        }
    }

    private fun tryParse(newLines: List<String>) {
        when (_parseMode.value) {
            ParseMode.None -> {}
            ParseMode.Aps -> feedApBlocks(newLines)
            ParseMode.Stations -> feedStationBlocks(newLines)
            ParseMode.BleAdv -> feedBleBlocks(newLines, BleMode.Advertisers, BleKind.Advertiser)
            ParseMode.BleAirtags -> feedBleBlocks(newLines, BleMode.AirTags, BleKind.AirTag)
            ParseMode.BleDetect -> feedBleBlocks(newLines, BleMode.Detected, BleKind.Tracker)
            ParseMode.BleFlippers -> feedBleBlocks(newLines, BleMode.Flippers, BleKind.Flipper)
            ParseMode.BleGatt -> feedBleBlocks(newLines, BleMode.Advertisers, BleKind.Gatt)
            ParseMode.PortalList -> {
                var changed = false
                for (line in newLines) {
                    val name = GhostParser.parsePortalLine(line) ?: continue
                    if (portalStaging.add(name)) changed = true
                }
                if (changed) {
                    _portalFiles.value = portalStaging.toList().sorted()
                    armParseTimeout()
                }
            }
            ParseMode.FlockList -> {
                for (line in newLines) feedFlockList(line)
                armParseTimeout()
            }
            ParseMode.BadusbList -> {
                for (line in newLines) feedBadusbList(line)
                armParseTimeout()
            }
        }
        // Watch every line (independent of parseMode) for GhostLink events
        // so the status chip stays live even while the user is running a
        // scan in parseMode.Aps / Stations / BLE.
        feedGhostLinkLines(newLines)
        if (_tracking.value != null) feedTracking(newLines)
        if (_wardrivingActive.value) feedWardrive(newLines)
        // Wi-Fi detector events ([FLOCK] lines and Pineapple blocks) arrive
        // asynchronously while flockscan / pineap are active; parse them
        // unconditionally so the Detectors tab fills in real time.
        if (_flockActive.value || _pineapActive.value) {
            for (line in newLines) feedWifiDetector(line)
        }
        if (_karmaListening.value) {
            for (line in newLines) feedKarmaProbe(line)
        }
        if (_karmaActive.value) {
            for (line in newLines) feedKarmaStatus(line)
        }
    }

    private fun feedWardrive(newLines: List<String>) {
        val newObs = mutableListOf<WardriveObservation>()
        for (line in newLines) {
            // Surface wdstream errors (psram_required, ble_unsupported, etc).
            val trimmed = line.trim()
            if (trimmed.startsWith("WD:ERROR", ignoreCase = true)) {
                _wdError.value = trimmed.substringAfter("WD:ERROR").trim()
                continue
            }
            // Prefer a firmware-side fix when the Device source is in use.
            if (_gpsSource.value == GpsSource.Device) {
                GhostParser.parseGpsLine(line)?.let { ingestFix(it) }
            }
            // 1) Native WD:AP / WD:BLE line (hex-encoded SSID/name).
            // 2) Fallback: CSV/kv wdstream line WITH lat/lon.
            // 3) Last fallback: raw CSV without GPS, stamp with current fix.
            val raw = GhostParser.parseWdstreamNative(line)
                ?: GhostParser.parseWdstreamLineRaw(line)
            if (raw != null) {
                val fx = _gpsFix.value ?: continue
                newObs.add(
                    WardriveObservation(
                        tMs = raw.tMs,
                        kind = raw.kind,
                        id = raw.mac,
                        name = raw.name,
                        rssi = raw.rssi,
                        channel = raw.channel,
                        security = raw.security,
                        lat = fx.lat,
                        lon = fx.lon,
                    )
                )
            } else {
                GhostParser.parseWdstreamLine(line)?.let { newObs.add(it) }
            }
        }
        if (newObs.isNotEmpty()) {
            _observations.update { prev ->
                val m = prev.toMutableMap()
                for (o in newObs) m[o.id] = o
                m
            }
        }
    }

    private fun distanceM(a: GpsFix, b: GpsFix): Double {
        val r = 6_371_000.0
        val la = Math.toRadians(a.lat); val lb = Math.toRadians(b.lat)
        val dLat = Math.toRadians(b.lat - a.lat); val dLon = Math.toRadians(b.lon - a.lon)
        val h = kotlin.math.sin(dLat / 2).let { it * it } +
            kotlin.math.cos(la) * kotlin.math.cos(lb) *
            kotlin.math.sin(dLon / 2).let { it * it }
        return 2 * r * kotlin.math.asin(kotlin.math.sqrt(h))
    }

    /**
     * Scan every incoming line for GhostLink events emitted by
     * esp_comm_manager / cmd_comm and update [_ghostLink] accordingly.
     * The firmware runs its own discovery / handshake state machine so
     * we only have to watch for the printed events -- we never try to
     * guess state locally.
     *
     * Supported lines:
     *   - "Communication Status: <STATE>"          (commstatus reply)
     *   - "Discovered peer: <NAME>"                (discovery callback)
     *   - "Attempting to connect to peer: <NAME>"  (commconnect echo)
     *   - "Connecting to peer: <NAME>"             (manager auto-connect)
     *   - "Connected to peer. Ready to send commands."
     *   - "Disconnected from peer."
     */
    private fun feedGhostLinkLines(newLines: List<String>) {
        // Plain if/else rather than .let { ... continue } -- Kotlin's
        // "break/continue in inline lambdas" is still experimental and
        // the builder rejects it by default.
        for (raw in newLines) {
            val st = GhostParser.parseGhostLinkStatus(raw)
            if (st != null) {
                _ghostLink.update { cur ->
                    cur.copy(
                        state = st,
                        // Drop the peer name on any state that means we're
                        // not actually linked to anyone, so the chip
                        // doesn't lie.
                        peerName = if (st == GhostLinkState.Connected || st == GhostLinkState.Handshake) cur.peerName else null,
                    )
                }
                continue
            }
            val discovered = GhostParser.parseGhostLinkDiscovered(raw)
            if (discovered != null) {
                _ghostLink.update { it.copy(discovered = it.discovered + discovered) }
                continue
            }
            val connecting = GhostParser.parseGhostLinkConnecting(raw)
            if (connecting != null) {
                _ghostLink.update { it.copy(state = GhostLinkState.Handshake, peerName = connecting) }
                continue
            }
            if (GhostParser.isGhostLinkConnectedLine(raw)) {
                _ghostLink.update { it.copy(state = GhostLinkState.Connected) }
                continue
            }
            if (GhostParser.isGhostLinkDisconnectedLine(raw)) {
                _ghostLink.update { GhostLinkStatus() }
                continue
            }
        }
    }

    private fun feedTracking(newLines: List<String>) {
        val now = System.currentTimeMillis()
        val add = mutableListOf<RssiSample>()
        for (line in newLines) {
            val r = GhostParser.parseRssiLine(line) ?: continue
            add.add(RssiSample(now, r))
        }
        if (add.isEmpty()) return
        _rssiSamples.update { prev ->
            val combined = prev + add
            if (combined.size <= MAX_RSSI_SAMPLES) combined
            else combined.takeLast(MAX_RSSI_SAMPLES)
        }
    }

    private fun <T : Any> parseInto(
        newLines: List<String>,
        staging: MutableMap<Int, T>,
        sink: MutableStateFlow<List<T>>,
        extractIndex: (T) -> Int = { getIndexOf(it) },
        parser: (String) -> T?,
    ) {
        var changed = false
        for (line in newLines) {
            val item = parser(line) ?: continue
            staging[extractIndex(item)] = item
            changed = true
        }
        if (changed) {
            sink.value = staging.values.sortedBy(extractIndex)
            armParseTimeout()
        }
    }

    private fun getIndexOf(x: Any): Int = when (x) {
        is WifiAp -> x.index
        is WifiStation -> x.index
        is BleDevice -> x.index
        else -> 0
    }

    private fun feedApBlocks(newLines: List<String>) {
        var changed = false
        for (raw in newLines) {
            val line = raw.trimEnd()
            if (blockStart.containsMatchIn(line)) {
                if (flushApBlock()) changed = true
                apBlockLines.add(line)
            } else if (apBlockLines.isNotEmpty() &&
                (line.startsWith(" ") || line.startsWith("\t") || continuationField.containsMatchIn(line))
            ) {
                apBlockLines.add(line)
            } else if (apBlockLines.isNotEmpty() && line.isBlank()) {
                if (flushApBlock()) changed = true
            } else if (apBlockLines.isNotEmpty()) {
                // Non-continuation line ends the block.
                if (flushApBlock()) changed = true
            }
        }
        // Opportunistic flush when enough labeled fields are present.
        if (apBlockLines.any { continuationField.containsMatchIn(it) } &&
            apBlockLines.joinToString(" ").contains(Regex("""(?i)channel\s*[:=]"""))
        ) {
            if (flushApBlock()) changed = true
        }
        if (changed) {
            _aps.value = apStaging.values.sortedBy { it.index }
            armParseTimeout()
        }
    }

    private fun flushApBlock(): Boolean {
        if (apBlockLines.isEmpty()) return false
        val joined = apBlockLines.joinToString(" ") { it.trim() }
        apBlockLines.clear()
        val ap = GhostParser.parseApBlock(joined) ?: return false
        apStaging[ap.index] = ap
        return true
    }

    private fun feedStationBlocks(newLines: List<String>) {
        var changed = false
        for (raw in newLines) {
            // Strip the ANSI prompt-echo noise before matching. The firmware
            // sometimes emits "<ANSI>ghost<ANSI>> New Station:" as a single
            // line; without pre-strip the stationHeader regex misses it.
            val line = GhostParser.stripAnsi(raw.trimEnd())
            val isIndexedStart = stationBlockStart.containsMatchIn(line)
            val isNewStation = stationHeader.containsMatchIn(line)
            if (isIndexedStart || isNewStation) {
                if (flushStationBlock()) changed = true
                stationBlockLines.add(line)
            } else if (stationBlockLines.isNotEmpty() &&
                (line.startsWith(" ") || line.startsWith("\t") || continuationField.containsMatchIn(line))
            ) {
                stationBlockLines.add(line)
            } else if (stationBlockLines.isNotEmpty() && line.isBlank()) {
                if (flushStationBlock()) changed = true
            } else if (stationBlockLines.isNotEmpty()) {
                if (flushStationBlock()) changed = true
            }
        }
        if (changed) {
            _stations.value = stationStaging.values.sortedBy { it.index }
            armParseTimeout()
        }
    }

    private fun flushStationBlock(): Boolean {
        if (stationBlockLines.isEmpty()) return false
        val joined = stationBlockLines.joinToString(" ") { it.trim() }
        stationBlockLines.clear()
        val st = GhostParser.parseStationBlock(joined) ?: return false
        // Keep an existing station's display index; otherwise assign the next
        // free slot. The firmware's scansta blocks have no [N], and list -s
        // starts counting from a different offset, so dedupe on MAC here.
        val existing = stationStaging[st.mac]
        val assignedIdx = existing?.index ?: nextSynthStationIndex++
        stationStaging[st.mac] = st.copy(
            index = assignedIdx,
            // Prefer non-null fields from either source. Both the "list -s"
            // table and the live scansta block fill a different subset of
            // these, so an update from either shape should enrich (not
            // erase) what we already have.
            apBssid = st.apBssid ?: existing?.apBssid,
            rssi = st.rssi ?: existing?.rssi,
            channel = st.channel ?: existing?.channel,
            stationVendor = st.stationVendor ?: existing?.stationVendor,
            apSsid = st.apSsid ?: existing?.apSsid,
            apVendor = st.apVendor ?: existing?.apVendor,
        )
        return true
    }

    private fun feedBleBlocks(newLines: List<String>, mode: BleMode, defaultKind: BleKind) {
        if (bleBlockMode != mode) {
            bleBlockLines.clear()
            bleBlockMode = mode
            bleBlockDefaultKind = defaultKind
        }
        var changed = false
        var buffered = false
        for (raw in newLines) {
            val line = raw.trimEnd()
            // Peek: a prompt echo on the same line still contains "[N]".
            if (blockStart.containsMatchIn(line)) {
                if (flushBleBlock(mode)) changed = true
                bleBlockLines.add(line)
                buffered = true
            } else if (bleBlockLines.isNotEmpty()) {
                // Absorb everything until the next [N] header: blank lines,
                // "|"-prefixed continuations (MFG / SVC / Name / Quest 2…),
                // and the "NonConn" wrap-of-header tail.
                if (bleBlockLines.size < 30) bleBlockLines.add(line)
                buffered = true
            }
        }
        if (changed) {
            _bleDevices.getValue(mode).value = bleStaging.getValue(mode).values.sortedBy { it.index }
        }
        // Arm the 600 ms flush timer on ANY buffered activity (not only
        // when a prior block got flushed). bledetect / airtag_scan often
        // produce a single-block response (one device, header + 3 continuation
        // lines, then silence) -- without this call the first-and-only
        // block sat in the buffer indefinitely because no "next [N] header"
        // ever arrived to flush it.
        if (buffered) armParseTimeout()
    }

    private fun flushBleBlock(mode: BleMode): Boolean {
        if (bleBlockLines.isEmpty()) return false
        val joined = bleBlockLines.joinToString(" ") { it.trim() }
        bleBlockLines.clear()
        val dev = GhostParser.parseBleBlock(joined, bleBlockDefaultKind) ?: return false
        bleStaging.getValue(mode)[dev.index] = dev
        return true
    }

    @Suppress("unused")
    private fun parseBleInto(newLines: List<String>, mode: BleMode, defaultKind: BleKind) {
        val staging = bleStaging.getValue(mode)
        val sink = _bleDevices.getValue(mode)
        var changed = false
        for (line in newLines) {
            val d = GhostParser.parseBleLine(line, defaultKind) ?: continue
            staging[d.index] = d
            changed = true
        }
        if (changed) {
            sink.value = staging.values.sortedBy { it.index }
            armParseTimeout()
        }
    }

    private fun appendLines(newLines: List<String>) {
        if (newLines.isEmpty()) return
        synchronized(logLock) {
            for (line in newLines) logBuffer.addLast(LogEntry(++logSeq, line))
            while (logBuffer.size > MAX_LINES) logBuffer.removeFirst()
            logDirty = true
        }
        ensureLogCoalescer()
    }

    private fun appendLine(s: String) { appendLines(listOf(s)) }

    private fun ensureLogCoalescer() {
        if (logCoalescerStarted) return
        synchronized(logLock) {
            if (logCoalescerStarted) return
            logCoalescerStarted = true
        }
        viewModelScope.launch {
            while (isActive) {
                delay(16)
                val snap: List<LogEntry>? = synchronized(logLock) {
                    if (!logDirty) null else {
                        logDirty = false
                        logBuffer.toList()
                    }
                }
                if (snap != null) _log.value = snap
            }
        }
    }

    // ---- Firmware flashing (ESP32-S3 ROM bootloader) ----

    private val _flashState = MutableStateFlow<FlashState>(FlashState.Idle)
    val flashState: StateFlow<FlashState> = _flashState.asStateFlow()

    fun dismissFlashResult() {
        val s = _flashState.value
        if (s is FlashState.Done || s is FlashState.Error) _flashState.value = FlashState.Idle
    }

    /**
     * Flash an image picked by the user (SAF content:// URI). Accepts either
     * a raw `.bin` (written at offset 0) or a `.zip` artifact from the CI
     * workflow (looks for `merged.bin` inside). Runs off the main thread.
     */
    fun startFlashFromUri(uri: Uri) {
        if (_flashState.value !is FlashState.Idle && _flashState.value !is FlashState.Done && _flashState.value !is FlashState.Error) {
            return
        }
        if (state.value != ConnectionState.Connected) {
            _flashState.value = FlashState.Error("Not connected. Plug the board in and tap Connect first.")
            return
        }
        _flashState.value = FlashState.Preparing("Reading image...")
        viewModelScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) { loadFlashImage(uri) }
                flashBytes(bytes, offset = 0)
            } catch (t: Throwable) {
                _flashState.value = FlashState.Error(t.message ?: "Unknown error loading image")
            }
        }
    }

    /**
     * Reset the chip into ROM download mode, SYNC, and detect the chip
     * family. Tries four strategies in order:
     *
     * 1. SYNC right away. The chip is already in ROM (prior reboot_dl,
     *    manual BOOT+RESET, freshly erased chip).
     * 2. Classic DTR/RTS reset. Works on the Lonely Binary S3 Gold's
     *    UART bridge port (CH343/CP210x) and any other board with an
     *    auto-reset circuit routing DTR -> GPIO0, RTS -> EN.
     * 3. USB-serial-JTAG DTR/RTS sequence. Different pattern that the
     *    S3's ROM USB-serial-JTAG handler watches for and turns into
     *    an automatic reboot into download mode. Works on the native
     *    USB port for ANY firmware built with ESP-IDF's
     *    CONFIG_ESP_CONSOLE_USB_SERIAL_JTAG console (GhostESP, stock
     *    ESP-IDF, Arduino with native USB CDC). This is what the web
     *    flasher at ghostesp.net uses.
     * 4. `reboot_dl` text command. GhostESP-specific last-ditch
     *    fallback; only reached if the chip is running firmware that
     *    replaced the USB-serial-JTAG console with something custom.
     *
     * If all four fail, user holds BOOT+RESET by hand.
     */
    private fun syncIntoRomAndDetect(port: UsbSerialPort, flasher: EspRomFlasher) {
        _flashState.value = FlashState.Syncing
        if (runCatching { flasher.sync(tries = 3) }.isSuccess) {
            appendLine("! Chip already in ROM download mode")
        } else {
            _flashState.value = FlashState.Resetting
            appendLine("! Trying classic DTR/RTS reset (UART bridge port)")
            runCatching { flasher.resetToBootloader() }
            _flashState.value = FlashState.Syncing
            if (runCatching { flasher.sync(tries = 5) }.isSuccess) {
                appendLine("! Entered ROM via classic DTR/RTS")
            } else {
                _flashState.value = FlashState.Resetting
                appendLine("! Trying extended-delay DTR/RTS reset (slow auto-reset circuits)")
                runCatching { flasher.resetToBootloaderExtended() }
                _flashState.value = FlashState.Syncing
                if (runCatching { flasher.sync(tries = 5) }.isSuccess) {
                    appendLine("! Entered ROM via extended-delay DTR/RTS")
                } else {
                    _flashState.value = FlashState.Resetting
                    appendLine("! Trying USB-serial-JTAG reset (native USB port)")
                    runCatching { flasher.resetToBootloaderUsbJtag() }
                    _flashState.value = FlashState.Syncing
                    if (runCatching { flasher.sync(tries = 5) }.isSuccess) {
                        appendLine("! Entered ROM via USB-serial-JTAG DTR/RTS")
                    } else {
                        _flashState.value = FlashState.Resetting
                        appendLine("! Trying reboot_dl (GhostESP fallback)")
                        port.write("reboot_dl\n".toByteArray(), 500)
                        Thread.sleep(1800)
                        _flashState.value = FlashState.Syncing
                        try {
                            flasher.sync(tries = 10)
                            appendLine("! Entered ROM via reboot_dl")
                        } catch (t: Throwable) {
                            throw IllegalStateException(
                                "Couldn't talk to ROM bootloader. Hold the BOOT button, tap " +
                                    "RESET, release BOOT, then flash again. (${t.message})"
                            )
                        }
                    }
                }
            }
        }
        val detected = runCatching { flasher.detectChip() }.getOrNull()
        appendLine("! Chip: ${detected?.displayName ?: "detect failed, assuming ESP32-S3-like"}")
        if (detected == null || detected == EspRomFlasher.ChipType.Unknown) {
            // Surface the raw detection values so an unrecognized silicon
            // revision can be added to CHIP_ID_MAP / MAGIC_* without having
            // to physically mount the board a second time.
            val chipId = flasher.lastDetectChipId
            val magic = flasher.lastDetectMagic
            val chipIdStr = if (chipId >= 0) chipId.toString() else "n/a"
            val magicStr = if (magic >= 0) "0x%08X".format(magic) else "n/a"
            appendLine("!   chip_id=$chipIdStr  magic=$magicStr (report to add to known list)")
        }
        if (detected != null) _detectedChip.value = detected
    }

    /**
     * After SYNC succeeds, bump both the chip and the host port to a higher
     * UART baud so the FLASH_DATA stream flies instead of crawling at the
     * default 115200. At 460800 a 4 MB image takes about a quarter of the
     * time; at 115200 it took 365 s on the C5 via CH343P.
     *
     * Skip on native USB-serial-JTAG ports (VID 0x303A) -- there the "baud"
     * is cosmetic, the peripheral already moves at ~1 Mbps regardless, and
     * the CHANGE_BAUDRATE command is a no-op there anyway.
     *
     * Returns a lambda the caller runs in a finally block to restore the
     * terminal's chosen baud before the chip resets into the app, so the
     * console log coming out of boot stays legible.
     */
    private fun bumpBaudForFlash(port: UsbSerialPort): () -> Unit {
        val currentBaud = serial.baudRate
        val isNativeUsbJtag = port.device?.vendorId == 0x303A
        if (isNativeUsbJtag) {
            appendLine("! Flash baud: native USB (bit-rate agnostic), leaving at $currentBaud")
            return { /* nothing to restore */ }
        }
        val targetBaud = 460800
        if (currentBaud >= targetBaud) {
            appendLine("! Flash baud: already at $currentBaud, not bumping")
            return { /* already fast */ }
        }
        val flasher = EspRomFlasher(port) { d, r -> serial.setDtrRts(d, r) }
        val bumped = runCatching { flasher.changeBaudrate(newBaud = targetBaud, oldBaud = currentBaud) }
        if (bumped.isFailure) {
            appendLine("! Flash baud: bump to $targetBaud refused by ROM, staying at $currentBaud")
            return { /* nothing changed */ }
        }
        // Switch the host port to match. The setter in UsbSerialManager
        // reapplies setParameters to the open port live.
        serial.baudRate = targetBaud
        appendLine("! Flash baud: $currentBaud -> $targetBaud (will restore after flash)")
        return {
            runCatching { flasher.changeBaudrate(newBaud = currentBaud, oldBaud = targetBaud) }
            serial.baudRate = currentBaud
        }
    }

    private suspend fun flashBytes(bytes: ByteArray, offset: Int) {
        val started = System.currentTimeMillis()
        val md5 = java.security.MessageDigest.getInstance("MD5").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        val head = bytes.take(16).joinToString(" ") { "%02x".format(it.toInt() and 0xFF) }
        var probeResult = "not captured"
        try {
            appendLine("! Flashing ${bytes.size} bytes at offset 0x${offset.toString(16)}")
            appendLine("!   first-16: $head")
            appendLine("!   md5:      $md5")

            withContext(Dispatchers.IO) {
                serial.withExclusivePort { port ->
                    val flasher = EspRomFlasher(port) { d, r -> serial.setDtrRts(d, r) }
                    syncIntoRomAndDetect(port, flasher)
                    val restoreBaud = bumpBaudForFlash(port)
                    try {
                        flasher.flashImage(
                            image = bytes,
                            offset = offset,
                            onPhase = { phase ->
                                _flashState.value = when (phase) {
                                    EspRomFlasher.Phase.Resetting -> FlashState.Resetting
                                    EspRomFlasher.Phase.Syncing -> FlashState.Syncing
                                    EspRomFlasher.Phase.Erasing -> FlashState.Erasing
                                    EspRomFlasher.Phase.Writing -> FlashState.Writing(0, bytes.size.toLong())
                                    EspRomFlasher.Phase.Finishing -> FlashState.Finishing
                                    EspRomFlasher.Phase.Done -> FlashState.Finishing
                                }
                            },
                            onProgress = { written, total ->
                                _flashState.value = FlashState.Writing(written, total)
                            },
                        )
                        probeResult = flasher.verifyProbe
                    } finally {
                        // Restore the terminal baud BEFORE hard_reset so the
                        // console log coming out of the fresh boot is readable
                        // at the user's chosen baud.
                        restoreBaud()
                    }
                    flasher.hardReset()
                }
            }
            val took = System.currentTimeMillis() - started
            _flashState.value = FlashState.Done(bytes.size.toLong(), took, md5)
            appendLine("! Flashed ${bytes.size} bytes in ${took / 1000}s. md5=$md5")
            appendLine("! First-4KB verify: $probeResult")
            reconnectAfterFlash()
        } catch (t: Throwable) {
            _flashState.value = FlashState.Error(t.message ?: "Flash failed")
            appendLine("! Flash failed: ${t.message}")
        }
    }

    /**
     * Flash multiple (uri, offset) pairs in one ROM session. Used by the
     * Advanced Flash dialog to write a bootloader (0x0) + partitions
     * (0x8000) + app (0x10000) combo, or any user-chosen set of images.
     */
    fun startAdvancedFlash(entries: List<Pair<Uri, Int>>) {
        if (entries.isEmpty()) return
        if (_flashState.value !is FlashState.Idle && _flashState.value !is FlashState.Done && _flashState.value !is FlashState.Error) return
        if (state.value != ConnectionState.Connected) {
            _flashState.value = FlashState.Error("Not connected. Plug the board in and tap Connect first.")
            return
        }
        _flashState.value = FlashState.Preparing("Reading ${entries.size} image(s)...")
        viewModelScope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) {
                    entries.map { (uri, off) ->
                        EspRomFlasher.FlashImage(off, loadFlashImage(uri))
                    }
                }
                flashImagesInSession(loaded)
            } catch (t: Throwable) {
                _flashState.value = FlashState.Error(t.message ?: "Unknown error loading images")
            }
        }
    }

    private suspend fun flashImagesInSession(images: List<EspRomFlasher.FlashImage>) {
        val started = System.currentTimeMillis()
        val totalBytes = images.sumOf { it.data.size.toLong() }
        try {
            for (img in images) {
                val head = img.data.take(16).joinToString(" ") { "%02x".format(it.toInt() and 0xFF) }
                val md5 = java.security.MessageDigest.getInstance("MD5").digest(img.data)
                    .joinToString("") { "%02x".format(it.toInt() and 0xFF) }
                appendLine("! Image @ 0x${img.offset.toString(16)}: ${img.data.size} bytes, md5=$md5")
                appendLine("!   first-16: $head")
            }
            var probeResult = "not captured"
            withContext(Dispatchers.IO) {
                serial.withExclusivePort { port ->
                    val flasher = EspRomFlasher(port) { d, r -> serial.setDtrRts(d, r) }
                    syncIntoRomAndDetect(port, flasher)
                    val restoreBaud = bumpBaudForFlash(port)
                    try {
                        flasher.prepareForWrites()
                        flasher.writeImages(
                            images = images,
                            onPhase = { phase ->
                                _flashState.value = when (phase) {
                                    EspRomFlasher.Phase.Erasing -> FlashState.Erasing
                                    EspRomFlasher.Phase.Writing -> FlashState.Writing(0, totalBytes)
                                    EspRomFlasher.Phase.Finishing -> FlashState.Finishing
                                    else -> _flashState.value
                                }
                            },
                            onProgress = { written, _ -> _flashState.value = FlashState.Writing(written, totalBytes) },
                        )
                        flasher.finish()
                        probeResult = flasher.verifyProbe
                    } finally {
                        restoreBaud()
                    }
                    flasher.hardReset()
                }
            }
            val took = System.currentTimeMillis() - started
            _flashState.value = FlashState.Done(totalBytes, took, "${images.size} image(s)")
            appendLine("! Flashed $totalBytes bytes across ${images.size} image(s) in ${took / 1000}s")
            appendLine("! Verify: $probeResult")
            reconnectAfterFlash()
        } catch (t: Throwable) {
            _flashState.value = FlashState.Error(t.message ?: "Flash failed")
            appendLine("! Flash failed: ${t.message}")
        }
    }

    /**
     * Full chip erase. Wipes every sector of the SPI flash via the ROM's
     * ERASE_FLASH command. Takes tens of seconds on a 16 MB chip.
     * UI should confirm before calling this -- it is NOT reversible and
     * leaves the chip without bootable firmware.
     */
    fun startEraseFlash() {
        if (_flashState.value !is FlashState.Idle && _flashState.value !is FlashState.Done && _flashState.value !is FlashState.Error) return
        if (state.value != ConnectionState.Connected) {
            _flashState.value = FlashState.Error("Not connected. Plug the board in and tap Connect first.")
            return
        }
        _flashState.value = FlashState.Preparing("Preparing to erase...")
        viewModelScope.launch {
            val started = System.currentTimeMillis()
            try {
                appendLine("! Full chip erase requested")
                withContext(Dispatchers.IO) {
                    serial.withExclusivePort { port ->
                        val flasher = EspRomFlasher(port) { d, r -> serial.setDtrRts(d, r) }
                        syncIntoRomAndDetect(port, flasher)
                        flasher.prepareForWrites()
                        flasher.eraseFlash(onPhase = { phase ->
                            if (phase == EspRomFlasher.Phase.Erasing) _flashState.value = FlashState.Erasing
                        })
                        flasher.hardReset()
                    }
                }
                val took = System.currentTimeMillis() - started
                _flashState.value = FlashState.Done(0L, took, "erased")
                appendLine("! Chip erased in ${took / 1000}s. Chip now has no firmware -- flash something to boot.")
                // After erase the chip has no firmware; it'll just sit in
                // ROM. We still want a clean fresh handle on reconnect, but
                // there won't be anything to probe for a liveness response.
                serial.disconnect()
            } catch (t: Throwable) {
                _flashState.value = FlashState.Error(t.message ?: "Erase failed")
                appendLine("! Erase failed: ${t.message}")
            }
        }
    }

    /**
     * Post-flash: drop the stale handle, wait for Android's USB subsystem
     * to re-enumerate the chip, then open a fresh driver.
     *
     * Why not just let the user tap Connect: Android's UsbManager caches
     * UsbDevice objects across re-enumeration. Right after flash, the
     * cached object's kernel-side endpoint handles can be stale --
     * openDevice() returns non-null, setParameters returns success,
     * bulkTransfer returns "bytes written", but nothing reaches the
     * firmware (and no exception is thrown, so SerialInputOutputManager
     * doesn't error either). The UI happily reads "Connected" while
     * commands silently fall on the floor.
     *
     * Chrome's Web Serial dodges this by polling the live USB subsystem
     * directly; we mirror that by (a) force-disconnecting, (b) polling
     * usbManager.deviceList (not the cached driver list) for a fresh
     * ESP device, (c) opening the fresh UsbDevice, (d) probing with a
     * newline and waiting for ANY byte back so we know the pipe works
     * before we declare Connected to the UI.
     */
    private suspend fun reconnectAfterFlash() {
        // On the ESP32-S3 native USB-serial-JTAG port AND on UART bridge
        // ports, the USB device stays logically attached while the ESP
        // resets behind it (the host never sees a detach/attach cycle;
        // we've confirmed this by logging deviceName across attempts --
        // same /dev/bus/usb path before and after flash). So the port
        // we already hold open from withExclusivePort is still live.
        // Just wait for firmware to boot behind it and probe.
        //
        // If the probe fails (truly dead handle), THEN fall back to a
        // full disconnect + reopen, which is the right move for the
        // less-common case where Android actually does drop the device.
        if (probeLiveness(waitMs = 2500, attempt = "keep-open")) return
        appendLine("! Open handle isn't responding; trying a full disconnect + reopen")
        if (tryReconnectOnce(bootDelayMs = 1000, attempt = 1)) return
        appendLine("! Reconnect was stale; retrying once more")
        if (tryReconnectOnce(bootDelayMs = 500, attempt = 2)) return
        appendLine("! Still stale after retry. Unplug and replug, then tap Connect.")
    }

    /**
     * Give firmware [waitMs] to boot, then round-trip probe the current
     * open port: watch for any inbound byte (banner / echo) racing
     * against a Write-failed error. Returns true if the pipe is live.
     */
    private suspend fun probeLiveness(waitMs: Long, attempt: String): Boolean {
        delay(waitMs)
        if (serial.state.value != ConnectionState.Connected) {
            appendLine("! Probe $attempt: not connected (${serial.state.value})")
            return false
        }
        val probeOk: Boolean? = withTimeoutOrNull(2000) {
            kotlinx.coroutines.coroutineScope {
                val saw = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                    serial.incoming.first { it.isNotEmpty() }
                    true
                }
                val errored = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                    serial.errors.first { it.contains("Write failed", ignoreCase = true) }
                    false
                }
                delay(200)
                serial.send("")
                kotlinx.coroutines.selects.select<Boolean> {
                    saw.onAwait { it }
                    errored.onAwait { it }
                }
            }
        }
        return when (probeOk) {
            true -> { appendLine("! Probe $attempt: shell is live"); true }
            false -> { appendLine("! Probe $attempt: write failed -- OUT endpoint is stale"); false }
            null -> { appendLine("! Probe $attempt: no response within 2s"); false }
        }
    }

    private suspend fun tryReconnectOnce(bootDelayMs: Long, attempt: Int): Boolean {
        runCatching { serial.disconnect() }
        delay(bootDelayMs)

        val usb = getApplication<Application>().getSystemService(Context.USB_SERVICE) as UsbManager
        val knownVids = setOf(0x303A, 0x1A86, 0x10C4, 0x0403, 0x067B)
        var device: android.hardware.usb.UsbDevice? = null
        repeat(60) {
            device = usb.deviceList.values.firstOrNull { it.vendorId in knownVids }
            if (device != null) return@repeat
            delay(100)
        }
        val freshDevice = device
        if (freshDevice == null) {
            appendLine("! Attempt $attempt: chip didn't re-enumerate within 6s")
            return false
        }

        appendLine("! Attempt $attempt: opening ${freshDevice.deviceName} (id=${freshDevice.deviceId})")
        serial.connect(freshDevice)

        val connected = withTimeoutOrNull(3000) {
            serial.state.first { it == ConnectionState.Connected }
            true
        } == true
        if (!connected) {
            appendLine("! Attempt $attempt: state never reached Connected")
            return false
        }
        return probeLiveness(waitMs = 0, attempt = "reopen-$attempt")
    }

    private fun loadFlashImage(uri: Uri): ByteArray {
        val resolver = getApplication<Application>().contentResolver
        val name = runCatching {
            resolver.query(uri, null, null, null, null)?.use { c ->
                val nameIdx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (nameIdx >= 0 && c.moveToFirst()) c.getString(nameIdx) else null
            }
        }.getOrNull().orEmpty()

        val bytes = resolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "Could not open $name" }
            val looksZip = name.endsWith(".zip", ignoreCase = true) ||
                name.endsWith(".ZIP") ||
                peekIsZip(input)
            if (looksZip) extractMergedBin(input) else input.readBytes()
        }
        validateEspImage(bytes, name)
        return bytes
    }

    private fun peekIsZip(input: java.io.InputStream): Boolean {
        // mark/reset is not guaranteed; the caller only uses this on the
        // first read, so a BufferedInputStream wrapping is overkill. We
        // can't peek on a ContentResolver stream safely, so fall back to
        // false here -- the .zip name check handles the common case, and
        // validateEspImage() catches a misnamed zip downstream.
        return false
    }

    /**
     * Reject anything that doesn't look like an ESP32 flash image before we
     * send it to the ROM. Every ESP32 bootloader starts with 0xE9
     * (ESP_IMAGE_HEADER_MAGIC), but it sits at different flash offsets by
     * chip:
     *   - ESP32-S3 / C3 / C6 / H2 : bootloader at 0x0 -> merged.bin[0]
     *   - ESP32 / S2              : bootloader at 0x1000 -> first 0x1000 of
     *                               merged.bin is 0xFF padding
     *   - ESP32-C5                : bootloader at 0x2000 -> first 0x2000 of
     *                               merged.bin is 0xFF padding
     * So we scan the three possible offsets for 0xE9. Writing those padding
     * bytes to flash is fine -- they just land in flash regions nothing
     * reads. Without this a valid C5 merged.bin got rejected with
     * "first bytes: FF FF FF FF" because the padding is legitimate.
     */
    private fun validateEspImage(bytes: ByteArray, name: String) {
        if (bytes.size < 64 * 1024) {
            throw IllegalArgumentException(
                "File \"$name\" is only ${bytes.size} bytes -- too small to be a GhostESP image."
            )
        }
        val bootloaderOffsets = intArrayOf(0x0, 0x1000, 0x2000)
        val found = bootloaderOffsets.any { off ->
            off < bytes.size && (bytes[off].toInt() and 0xFF) == 0xE9
        }
        if (!found) {
            val head = bytes.take(4).joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
            throw IllegalArgumentException(
                "File \"$name\" doesn't look like an ESP32 image (no bootloader magic at " +
                    "offset 0x0, 0x1000 or 0x2000). Head: $head. Pick a merged.bin or the " +
                    "full board.zip from the CI artifact."
            )
        }
    }

    private fun extractMergedBin(input: java.io.InputStream): ByteArray {
        // Only merged.bin is safe to flash at offset 0 -- it bundles
        // bootloader (0x0), partition table (0x8000) and the app at its
        // real offset. Falling back to firmware.bin or any other .bin and
        // writing it at 0 would overwrite the bootloader with the app and
        // brick the board. If merged.bin isn't present, bail with a clear
        // message instead.
        ZipInputStream(input).use { zip ->
            var entry = zip.nextEntry
            val seen = mutableListOf<String>()
            while (entry != null) {
                val entryName = entry.name.substringAfterLast('/').lowercase()
                if (!entry.isDirectory) seen.add(entryName)
                if (!entry.isDirectory && entryName == "merged.bin") {
                    val buffer = ByteArrayOutputStream()
                    val chunk = ByteArray(8192)
                    while (true) {
                        val n = zip.read(chunk); if (n < 0) break
                        buffer.write(chunk, 0, n)
                    }
                    return buffer.toByteArray()
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
            throw IllegalArgumentException(
                "Zip has no merged.bin (saw: ${seen.joinToString()}). Use the full " +
                    "board .zip from the CI artifact (e.g. Waveshare_C5.zip or " +
                    "LonelyBinary_S3_Gold.zip), not the GitHub Actions wrapper. " +
                    "If you downloaded from the Actions UI, extract the outer " +
                    "artifact-*.zip first and pick the inner .zip."
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        phoneGps.stop()
        phoneBle.stop()
        serial.shutdown()
    }
}
