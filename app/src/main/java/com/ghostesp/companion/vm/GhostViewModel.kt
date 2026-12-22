package com.ghostesp.companion.vm

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ghostesp.companion.serial.ConnectionState
import com.ghostesp.companion.serial.DeviceInfo
import com.ghostesp.companion.serial.UsbSerialManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val MAX_LINES = 2000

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

    private fun appendIncoming(chunk: String) {
        lineBuffer.append(chunk)
        var text = lineBuffer.toString()
        if (text.isEmpty()) return
        val lines = text.split('\n')
        if (!text.endsWith('\n')) {
            lineBuffer = StringBuilder(lines.last())
            val finished = lines.dropLast(1).map { it.trimEnd('\r') }
            if (finished.isNotEmpty()) appendLines(finished)
        } else {
            lineBuffer = StringBuilder()
            val finished = lines.dropLast(1).map { it.trimEnd('\r') }
            if (finished.isNotEmpty()) appendLines(finished)
        }
    }

    private fun appendLines(newLines: List<String>) {
        _log.update { prev ->
            val combined = prev + newLines
            if (combined.size <= MAX_LINES) combined
            else combined.takeLast(MAX_LINES)
        }
    }

    private fun appendLine(s: String) {
        appendLines(listOf(s))
    }

    override fun onCleared() {
        super.onCleared()
        serial.disconnect()
    }
}
