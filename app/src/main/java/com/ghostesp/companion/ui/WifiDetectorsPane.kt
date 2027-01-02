package com.ghostesp.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ghostesp.companion.data.WifiDetection
import com.ghostesp.companion.data.WifiDetectionKind
import com.ghostesp.companion.vm.GhostViewModel

@Composable
fun DetectorsPane(vm: GhostViewModel) {
    val flockActive by vm.flockActive.collectAsState()
    val pineapActive by vm.pineapActive.collectAsState()
    val detections by vm.wifiDetections.collectAsState()
    val flock = detections.filter { it.kind == WifiDetectionKind.Flock }
    val pineap = detections.filter { it.kind == WifiDetectionKind.Pineap }

    Column(modifier = Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        DetectorCard(
            title = "Flock Safety cameras",
            subtitle = "Monitors Wi-Fi beacons/probes for ALPR camera fingerprints (OUI, SSID, IE signatures).",
            command = "flockscan",
            active = flockActive,
            onStart = vm::startFlockScan,
            onStop = vm::stopFlockScan,
            extraAction = {
                TextButton(onClick = vm::refreshFlockList) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Refresh list")
                }
            },
            detections = flock,
        )
        DetectorCard(
            title = "WiFi Pineapple",
            subtitle = "Hops channels, flags rogue APs that respond to any probe SSID or match known Pineapple OUIs. Full pcap on SD.",
            command = "pineap",
            active = pineapActive,
            onStart = vm::startPineap,
            onStop = vm::stopPineap,
            // Flock has a "Refresh list" that re-fetches the firmware's
            // cached hits. PineAP detection is pure streaming -- the
            // firmware emits detections live from the monitor-mode
            // callback and keeps nothing to re-dump -- so the parallel
            // affordance is "Clear hits" (wipe what the phone has
            // accumulated; scan keeps running and fresh hits will
            // arrive).
            extraAction = {
                TextButton(onClick = vm::clearPineapHits) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Clear hits")
                }
            },
            detections = pineap,
        )
        if (detections.isNotEmpty()) {
            TextButton(onClick = vm::clearWifiDetections) { Text("Clear all detections") }
        }
    }
}

@Composable
private fun DetectorCard(
    title: String,
    subtitle: String,
    command: String,
    active: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    extraAction: (@Composable () -> Unit)?,
    detections: List<WifiDetection>,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "$command${if (active) " · active" else ""} · ${detections.size} hit${if (detections.size == 1) "" else "s"}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (active) {
                    // Inline spinner matches the per-tab scan indicators on
                    // the Wi-Fi / BLE / Shell tabs so detector activity is
                    // visually consistent, not just called out in text.
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = onStop) {
                        Icon(Icons.Default.Stop, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Stop")
                    }
                } else {
                    OutlinedButton(onClick = onStart) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Start")
                    }
                }
            }
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
            if (extraAction != null) {
                Row { extraAction() }
            }
            if (detections.isNotEmpty()) {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(detections, key = { "${it.kind}-${it.id}" }) { d -> DetectionRow(d) }
                }
            }
        }
    }
}

@Composable
private fun DetectionRow(d: WifiDetection) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(d.mac, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            d.rssi?.let { Text("${it}dBm", style = MaterialTheme.typography.labelMedium) }
            d.channel?.let { Spacer(Modifier.width(8.dp)); Text("ch$it", style = MaterialTheme.typography.labelMedium) }
        }
        val detail = buildString {
            if (d.label.isNotEmpty()) append(d.label)
            if (d.ssid != null) { if (isNotEmpty()) append(" · "); append(d.ssid) }
            if (d.confidence != null) { if (isNotEmpty()) append(" · "); append(d.confidence) }
            if (d.hits > 0) { if (isNotEmpty()) append(" · "); append("${d.hits} hits") }
        }
        if (detail.isNotEmpty()) {
            Text(detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
