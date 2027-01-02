package com.ghostesp.companion.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.ghostesp.companion.serial.ConnectionState
import com.ghostesp.companion.vm.GhostViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(vm: GhostViewModel) {
    val state by vm.state.collectAsState()
    val device by vm.device.collectAsState()
    val detectedChip by vm.detectedChip.collectAsState()
    val activeScans by vm.activeScans.collectAsState()
    // Default to Shell (index 4) on first launch so the serial terminal
    // is visible as soon as the chip connects. rememberSaveable keeps
    // whatever tab the user moved to across config changes and process
    // death; the default only applies before they have picked one.
    var tab by rememberSaveable { mutableIntStateOf(4) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("GhostESP")
                        val subtitleColor = when (state) {
                            ConnectionState.Disconnected, ConnectionState.Error ->
                                MaterialTheme.colorScheme.error
                            else -> Color.Unspecified
                        }
                        Text(
                            text = statusLine(state, detectedChip?.displayName ?: device?.productName),
                            style = MaterialTheme.typography.labelSmall,
                            color = subtitleColor,
                        )
                    }
                },
                actions = {
                    // Global "something is scanning" indicator. Shows
                    // whenever ANY scan is in flight anywhere in the app
                    // (Wi-Fi AP, Wi-Fi station, BLE, Flock, Pineap,
                    // wardrive), with a short label naming what's
                    // running, so the user doesn't have to hop back to
                    // the originating tab or to the Terminal to confirm
                    // activity. The board LED only tracks Wi-Fi AP
                    // scans, so this is the one reliable scan-activity
                    // signal the UI has.
                    if (activeScans.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = activeScans.joinToString(", "),
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                    }
                    ConnectionButton(state, vm::connect, vm::disconnect)
                },
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Icon(Icons.Default.GpsFixed, contentDescription = null) },
                    label = { Text("Wi-Fi") },
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Icon(Icons.Default.Bluetooth, contentDescription = null) },
                    label = { Text("BLE") },
                )
                NavigationBarItem(
                    selected = tab == 2,
                    onClick = { tab = 2 },
                    icon = { Icon(Icons.Default.Map, contentDescription = null) },
                    label = { Text("Wardrive") },
                )
                NavigationBarItem(
                    selected = tab == 3,
                    onClick = { tab = 3 },
                    icon = { Icon(Icons.Default.Language, contentDescription = null) },
                    label = { Text("Portal") },
                )
                NavigationBarItem(
                    selected = tab == 4,
                    onClick = { tab = 4 },
                    icon = { Icon(Icons.Default.Terminal, contentDescription = null) },
                    label = { Text("Shell") },
                )
            }
        }
    ) { inner ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner)
        ) {
            when (tab) {
                0 -> TargetsScreen(vm, PaddingValues(0.dp))
                1 -> BleScreen(vm, PaddingValues(0.dp))
                2 -> WardriveScreen(vm, PaddingValues(0.dp))
                3 -> PortalScreen(vm, PaddingValues(0.dp))
                4 -> ShellScreen(vm, PaddingValues(0.dp))
            }
        }
    }
}

@Composable
private fun ConnectionButton(
    state: ConnectionState,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val (label, action) = when (state) {
        ConnectionState.Connected -> "Disconnect" to onDisconnect
        ConnectionState.Opening, ConnectionState.RequestingPermission -> "…" to {}
        else -> "Connect" to onConnect
    }
    TextButton(onClick = { action() }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusDot(state)
            Text(label)
        }
    }
}

@Composable
private fun StatusDot(state: ConnectionState) {
    val color = when (state) {
        ConnectionState.Connected -> Color(0xFF4CAF50)
        ConnectionState.Opening, ConnectionState.RequestingPermission -> Color(0xFFFFC107)
        ConnectionState.Error -> Color(0xFFF44336)
        else -> Color(0xFF9E9E9E)
    }
    Canvas(modifier = Modifier.size(10.dp)) { drawCircle(color = color) }
}

private fun statusLine(state: ConnectionState, product: String?): String = when (state) {
    ConnectionState.Connected -> "Connected · ${product ?: "USB serial"}"
    ConnectionState.Opening -> "Opening…"
    ConnectionState.RequestingPermission -> "Awaiting USB permission…"
    ConnectionState.Error -> "Error"
    ConnectionState.Disconnected -> "Disconnected — plug in your board and tap Connect"
}
