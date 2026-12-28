package com.ghostesp.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ghostesp.companion.data.BleDevice
import com.ghostesp.companion.data.BleKind
import com.ghostesp.companion.data.BleSpamType
import com.ghostesp.companion.data.TrackingKind
import com.ghostesp.companion.serial.ConnectionState
import com.ghostesp.companion.ui.components.TrackingBanner
import com.ghostesp.companion.vm.BleMode
import com.ghostesp.companion.vm.GhostViewModel
import com.ghostesp.companion.vm.ParseMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BleScreen(vm: GhostViewModel, padding: PaddingValues) {
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    val state by vm.state.collectAsState()
    val parseMode by vm.parseMode.collectAsState()
    val running by vm.bleScanRunning.collectAsState()
    val mode = BleMode.entries[tabIndex]

    Column(modifier = Modifier.fillMaxSize().padding(padding)) {
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            BleMode.entries.forEachIndexed { i, m ->
                SegmentedButton(
                    selected = tabIndex == i,
                    onClick = { tabIndex = i },
                    shape = SegmentedButtonDefaults.itemShape(index = i, count = BleMode.entries.size),
                ) { Text(bleModeLabel(m)) }
            }
        }


        TrackingBanner(vm = vm, accept = setOf(TrackingKind.Ble))

        BlePane(
            vm = vm,
            mode = mode,
            // Spinner reflects scan intent (Scan / Refresh tapped, not yet
            // Stopped). The parseMode OR used to help here but it also hid
            // the spinner when a sparse scan (AirTags, bledetect) went 12 s
            // without new output, because parseMode self-resets on its
            // hard cap. _bleScanRunning is only cleared by stopBle, so
            // this reads "user asked for a scan and hasn't stopped it".
            parsing = running == mode,
        )
    }
}

private fun ParseMode.toBleMode(): BleMode? = when (this) {
    ParseMode.BleAdv -> BleMode.Advertisers
    ParseMode.BleAirtags -> BleMode.AirTags
    ParseMode.BleDetect -> BleMode.Detected
    ParseMode.BleFlippers -> BleMode.Flippers
    else -> null
}

private fun bleModeLabel(mode: BleMode) = when (mode) {
    BleMode.Advertisers -> "Adverts"
    BleMode.AirTags -> "AirTags"
    BleMode.Detected -> "Detected"
    BleMode.Flippers -> "Flippers"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BlePane(vm: GhostViewModel, mode: BleMode, parsing: Boolean) {
    val devices by vm.bleDevicesFor(mode).collectAsState()
    val selected by vm.bleSelectedFor(mode).collectAsState()
    val following by vm.bleFollowing.collectAsState()
    val spamActive by vm.bleSpamActive.collectAsState()

    var confirmSpoof by remember { mutableStateOf<BleDevice?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(onClick = { vm.scanBle(mode) }) {
                Icon(Icons.Default.Bluetooth, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Scan")
            }
            OutlinedButton(onClick = { vm.refreshBle(mode) }) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text(refreshLabelFor(mode))
            }
            TextButton(onClick = { vm.stopBle(mode) }) {
                Icon(Icons.Default.Stop, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Stop")
            }
            Spacer(Modifier.weight(1f))
            if (parsing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                )
            }
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AssistChip(onClick = { vm.clearBle(mode) }, label = { Text("Clear list") })
            if (following != null) {
                AssistChip(onClick = { vm.unfollowBle() }, label = { Text("Untrack #$following") })
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (devices.isEmpty()) {
                item { EmptyBle(mode) }
            } else {
                items(devices, key = { it.index }) { d ->
                    BleRow(
                        device = d,
                        selected = d.index == selected,
                        onSelect = { vm.selectBle(mode, d.index) },
                    )
                }
            }
        }

        SelectionActions(
            mode = mode,
            selected = devices.firstOrNull { it.index == selected },
            onFollow = { vm.followBle(it.index) },
            onSpoof = { confirmSpoof = it },
        )

        HorizontalDivider()
        SpamPanel(
            active = spamActive,
            onStart = { type, name -> vm.startBleSpam(type, name) },
            onRename = { vm.renameBleSpam(it) },
            onStop = { vm.stopBleSpam() },
        )
    }

    confirmSpoof?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmSpoof = null },
            title = { Text("Spoof AirTag #${target.index}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("The board will advertise this device's AirTag identity until you tap stopspoof. Use only on devices you own or have permission to test.")
                    Text(
                        text = (target.name ?: "(no name)") + "  " + target.mac,
                        style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    vm.spoofAirtag(target.index)
                    confirmSpoof = null
                }) { Text("Spoof") }
            },
            dismissButton = { TextButton(onClick = { confirmSpoof = null }) { Text("Cancel") } },
        )
    }
}

private fun refreshLabelFor(mode: BleMode) = when (mode) {
    BleMode.Advertisers -> "listadv"
    BleMode.AirTags -> "list -airtags"
    BleMode.Detected -> "bledetect -l"
    BleMode.Flippers -> "listadv"
}

@Composable
private fun BleRow(device: BleDevice, selected: Boolean, onSelect: () -> Unit) {
    Card(
        onClick = onSelect,
        colors = if (selected) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        else CardDefaults.cardColors(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = onSelect)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "#${device.index}  ${device.name ?: "(no name)"}",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = device.mac,
                    style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                    color = MaterialTheme.colorScheme.secondary,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(top = 2.dp),
                ) {
                    device.rssi?.let { Text("${it} dBm", style = MaterialTheme.typography.bodySmall) }
                    device.vendor?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    KindChip(device.kind)
                }
            }
            RssiBarsSmall(device.rssi)
        }
    }
}

@Composable
private fun KindChip(kind: BleKind) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Text(
            text = kind.label,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}

@Composable
private fun RssiBarsSmall(rssi: Int?) {
    val label = when {
        rssi == null -> "____"
        rssi >= -55 -> "▂▄▆█"
        rssi >= -67 -> "▂▄▆_"
        rssi >= -75 -> "▂▄__"
        rssi >= -85 -> "▂___"
        else -> "____"
    }
    Text(
        text = label,
        style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp),
        color = MaterialTheme.colorScheme.secondary,
        modifier = Modifier.padding(start = 8.dp),
    )
}

@Composable
private fun SelectionActions(
    mode: BleMode,
    selected: BleDevice?,
    onFollow: (BleDevice) -> Unit,
    onSpoof: (BleDevice) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (mode) {
            BleMode.Detected -> {
                OutlinedButton(
                    onClick = { selected?.let(onFollow) },
                    enabled = selected != null,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Default.Visibility, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Follow (-t)")
                }
                Button(
                    onClick = { selected?.let(onSpoof) },
                    enabled = selected != null,
                    modifier = Modifier.weight(1f),
                ) { Text("Spoof (-sp)") }
            }
            else -> {
                Text(
                    text = selectionHint(mode, selected),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }
}

private fun selectionHint(mode: BleMode, selected: BleDevice?): String = when {
    selected == null -> "Tap a row to select."
    mode == BleMode.AirTags -> "Selected #${selected.index}. Use the Detected pane to spoof."
    else -> "Selected #${selected.index} · ${selected.mac}"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpamPanel(
    active: BleSpamType?,
    onStart: (BleSpamType, String?) -> Unit,
    onRename: (String) -> Unit,
    onStop: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("BLE spam", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            active?.let {
                Text(
                    text = "Active: ${it.label}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(end = 6.dp),
                )
            }
            // Always visible so Stop is discoverable without checking state;
            // enabled only when a spammer is actually running. Error-container
            // styling matches the Wi-Fi "Stop all attacks" chip pattern.
            AssistChip(
                onClick = onStop,
                enabled = active != null,
                leadingIcon = {
                    Icon(Icons.Default.Stop, contentDescription = null,
                        modifier = Modifier.size(AssistChipDefaults.IconSize))
                },
                label = { Text("Stop spam") },
                colors = AssistChipDefaults.assistChipColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    labelColor = MaterialTheme.colorScheme.onErrorContainer,
                    leadingIconContentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
                border = null,
            )
        }
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(20) },
            label = { Text("Custom name (optional, max 20)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            BleSpamType.entries.forEach { t ->
                FilterChip(
                    selected = active == t,
                    onClick = { onStart(t, name) },
                    label = { Text(t.label) },
                )
            }
            if (active != null) {
                AssistChip(onClick = { if (name.isNotBlank()) onRename(name) }, label = { Text("Rename") })
            }
        }
    }
}

@Composable
private fun EmptyBle(mode: BleMode) {
    val hint = when (mode) {
        BleMode.Advertisers -> "No advertisers. Tap Scan (blescan -adv) or listadv."
        BleMode.AirTags -> "No AirTags. Tap Scan (blescan -a) or list -airtags."
        BleMode.Detected -> "No detections. Tap Scan (bledetect) then bledetect -l."
        BleMode.Flippers -> "No Flippers. Tap Scan (blescan -f)."
    }
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
