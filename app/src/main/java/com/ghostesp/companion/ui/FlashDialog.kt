package com.ghostesp.companion.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.ghostesp.companion.flash.FlashState
import com.ghostesp.companion.vm.GhostViewModel
import androidx.compose.runtime.collectAsState

/**
 * Pick a .bin / .zip from storage and drive the ESP32-S3 ROM flasher. Shows
 * an inline progress bar during the flash and a result message when done.
 */
@Composable
fun FlashDialog(vm: GhostViewModel, onDismiss: () -> Unit) {
    val state by vm.flashState.collectAsState()

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri -> uri?.let { vm.startFlashFromUri(it) } },
    )

    AlertDialog(
        onDismissRequest = {
            // Don't dismiss mid-flash; only when idle, done or error.
            if (state is FlashState.Idle || state is FlashState.Done || state is FlashState.Error) {
                vm.dismissFlashResult()
                onDismiss()
            }
        },
        title = { Text("Flash firmware") },
        text = { FlashBody(state) },
        confirmButton = {
            when (state) {
                is FlashState.Idle, is FlashState.Done, is FlashState.Error -> {
                    Button(onClick = {
                        // Accept .bin and .zip. Some providers report MIME
                        // as */* for unknown types, so include wildcard too.
                        picker.launch(arrayOf(
                            "application/octet-stream",
                            "application/zip",
                            "application/x-zip-compressed",
                            "*/*",
                        ))
                    }) { Text("Pick file") }
                }
                else -> Text("")
            }
        },
        dismissButton = {
            if (state is FlashState.Idle || state is FlashState.Done || state is FlashState.Error) {
                TextButton(onClick = { vm.dismissFlashResult(); onDismiss() }) { Text("Close") }
            }
        },
    )
}

@Composable
private fun FlashBody(state: FlashState) {
    Column(modifier = Modifier.fillMaxWidth()) {
        when (state) {
            is FlashState.Idle -> {
                Text("Pick a firmware file to flash:", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    "• `.bin` — written to flash at offset 0x0 (use `merged.bin` from a CI build).\n" +
                        "• `.zip` — a CI artifact; the app extracts `merged.bin` from it.\n\n" +
                        "The board is reset into ROM download mode automatically. Keep the USB cable connected until flashing finishes.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                        "Wrote $kb KB in ${sec}s. The board rebooted into the new firmware.\n\n" +
                            "Next step: unplug the USB cable and plug it back in. Android does not always see the ESP32-S3's internal USB reset, so a physical replug is needed to get a fresh serial port. When you replug, the app reconnects on its own -- just tap OK on the \"Open GhostESP\" prompt if Android shows one.",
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
