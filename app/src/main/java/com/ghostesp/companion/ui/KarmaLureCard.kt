package com.ghostesp.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ghostesp.companion.vm.GhostViewModel

@Composable
fun KarmaLureCard(vm: GhostViewModel) {
    val active by vm.karmaActive.collectAsState()
    val listening by vm.karmaListening.collectAsState()
    val probed by vm.karmaProbedSsids.collectAsState()
    val status by vm.karmaStatus.collectAsState()
    var ssidText by rememberSaveable { mutableStateOf("") }

    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Karma lure", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "Beacons every listed SSID. If a phone nearby has one in its saved-networks list it auto-joins, and this card auto-launches a captive portal for whichever SSID it spoofed.",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(
                value = ssidText,
                onValueChange = { ssidText = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("SSIDs (one per line, max 32)") },
                placeholder = { Text("attwifi\nxfinitywifi\nStarbucks WiFi") },
                minLines = 3,
                maxLines = 6,
                enabled = !active,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (listening) {
                    OutlinedButton(onClick = vm::cancelKarmaProbeSniff) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("Listening… tap to stop")
                    }
                } else {
                    OutlinedButton(
                        onClick = { vm.startKarmaProbeSniff() },
                        enabled = !active,
                    ) {
                        Icon(Icons.Default.Search, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Seed from probes (15s)")
                    }
                }
                if (probed.isNotEmpty()) {
                    TextButton(onClick = {
                        val existing = ssidText.lines().map { it.trim() }.filter { it.isNotEmpty() }.toMutableSet()
                        existing.addAll(probed)
                        ssidText = existing.take(32).joinToString("\n")
                    }) { Text("Add ${probed.size}") }
                }
            }
            if (probed.isNotEmpty()) {
                Text(
                    "Heard: ${probed.take(8).joinToString(", ")}${if (probed.size > 8) ", +${probed.size - 8} more" else ""}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            status?.let {
                Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            // Bottom action row, same pattern as the portal Start/Stop above.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = {
                        val list = ssidText.lines().map { it.trim() }.filter { it.isNotEmpty() }
                        vm.startKarma(list)
                    },
                    enabled = !active && ssidText.isNotBlank() && !listening,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Start karma")
                }
                OutlinedButton(
                    onClick = vm::stopKarma,
                    enabled = active,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Default.Stop, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Stop")
                }
            }
        }
    }
}
