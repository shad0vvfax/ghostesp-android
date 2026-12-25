package com.ghostesp.companion.ui

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ghostesp.companion.serial.ConnectionState
import com.ghostesp.companion.vm.GhostViewModel

@Composable
fun BadUsbScreen(vm: GhostViewModel, padding: PaddingValues) {
    val state by vm.state.collectAsState()
    val device by vm.device.collectAsState()
    val scripts by vm.badusbScripts.collectAsState()
    val running by vm.badusbRunning.collectAsState()
    val jiggler by vm.badusbJiggler.collectAsState()
    val keyboardOn by vm.badusbKeyboard.collectAsState()
    val trackpadOn by vm.badusbTrackpad.collectAsState()

    val scroll = rememberScrollState()

    Column(
        modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state != ConnectionState.Connected) {
            Text(
                "Not connected. Plug in the UART bridge port and tap Connect.",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        } else if (device?.vendorId == 0x303A) {
            // Native USB-serial-JTAG VID. Starting BadUSB on this port
            // will tear down serial comms because TinyUSB takes the USB
            // peripheral for HID.
            NativePortWarning()
        }

        ScriptPane(scripts, running, onRefresh = vm::refreshBadusbScripts,
            onRun = vm::runBadusbScript,
            onRunBuiltin = vm::runBadusbBuiltin,
            onStop = vm::stopBadusb,
            enabled = state == ConnectionState.Connected)

        LiveTypePane(enabled = state == ConnectionState.Connected && !running,
            onType = vm::typeBadusbText)

        JigglerPane(jiggler,
            onStart = vm::startBadusbJiggler,
            onStop = vm::stopBadusbJiggler,
            enabled = state == ConnectionState.Connected && !running)

        TrackpadPane(trackpadOn,
            onStart = vm::startBadusbTrackpad,
            onStop = vm::stopBadusbTrackpad,
            onMove = vm::badusbMouseMove,
            onButton = vm::badusbMouseButton,
            onWheel = vm::badusbMouseWheel,
            enabled = state == ConnectionState.Connected)

        IdentityPane(enabled = state == ConnectionState.Connected && !running,
            onApply = vm::badusbSetIdentity,
            onLayout = vm::badusbSetLayout)

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun NativePortWarning() {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
            Spacer(Modifier.width(8.dp))
            Column {
                Text("Connected via native USB", fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onErrorContainer)
                Text(
                    "Starting BadUSB will tear down this serial connection. Disconnect, replug via the UART bridge port (CH343), reconnect, then try again.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
    }
}

@Composable
private fun ScriptPane(
    scripts: List<String>,
    running: Boolean,
    onRefresh: () -> Unit,
    onRun: (String) -> Unit,
    onRunBuiltin: () -> Unit,
    onStop: () -> Unit,
    enabled: Boolean,
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("DuckyScripts on SD", style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = onRefresh, enabled = enabled) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Text(" Refresh")
                }
            }
            Text("Place .txt scripts in /mnt/ghostesp/badusb/ on the SD card.",
                style = MaterialTheme.typography.labelMedium)
            if (scripts.isEmpty()) {
                Text("No scripts loaded yet — tap Refresh.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                scripts.forEach { name ->
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { onRun(name) }, enabled = enabled && !running) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                            Text(" Run")
                        }
                    }
                }
            }
            HorizontalDivider()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onRunBuiltin, enabled = enabled && !running,
                    modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Run builtin")
                }
                OutlinedButton(onClick = onStop, enabled = running, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Stop, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Stop")
                }
            }
            if (running) {
                Text("Script running…", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun LiveTypePane(enabled: Boolean, onType: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Type text (badusb type)", style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold)
            Text("Sends keystrokes through the active HID keyboard. Run `badusb keyboard_start` first or let the script do it.",
                style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = text, onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Text to type") },
                enabled = enabled, maxLines = 4,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onType(text); text = "" }, enabled = enabled && text.isNotEmpty(),
                    modifier = Modifier.weight(1f)) {
                    Text("Type")
                }
            }
        }
    }
}

@Composable
private fun JigglerPane(active: Boolean, onStart: () -> Unit, onStop: () -> Unit, enabled: Boolean) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Mouse jiggler", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("Small periodic mouse moves to keep the target awake (defeats screensaver / idle timeout).",
                    style = MaterialTheme.typography.bodySmall)
            }
            Switch(
                checked = active,
                onCheckedChange = { if (it) onStart() else onStop() },
                enabled = enabled,
            )
        }
    }
}

@Composable
private fun TrackpadPane(
    active: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onMove: (Int, Int) -> Unit,
    onButton: (Int) -> Unit,
    onWheel: (Int) -> Unit,
    enabled: Boolean,
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Trackpad (HID mouse)", style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Switch(checked = active, onCheckedChange = { if (it) onStart() else onStop() },
                    enabled = enabled)
            }
            if (active) {
                // Drag on the pad surface = relative mouse move; each Material
                // box tap sends a button click.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .pointerInput(enabled) {
                            detectDragGestures { _, drag ->
                                onMove(drag.x.toInt(), drag.y.toInt())
                            }
                        },
                ) {
                    Card(
                        modifier = Modifier.fillMaxSize(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("Drag here to move pointer", style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onButton(1); onButton(0) }, modifier = Modifier.weight(1f)) {
                        Text("Left click")
                    }
                    OutlinedButton(onClick = { onButton(2); onButton(0) }, modifier = Modifier.weight(1f)) {
                        Text("Right click")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onWheel(5) }, modifier = Modifier.weight(1f)) { Text("Scroll ▲") }
                    OutlinedButton(onClick = { onWheel(-5) }, modifier = Modifier.weight(1f)) { Text("Scroll ▼") }
                }
            } else {
                Text("Enable to show the drag surface and click/scroll controls.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun IdentityPane(
    enabled: Boolean,
    onApply: (String?, String?, String?, String?, Boolean?) -> Unit,
    onLayout: (Int) -> Unit,
) {
    var vid by rememberSaveable { mutableStateOf("") }
    var pid by rememberSaveable { mutableStateOf("") }
    var mfr by rememberSaveable { mutableStateOf("") }
    var prod by rememberSaveable { mutableStateOf("") }
    var randomize by rememberSaveable { mutableStateOf(false) }
    var layout by rememberSaveable { mutableStateOf(0) }

    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("USB device identity", style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold)
            Text("Spoof what the target sees. Leave a field blank to keep its current value. Applied on the next run.",
                style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = vid, onValueChange = { vid = it },
                    modifier = Modifier.weight(1f),
                    label = { Text("VID (hex)") }, placeholder = { Text("046D") },
                    enabled = enabled, singleLine = true)
                OutlinedTextField(value = pid, onValueChange = { pid = it },
                    modifier = Modifier.weight(1f),
                    label = { Text("PID (hex)") }, placeholder = { Text("C31C") },
                    enabled = enabled, singleLine = true)
            }
            OutlinedTextField(value = mfr, onValueChange = { mfr = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Manufacturer") }, placeholder = { Text("Logitech") },
                enabled = enabled, singleLine = true)
            OutlinedTextField(value = prod, onValueChange = { prod = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Product") }, placeholder = { Text("USB Keyboard") },
                enabled = enabled, singleLine = true)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Randomize on each run", modifier = Modifier.weight(1f))
                Switch(checked = randomize, onCheckedChange = { randomize = it }, enabled = enabled)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Layout", style = MaterialTheme.typography.labelLarge)
                listOf(0 to "US", 1 to "UK", 2 to "DE", 3 to "FR", 4 to "ES").forEach { (code, lbl) ->
                    FilterChip(selected = layout == code, onClick = { layout = code; onLayout(code) },
                        label = { Text(lbl) }, enabled = enabled)
                }
            }
            Button(onClick = { onApply(vid, pid, mfr, prod, randomize) },
                enabled = enabled && (vid.isNotBlank() || pid.isNotBlank() || mfr.isNotBlank() || prod.isNotBlank()),
                modifier = Modifier.fillMaxWidth()) {
                Text("Apply identity")
            }
            AssistChip(onClick = {}, label = { Text("USB-OTG is active until you unplug the board") })
        }
    }
}
