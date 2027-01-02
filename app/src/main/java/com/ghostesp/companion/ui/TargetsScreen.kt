package com.ghostesp.companion.ui

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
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
import com.ghostesp.companion.data.TrackingKind
import com.ghostesp.companion.data.WifiAp
import com.ghostesp.companion.data.WifiAttack
import com.ghostesp.companion.data.WifiBand
import com.ghostesp.companion.data.WifiStation
import com.ghostesp.companion.data.band
import com.ghostesp.companion.serial.ConnectionState
import com.ghostesp.companion.ui.components.TrackingBanner
import com.ghostesp.companion.vm.GhostViewModel
import com.ghostesp.companion.vm.ParseMode

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TargetsScreen(vm: GhostViewModel, padding: PaddingValues) {
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    val state by vm.state.collectAsState()
    val parseMode by vm.parseMode.collectAsState()

    Column(modifier = Modifier.fillMaxSize().padding(padding)) {
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            SegmentedButton(
                selected = tabIndex == 0,
                onClick = { tabIndex = 0 },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3),
            ) { Text("Access points") }
            SegmentedButton(
                selected = tabIndex == 1,
                onClick = { tabIndex = 1 },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3),
            ) { Text("Stations") }
            SegmentedButton(
                selected = tabIndex == 2,
                onClick = { tabIndex = 2 },
                shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3),
            ) { Text("Detectors") }
        }

        TrackingBanner(
            vm = vm,
            accept = setOf(TrackingKind.WifiAp, TrackingKind.WifiStation),
        )

        // Spinner-driver: use scan-intent (wifiScanKind) OR parse-mode, so
        // the indicator stays lit through a long scan window even after
        // parseMode hits its 12 s silence cap waiting for `list -a` / `list
        // -s` results to arrive at the tail end of the scan.
        val wifiScanKind by vm.wifiScanKind.collectAsState()
        when (tabIndex) {
            0 -> ApPane(vm, parseMode == ParseMode.Aps || wifiScanKind == "aps")
            1 -> StationPane(vm, parseMode == ParseMode.Stations || wifiScanKind == "stations")
            2 -> DetectorsPane(vm)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ApPane(vm: GhostViewModel, parsing: Boolean) {
    val aps by vm.aps.collectAsState()
    val selected by vm.selectedApIndices.collectAsState()
    // "All" vs "2.4" vs "5". Null = All. We save the filter so it survives
    // rotation, but reset when a new scan brings in fresh data isn't needed:
    // the filter clamps to available rows naturally, and keeping it lets the
    // user keep the view they want while repeatedly scanning.
    var bandFilter: WifiBand? by rememberSaveable { mutableStateOf<WifiBand?>(null) }
    val visibleAps = remember(aps, bandFilter) {
        if (bandFilter == null) aps else aps.filter { it.band == bandFilter }
    }
    val count24 = remember(aps) { aps.count { it.band == WifiBand.Ghz24 } }
    val count5 = remember(aps) { aps.count { it.band == WifiBand.Ghz5 } }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ScanDurationButton(
                default = 10,
                options = intArrayOf(5, 10, 15, 30, 60, 120),
                onScan = { s -> vm.scanAndListAps(s) },
            )
            OutlinedButton(onClick = { vm.refreshAps() }) { Text("list -a") }
            TextButton(onClick = { vm.stopScan() }) {
                Icon(Icons.Default.Stop, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Stop", maxLines = 1, softWrap = false)
            }
            Spacer(Modifier.weight(1f))
            // Per-tab scan spinner removed; see the top-bar indicator.
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AssistChip(
                onClick = { vm.selectAllAps() },
                label = { Text("Select all") },
                leadingIcon = { Icon(Icons.Default.SelectAll, contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize)) },
            )
            AssistChip(
                onClick = { vm.clearApSelection() },
                label = { Text("Clear (${selected.size})") },
            )
            AssistChip(
                onClick = { vm.trackSelectedAp() },
                label = { Text("trackap") },
            )
        }

        // Band filter. Hide when no scan is in yet (nothing to filter) OR
        // when every AP is on the same band and that band is 2.4 GHz -- the
        // common case on a 2.4-only chip (S3/S2/classic), where the filter
        // would be visual noise. Keep it visible the moment a 5 GHz row
        // shows up so the user can isolate either band on dual-band chips.
        if (count5 > 0 || (count24 > 0 && bandFilter != null)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(
                    selected = bandFilter == null,
                    onClick = { bandFilter = null },
                    label = { Text("All (${aps.size})") },
                )
                FilterChip(
                    selected = bandFilter == WifiBand.Ghz24,
                    onClick = { bandFilter = WifiBand.Ghz24 },
                    label = { Text("2.4 ($count24)") },
                )
                FilterChip(
                    selected = bandFilter == WifiBand.Ghz5,
                    onClick = { bandFilter = WifiBand.Ghz5 },
                    label = { Text("5 ($count5)") },
                )
            }
        }

        Text(
            text = "Tap to select. Multi-select feeds select -a then attack.",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (visibleAps.isEmpty()) {
                item {
                    EmptyState(
                        if (aps.isEmpty()) "No APs yet. Scan or run `list -a`."
                        else "No ${bandFilter?.label ?: ""} APs in this scan."
                    )
                }
            } else {
                items(visibleAps, key = { it.index }) { ap ->
                    ApRow(
                        ap = ap,
                        selected = ap.index in selected,
                        onToggle = { vm.toggleAp(ap.index) },
                    )
                }
            }
        }

        AttackBar(
            // Keep the attack chips visually available so "Select all" /
            // "Clear" on the AP list only affects the AP rows, not the
            // chip row below. If the user taps an attack with nothing
            // selected, show a toast rather than a greyed-out chip.
            hasSelection = selected.isNotEmpty(),
            onAttack = vm::runAttack,
            onStopDeauth = vm::stopDeauth,
        )
    }
}

@Composable
private fun StationPane(vm: GhostViewModel, parsing: Boolean) {
    val stations by vm.stations.collectAsState()
    val selected by vm.selectedStationIndex.collectAsState()

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ScanDurationButton(
                default = 20,
                options = intArrayOf(10, 20, 30, 60, 120, 300),
                onScan = { s -> vm.scanAndListStations(s) },
            )
            OutlinedButton(onClick = { vm.refreshStations() }) { Text("list -s") }
            TextButton(onClick = { vm.stopScan() }) {
                Icon(Icons.Default.Stop, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Stop", maxLines = 1, softWrap = false)
            }
            Spacer(Modifier.weight(1f))
            // Per-tab scan spinner removed; see the top-bar indicator.
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (stations.isEmpty()) {
                item { EmptyState("No stations yet. Scan or run `list -s`.") }
            } else {
                items(stations, key = { it.index }) { st ->
                    StationRow(
                        station = st,
                        selected = st.index == selected,
                        // Tap selected row again to deselect, so there's
                        // still a way to zero out the pick without a
                        // separate Clear button (which was misleading --
                        // it implied multi-select, but firmware's
                        // select -s is single-station only).
                        onPick = {
                            vm.selectStation(if (st.index == selected) null else st.index)
                        },
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
        ) {
            Button(
                onClick = { vm.trackSelectedStation() },
                enabled = selected != null,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("tracksta") }
        }
    }
}

@Composable
private fun ApRow(ap: WifiAp, selected: Boolean, onToggle: () -> Unit) {
    Card(
        onClick = onToggle,
        colors = if (selected) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        else CardDefaults.cardColors(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = selected, onCheckedChange = { onToggle() })
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "#${ap.index}  ${ap.ssid ?: "(hidden)"}",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = ap.bssid,
                    style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                    color = MaterialTheme.colorScheme.secondary,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(top = 2.dp),
                ) {
                    ap.rssi?.let { Text("${it} dBm", style = MaterialTheme.typography.bodySmall) }
                    ap.channel?.let { Text("ch $it", style = MaterialTheme.typography.bodySmall) }
                    ap.band?.let { band ->
                        // Colored band badge so 5 GHz rows pop in a long
                        // mixed list. Tertiary-container for 5 to stand
                        // apart from the primary-container selection color.
                        val (bg, fg) = when (band) {
                            WifiBand.Ghz5 ->
                                MaterialTheme.colorScheme.tertiaryContainer to
                                    MaterialTheme.colorScheme.onTertiaryContainer
                            WifiBand.Ghz24 ->
                                MaterialTheme.colorScheme.surfaceVariant to
                                    MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Text(
                            text = band.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = fg,
                            modifier = Modifier
                                .padding(horizontal = 0.dp)
                                .background(
                                    color = bg,
                                    shape = MaterialTheme.shapes.extraSmall,
                                )
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                    ap.security?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
            RssiBars(ap.rssi)
        }
    }
}

@Composable
private fun StationRow(station: WifiStation, selected: Boolean, onPick: () -> Unit) {
    Card(
        onClick = onPick,
        colors = if (selected) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        else CardDefaults.cardColors(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = onPick)
            Column(modifier = Modifier.weight(1f)) {
                // Row 1: station MAC, with vendor inline when we have one.
                // Vendor often says "Private address" (MAC randomized) --
                // kept verbatim because that is itself useful intel.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "#${station.index}  ${station.mac}",
                        style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp),
                    )
                    station.stationVendor
                        ?.takeIf { !it.equals("Unknown", ignoreCase = true) }
                        ?.let {
                            Text(
                                text = "  · $it",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                }
                // Row 2: associated AP, named when the firmware knows the
                // SSID, BSSID + optional vendor otherwise.
                station.apSsid?.let {
                    Text(
                        text = "AP: $it",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(top = 2.dp),
                ) {
                    station.apBssid?.let { Text("→ $it", style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp)) }
                    station.apVendor
                        ?.takeIf { !it.equals("Unknown", ignoreCase = true) }
                        ?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    station.rssi?.let { Text("${it} dBm", style = MaterialTheme.typography.bodySmall) }
                    station.channel?.let { Text("ch $it", style = MaterialTheme.typography.bodySmall) }
                }
            }
            RssiBars(station.rssi)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AttackBar(hasSelection: Boolean, onAttack: (WifiAttack) -> Unit, onStopDeauth: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    fun ensureSelection(then: () -> Unit) {
        if (hasSelection) then()
        else android.widget.Toast.makeText(
            context,
            "Select at least one AP first.",
            android.widget.Toast.LENGTH_SHORT,
        ).show()
    }
    // Tighten vertical padding so the AP results list above this bar
    // gets the extra room: outer Column 8dp -> 4dp, label padding
    // 6dp -> 2dp, FlowRow gets a 2dp vertical gap so chip rows sit
    // closer together when the flow wraps.
    //
    // The previous FlowRow change alone didn't look any tighter on
    // device: Material 3 enforces a 48 dp minimum touch target on
    // every interactive component, which wraps each 32 dp chip with
    // ~8 dp of transparent padding on every side. That invisible
    // padding was what the user was actually seeing between rows.
    // Opt out of the enforcement just for this bar via
    // LocalMinimumInteractiveComponentSize = Dp.Unspecified so chips
    // sit at their natural height and the verticalArrangement's 2 dp
    // gap is what the user sees.
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        HorizontalDivider()
        Text(
            text = "Attacks",
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(vertical = 2.dp),
        )
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalMinimumInteractiveComponentSize provides androidx.compose.ui.unit.Dp.Unspecified,
        ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            WifiAttack.entries.forEach { atk ->
                FilterChip(
                    selected = false,
                    onClick = { ensureSelection { onAttack(atk) } },
                    label = { Text(atk.label) },
                )
            }
            // Despite the firmware command's legacy name (`stopdeauth`),
            // the handler kills every wifi-attack family -- deauth, HS+deauth,
            // EAPOL, SAE flood, channel switch, GTK, probe/bad-msg/auth
            // flood. Label matches that reality, and error-container styling
            // keeps it visually distinct from the attack-launching chips.
            AssistChip(
                onClick = onStopDeauth,
                leadingIcon = {
                    Icon(Icons.Default.Stop, contentDescription = null,
                        modifier = Modifier.size(AssistChipDefaults.IconSize))
                },
                label = { Text("Stop all attacks") },
                colors = AssistChipDefaults.assistChipColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    labelColor = MaterialTheme.colorScheme.onErrorContainer,
                    leadingIconContentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
                border = null,
            )
        }
        }  // CompositionLocalProvider
    }
}

@Composable
private fun EmptyState(text: String) {
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun RssiBars(rssi: Int?) {
    val bars = when {
        rssi == null -> 0
        rssi >= -55 -> 4
        rssi >= -67 -> 3
        rssi >= -75 -> 2
        rssi >= -85 -> 1
        else -> 0
    }
    val label = when (bars) {
        4 -> "▂▄▆█"
        3 -> "▂▄▆_"
        2 -> "▂▄__"
        1 -> "▂___"
        else -> "____"
    }
    Text(
        text = label,
        style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp),
        color = MaterialTheme.colorScheme.secondary,
        modifier = Modifier.padding(start = 8.dp),
    )
}

/**
 * Split-button pattern: tapping the left half starts a scan at the currently
 * selected duration; tapping the right ▼ half opens a menu to change it.
 * Selection is remembered across recomposition within the tab via rememberSaveable.
 *
 * `default` seeds the first render and dictates the preferred firmware duration
 * for a given scan type (10s works for AP scans in dense areas because our
 * hop-profile sweep finishes in ~4-6s + slack; station scans want 20s+ because
 * stations only reveal themselves when they transmit, so longer = more coverage).
 */
@Composable
private fun ScanDurationButton(
    default: Int,
    options: IntArray,
    onScan: (Int) -> Unit,
) {
    var seconds by rememberSaveable { mutableIntStateOf(default) }
    var expanded by remember { mutableStateOf(false) }
    // IconButton (not TextButton) keeps the chevron at 32.dp instead of the
    // 48.dp min touch target a TextButton reserves. That ~16dp saving is what
    // keeps the parent Row -- Scan + ▼ + list + Stop -- on one line on narrow
    // phones instead of letting "Stop" text wrap character-per-line.
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = { onScan(seconds) }) {
            Icon(Icons.Default.Refresh, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Scan (${seconds}s)", maxLines = 1, softWrap = false)
        }
        IconButton(
            onClick = { expanded = true },
            modifier = Modifier.size(32.dp),
        ) {
            Icon(Icons.Default.ArrowDropDown, contentDescription = "Change scan duration")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { s ->
                DropdownMenuItem(
                    text = { Text("${s}s${if (s == seconds) "  ✓" else ""}") },
                    onClick = { seconds = s; expanded = false },
                )
            }
        }
    }
}

