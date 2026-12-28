package com.ghostesp.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.ghostesp.companion.data.GhostLinkState
import com.ghostesp.companion.data.GhostLinkStatus
import com.ghostesp.companion.vm.GhostViewModel

/**
 * Compact chip for the top bar. Tappable; opens [GhostLinkPane].
 *
 * Hidden when the link has never been used this session (state == Idle
 * and no discovered peers) so the top bar doesn't carry visual weight
 * for boards that aren't chained.
 */
@Composable
fun GhostLinkChip(status: GhostLinkStatus, onClick: () -> Unit) {
    if (status.state == GhostLinkState.Idle && status.discovered.isEmpty() && status.peerName == null) {
        return
    }
    val label = when (status.state) {
        GhostLinkState.Connected -> status.peerName ?: "Linked"
        GhostLinkState.Handshake -> "Pairing…"
        GhostLinkState.Scanning -> "Discovering…"
        GhostLinkState.Error -> "Link error"
        GhostLinkState.Idle -> "Link"
    }
    FilterChip(
        selected = status.state == GhostLinkState.Connected,
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        leadingIcon = {
            Icon(
                imageVector = when (status.state) {
                    GhostLinkState.Connected -> Icons.Default.Link
                    GhostLinkState.Scanning, GhostLinkState.Handshake -> Icons.Default.Search
                    else -> Icons.Default.Hub
                },
                contentDescription = null,
            )
        },
    )
}

/**
 * Bottom-sheet pane for managing a GhostLink pairing with another
 * GhostESP board. Thin wrapper over the firmware commands:
 *   - Discover    -> `commdiscovery`
 *   - Connect     -> `commconnect <name>` (per discovered row)
 *   - Disconnect  -> `commdisconnect`
 *   - Refresh     -> `commstatus`
 *
 * No forwarding ("commsend") UI yet -- that's phase 1 and gets its own
 * routing selector on each scan / attack button. This pane only cares
 * about the link itself.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GhostLinkPane(vm: GhostViewModel, onDismiss: () -> Unit) {
    val status by vm.ghostLink.collectAsState()
    val sheetState = rememberModalBottomSheetState()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
            Text("GhostLink", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(4.dp))
            Text(
                "Board-to-board UART link. Pair two GhostESP boards to let one " +
                    "run commands on the other — e.g. a C5 delegating BadUSB to an " +
                    "S3, or splitting a scan across two radios.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))

            // Status row: "State: <...>  <spinner while transient>"
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "State: ${status.state.label}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (status.state == GhostLinkState.Scanning || status.state == GhostLinkState.Handshake) {
                    Spacer(Modifier.width(10.dp))
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                    )
                }
            }
            if (status.peerName != null) {
                Text(
                    "Peer: ${status.peerName}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace,
                )
            }

            Spacer(Modifier.height(16.dp))

            // Discovered peers list. The firmware auto-connects to the
            // lexicographically-smaller peer name once both sides see
            // each other, so this list is usually empty on the "winner"
            // and has one entry on the "loser" that's been promoted to
            // the connected peer. We still show it so the user can pick
            // a different peer if several boards are present.
            if (status.discovered.isNotEmpty()) {
                Text("Discovered", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(4.dp))
                for (peer in status.discovered.sorted()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            peer,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                        TextButton(
                            onClick = { vm.connectGhostLinkPeer(peer) },
                            enabled = status.state != GhostLinkState.Connected || status.peerName != peer,
                        ) { Text("Connect") }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            // Action row: Discover / Disconnect / Refresh.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { vm.startGhostLinkDiscovery() },
                    enabled = status.state != GhostLinkState.Scanning,
                ) {
                    Icon(Icons.Default.Search, contentDescription = null)
                    Text(" Discover")
                }
                OutlinedButton(
                    onClick = { vm.disconnectGhostLink() },
                    enabled = status.state == GhostLinkState.Connected || status.state == GhostLinkState.Handshake,
                ) {
                    Icon(Icons.Default.LinkOff, contentDescription = null)
                    Text(" Disconnect")
                }
                TextButton(onClick = { vm.refreshGhostLink() }) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Text(" Refresh")
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
