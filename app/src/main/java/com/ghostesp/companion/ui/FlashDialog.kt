package com.ghostesp.companion.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.ghostesp.companion.flash.FlashState
import com.ghostesp.companion.vm.GhostViewModel

/**
 * Pick a .bin / .zip from storage and drive the ESP32-S3 ROM flasher. Shows
 * an inline progress bar during the flash and a result message when done.
 */
@Composable
fun FlashDialog(vm: GhostViewModel, onDismiss: () -> Unit) {
    val state by vm.flashState.collectAsState()
    var showAdvanced by remember { mutableStateOf(false) }
    var confirmErase by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri -> uri?.let { vm.startFlashFromUri(it) } },
    )

    val idleOrDone = state is FlashState.Idle || state is FlashState.Done || state is FlashState.Error

    AlertDialog(
        onDismissRequest = {
            if (idleOrDone) { vm.dismissFlashResult(); onDismiss() }
        },
        title = { Text("Flash firmware") },
        text = { FlashBody(state) },
        confirmButton = {
            if (idleOrDone) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = {
                        picker.launch(arrayOf(
                            "application/octet-stream",
                            "application/zip",
                            "application/x-zip-compressed",
                        ))
                    }) { Text("Pick file") }
                    OutlinedButton(onClick = { showAdvanced = true }) { Text("Advanced") }
                }
            }
        },
        dismissButton = {
            if (idleOrDone) {
                Row {
                    TextButton(onClick = { confirmErase = true }) { Text("Erase chip") }
                    TextButton(onClick = { vm.dismissFlashResult(); onDismiss() }) { Text("Close") }
                }
            }
        },
    )

    if (showAdvanced) {
        AdvancedFlashDialog(
            vm = vm,
            onDismiss = { showAdvanced = false },
        )
    }
    if (confirmErase) {
        AlertDialog(
            onDismissRequest = { confirmErase = false },
            title = { Text("Erase entire chip?") },
            text = {
                Text(
                    "This wipes every byte of SPI flash. The chip will have no " +
                        "firmware and won't boot until you flash something onto it.",
                    style = MaterialTheme.typography.bodySmall,
                )
            },
            confirmButton = {
                Button(onClick = {
                    confirmErase = false
                    vm.startEraseFlash()
                }) { Text("Erase") }
            },
            dismissButton = {
                TextButton(onClick = { confirmErase = false }) { Text("Cancel") }
            },
        )
    }
}

private data class AdvancedEntry(val uri: Uri, val name: String, val offsetHex: String)

@Composable
private fun AdvancedFlashDialog(vm: GhostViewModel, onDismiss: () -> Unit) {
    // Common presets: bootloader @ 0x0, partitions @ 0x8000, app @ 0x10000.
    // User can edit each offset before flashing.
    var entries by remember { mutableStateOf(listOf<AdvancedEntry>()) }
    var pendingOffsetHex by remember { mutableStateOf("0x10000") }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri ->
            if (uri != null) {
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "image.bin"
                entries = entries + AdvancedEntry(uri, name, pendingOffsetHex)
                // Offer a sensible next offset: if they just added @0x0,
                // suggest 0x8000; after 0x8000 suggest 0x10000.
                pendingOffsetHex = when (pendingOffsetHex.lowercase()) {
                    "0x0", "0" -> "0x8000"
                    "0x8000" -> "0x10000"
                    else -> pendingOffsetHex
                }
            }
        },
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Advanced flash") },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    "Flash multiple .bin files at specific offsets in one ROM session. " +
                        "Common ESP32-S3 layout: bootloader @ 0x0, partitions @ 0x8000, app @ 0x10000.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = pendingOffsetHex,
                        onValueChange = { pendingOffsetHex = it },
                        label = { Text("Next offset") },
                        singleLine = true,
                        modifier = Modifier.width(140.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = {
                        picker.launch(arrayOf("application/octet-stream", "*/*"))
                    }) { Text("Add image") }
                }
                Spacer(Modifier.height(8.dp))
                if (entries.isEmpty()) {
                    Text(
                        "No images queued yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    entries.forEachIndexed { i, e ->
                        Divider()
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(e.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                                Text("@ ${e.offsetHex}", style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = {
                                entries = entries.toMutableList().also { it.removeAt(i) }
                            }) { Icon(Icons.Default.Delete, contentDescription = "remove") }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = entries.isNotEmpty(),
                onClick = {
                    val parsed = entries.mapNotNull { e ->
                        val off = parseOffset(e.offsetHex) ?: return@mapNotNull null
                        e.uri to off
                    }
                    if (parsed.size == entries.size) {
                        vm.startAdvancedFlash(parsed)
                        onDismiss()
                    }
                },
            ) { Text("Flash all") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

private fun parseOffset(s: String): Int? {
    val trimmed = s.trim()
    return runCatching {
        if (trimmed.startsWith("0x", ignoreCase = true)) trimmed.substring(2).toInt(16)
        else trimmed.toInt(16) // UI only hands us hex-looking strings
    }.getOrNull()
}

@Composable
private fun FlashBody(state: FlashState) {
    Column(modifier = Modifier.fillMaxWidth()) {
        when (state) {
            is FlashState.Idle -> {
                Text("Pick a firmware file to flash:", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    "• `.bin` — a merged firmware image, written to flash at offset 0x0.\n" +
                        "• `.zip` — an archive containing a merged firmware `.bin`; the app extracts it automatically.\n\n" +
                        "The board is reset into ROM download mode automatically. Keep the USB cable connected until flashing finishes.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                // Reliable-port guidance. Boards with two USB ports (S3 Lonely
                // Binary: CH340K UART + native USB-C; C5 Waveshare: CH343P
                // UART + native USB-C) flash reliably from the UART port but
                // the native USB-C port often fails mid-write on Android.
                // The chip re-enumerates when we pulse DTR/RTS to enter ROM,
                // which fires Android's USB attach dialog and revokes the
                // in-flight permission; esptool docs call out the same class
                // of issue for "USB-Serial/JTAG" ports (unstable flashing /
                // Errno 71). UART bridges are immune because reset happens
                // inside the bridge and Android never sees a disconnect.
                Text(
                    "Reliable port: use the UART port (CH340K / CH343P), not " +
                        "the native USB-C on the chip. UART bumps to 460800 baud and " +
                        "the chip never re-enumerates mid-flash; the native USB-C " +
                        "port on the S3/C5 often fails partway through because " +
                        "Android revokes USB permission when the chip re-enumerates " +
                        "into ROM mode.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            is FlashState.Preparing -> Status(state.message, null)
            is FlashState.Resetting -> Status("Resetting board into ROM download mode...", null)
            is FlashState.Syncing -> Status("Handshaking with bootloader...", null)
            is FlashState.Erasing -> Status("Erasing flash region...", null)
            is FlashState.Writing -> {
                Status("Writing: ${state.percent}%  (${state.written / 1024} / ${state.total / 1024} KB)", state.percent)
            }
            is FlashState.Finishing -> Status("Finalising, rebooting board...", 100)
            is FlashState.Done -> {
                val kb = state.wroteBytes / 1024
                val sec = state.tookMs / 1000
                Column {
                    Text("Done.", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Wrote $kb KB in ${sec}s.\nmd5 ${state.md5}\n\n" +
                            "The board rebooted into the new firmware. If the terminal stays silent after a few seconds, unplug and replug the USB cable.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            is FlashState.Error -> {
                Column {
                    Text("Failed.", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(4.dp))
                    Text(state.message, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    // When the error looks like a USB-queue failure or a
                    // ROM-command timeout, both of which are what the native
                    // USB-C port on the S3/C5 tends to produce once Android
                    // revokes permission during the chip's re-enumeration,
                    // point the user at the UART port -- that path works
                    // reliably and this is the single most common fix.
                    val m = state.message
                    val nativeUsbSmell = "rc=-1" in m ||
                        "Queueing USB" in m ||
                        "Protocol error" in m ||
                        "Timed out waiting for 0x3" in m ||
                        "Timed out waiting for 0x2" in m
                    if (nativeUsbSmell) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Try the UART port (CH340K / CH343P) instead of the native " +
                                "USB-C on the chip. The native port's re-enumeration during " +
                                "ROM entry races Android's USB permission grant and loses " +
                                "most of the time; the UART bridge handles reset internally " +
                                "and Android never sees a disconnect.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Status(text: String, percent: Int?) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text, style = MaterialTheme.typography.bodyMedium)
        if (percent != null) {
            LinearProgressIndicator(
                progress = { percent / 100f },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}
