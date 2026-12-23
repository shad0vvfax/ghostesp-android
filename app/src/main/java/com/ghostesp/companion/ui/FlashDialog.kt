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
                        // Accept .bin and .zip only. */* let the user pick a
                        // PDF; the loader would happily try to flash it.
                        picker.launch(arrayOf(
                            "application/octet-stream",
                            "application/zip",
                            "application/x-zip-compressed",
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
            is FlashState.Verifying -> Status("Verifying flash contents (MD5)...", null)
            is FlashState.Writing -> {
                Status("Writing: ${state.percent}%  (${state.written / 1024} / ${state.total / 1024} KB)", state.percent)
            }
            is FlashState.Finishing -> Status("Finalising, rebooting board...", 100)
            is FlashState.Done -> {
                val kb = state.wroteBytes / 1024
                val sec = state.tookMs / 1000
                val head = if (state.verified) "Done. Verified." else "Done."
                val body = buildString {
                    append("Wrote $kb KB in ${sec}s. ")
                    if (state.verified) {
                        append("MD5 matched -- the bytes on the chip are the ones you picked.")
                    } else {
                        append(state.verifyNote ?: "Verify step didn't run.")
                        append(" (The ROM confirmed each FLASH_DATA block separately, so the write itself is still trustworthy.)")
                    }
                    append("\n\nThe board rebooted into the new firmware. If the terminal stays silent after a few seconds, unplug and replug the USB cable to let Android pick up the new endpoint.")
                }
                Column {
                    Text(head, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        body,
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
