package com.ghostesp.companion.vm

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ghostesp.companion.data.GhostParser
import com.ghostesp.companion.data.WifiAp
import com.ghostesp.companion.data.WifiAttack
import com.ghostesp.companion.data.WifiStation
import com.ghostesp.companion.serial.ConnectionState
import com.ghostesp.companion.serial.DeviceInfo
import com.ghostesp.companion.serial.UsbSerialManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val MAX_LINES = 2000

enum class ParseMode { None, Aps, Stations }

class GhostViewModel(app: Application) : AndroidViewModel(app) {

    private val serial = UsbSerialManager(app.applicationContext)

    val state: StateFlow<ConnectionState> = serial.state
    val device: StateFlow<DeviceInfo?> = serial.device

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

    val errors = serial.errors.stateIn(viewModelScope, SharingStarted.Eagerly, "")

    private var lineBuffer: StringBuilder = StringBuilder()

    private val _baud = MutableStateFlow(115200)
    val baud: StateFlow<Int> = _baud.asStateFlow()

    private val _history = MutableStateFlow<List<String>>(emptyList())
    val history: StateFlow<List<String>> = _history.asStateFlow()

    // Targets state
    private val apStaging: MutableMap<Int, WifiAp> = linkedMapOf()
    private val stationStaging: MutableMap<Int, WifiStation> = linkedMapOf()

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

    init {
        viewModelScope.launch {
            serial.incoming.collect { chunk -> appendIncoming(chunk) }
        }
        viewModelScope.launch {
            serial.errors.collect { e -> appendLine("! $e") }
        }
    }

    fun connect() = serial.connect()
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
        _log.value = emptyList()
        lineBuffer = StringBuilder()
    }

    // ── Targets: listings ──────────────────────────────────────────────────

    fun refreshAps() = startListing(ParseMode.Aps) {
        apStaging.clear()
        _aps.value = emptyList()
        send("list -a")
    }

    fun refreshStations() = startListing(ParseMode.Stations) {
        stationStaging.clear()
        _stations.value = emptyList()
        send("list -s")
    }

    fun scanAndListAps(seconds: Int = 10) {
        viewModelScope.launch {
            send("scanap $seconds")
            delay(seconds * 1000L + 500L)
            refreshAps()
        }
    }

    fun scanAndListStations(seconds: Int = 20) {
        viewModelScope.launch {
            send("scansta")
            delay(seconds * 1000L)
            send("stopscan")
            delay(300)
            refreshStations()
        }
    }

    fun stopScan() = send("stopscan")

    private fun startListing(mode: ParseMode, action: () -> Unit) {
        _parseMode.value = mode
        action()
        armParseTimeout()
    }

    private fun armParseTimeout() {
        parseTimeoutJob?.cancel()
        parseTimeoutJob = viewModelScope.launch {
            // Hard cap so stray MACs in later output don't drift into the table.
            delay(12_000)
            _parseMode.value = ParseMode.None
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

    fun trackSelectedAp() {
        val one = _selectedApIndices.value.singleOrNull()
        if (one == null) {
            appendLine("! Track AP needs exactly one AP selected.")
            return
        }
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
        viewModelScope.launch {
            send("select -s $sta")
            delay(200)
            send("tracksta")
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
            ParseMode.None -> return
            ParseMode.Aps -> {
                var changed = false
                for (line in newLines) {
                    val ap = GhostParser.parseApLine(line) ?: continue
                    apStaging[ap.index] = ap
                    changed = true
                }
                if (changed) {
                    _aps.value = apStaging.values.sortedBy { it.index }
                    armParseTimeout()
                }
            }
            ParseMode.Stations -> {
                var changed = false
                for (line in newLines) {
                    val st = GhostParser.parseStationLine(line) ?: continue
                    stationStaging[st.index] = st
                    changed = true
                }
                if (changed) {
                    _stations.value = stationStaging.values.sortedBy { it.index }
                    armParseTimeout()
                }
            }
        }
    }

    private fun appendLines(newLines: List<String>) {
        _log.update { prev ->
            val combined = prev + newLines
            if (combined.size <= MAX_LINES) combined
            else combined.takeLast(MAX_LINES)
        }
    }

    private fun appendLine(s: String) { appendLines(listOf(s)) }

    override fun onCleared() {
        super.onCleared()
        serial.disconnect()
    }
}
