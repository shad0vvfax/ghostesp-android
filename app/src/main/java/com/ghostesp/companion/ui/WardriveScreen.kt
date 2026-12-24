package com.ghostesp.companion.ui

import android.Manifest
import android.os.Build
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Map
import androidx.compose.material3.IconButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ghostesp.companion.data.ObservationKind
import com.ghostesp.companion.data.WardriveObservation
import com.ghostesp.companion.serial.ConnectionState
import com.ghostesp.companion.ui.components.WardriveMap
import com.ghostesp.companion.vm.GhostViewModel
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WardriveScreen(vm: GhostViewModel, padding: PaddingValues) {
    val state by vm.state.collectAsState()
    val active by vm.wardrivingActive.collectAsState()
    val fix by vm.gpsFix.collectAsState()
    // Map size cycle: Small (default) -> Big -> Hidden -> Small. 0dp hides.
    var mapHeightDp by remember { mutableStateOf(180) }
    val trail by vm.gpsTrail.collectAsState()
    val obs by vm.observations.collectAsState()
    val gpsSource by vm.gpsSource.collectAsState()
    val wdMode by vm.wdMode.collectAsState()
    val wdError by vm.wdError.collectAsState()
    val context = LocalContext.current

    val exporter = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val rows = vm.exportWardriveCsv(uri)
        Toast.makeText(
            context,
            if (rows != null) "Exported $rows rows" else "Export failed",
            Toast.LENGTH_SHORT,
        ).show()
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        val gpsNeeded = gpsSource == GhostViewModel.GpsSource.Phone
        val gpsOk = !gpsNeeded ||
            result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        // BLE perms are either both granted (API 31+) or N/A (<=30, install-time).
        val bleOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            wdMode != GhostViewModel.WdMode.Dual ||
            (result[Manifest.permission.BLUETOOTH_SCAN] == true &&
                result[Manifest.permission.BLUETOOTH_CONNECT] == true)
        if (gpsOk && bleOk) {
            vm.startWardriving()
        } else if (!gpsOk) {
            Toast.makeText(context, "Location denied; cannot use phone GPS", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(context, "Bluetooth denied; Dual mode needs phone BT", Toast.LENGTH_LONG).show()
        }
    }

    fun buildPermissionRequest(): Array<String> {
        val perms = mutableListOf<String>()
        if (gpsSource == GhostViewModel.GpsSource.Phone && !vm.phoneGpsPermissionGranted()) {
            perms += Manifest.permission.ACCESS_FINE_LOCATION
            perms += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        if (wdMode == GhostViewModel.WdMode.Dual && !vm.phoneBlePermissionGranted()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                perms += Manifest.permission.BLUETOOTH_SCAN
                perms += Manifest.permission.BLUETOOTH_CONNECT
            } else {
                // Pre-31: BLE scan needs FINE_LOCATION.
                perms += Manifest.permission.ACCESS_FINE_LOCATION
            }
        }
        return perms.toTypedArray()
    }

    Column(modifier = Modifier.fillMaxSize().padding(padding)) {
        if (state != ConnectionState.Connected) {
            Text(
                text = "Not connected. Plug in the board and tap Connect.",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!active) {
                Button(
                    onClick = {
                        val perms = buildPermissionRequest()
                        if (perms.isNotEmpty()) permissionLauncher.launch(perms)
                        else vm.startWardriving()
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Start")
                }
            } else {
                OutlinedButton(onClick = { vm.stopWardriving() }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Stop, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Stop")
                }
            }
            TextButton(onClick = { vm.clearWardriveData() }) { Text("Clear") }
            TextButton(onClick = {
                val fx = fix
                val pos: Pair<Double, Double>? = fx?.let { it.lat to it.lon }
                    ?: obs.values.maxByOrNull { it.rssi ?: -200 }?.let { it.lat to it.lon }
                if (pos == null) {
                    Toast.makeText(context, "No position yet", Toast.LENGTH_SHORT).show()
                } else {
                    val (lat, lon) = pos
                    val uri = Uri.parse(
                        String.format(Locale.US, "geo:0,0?q=%.6f,%.6f(GhostESP)", lat, lon)
                    )
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                        .onFailure { Toast.makeText(context, "No maps app", Toast.LENGTH_SHORT).show() }
                }
            }) {
                Icon(Icons.Default.Map, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Open in Maps")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("GPS:", style = MaterialTheme.typography.labelMedium)
            FilterChip(
                selected = gpsSource == GhostViewModel.GpsSource.Phone,
                onClick = {
                    vm.setGpsSource(GhostViewModel.GpsSource.Phone)
                    if (!vm.phoneGpsPermissionGranted()) {
                        permissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION,
                            )
                        )
                    }
                },
                label = { Text("Phone") },
            )
            FilterChip(
                selected = gpsSource == GhostViewModel.GpsSource.Device,
                onClick = { vm.setGpsSource(GhostViewModel.GpsSource.Device) },
                label = { Text("Board") },
            )
            if (gpsSource == GhostViewModel.GpsSource.Phone && !vm.phoneGpsPermissionGranted()) {
                Text(
                    "permission needed",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Radio:", style = MaterialTheme.typography.labelMedium)
            FilterChip(
                selected = wdMode == GhostViewModel.WdMode.WiFi,
                onClick = { vm.setWdMode(GhostViewModel.WdMode.WiFi) },
                label = { Text("Wi-Fi") },
            )
            FilterChip(
                selected = wdMode == GhostViewModel.WdMode.Ble,
                onClick = { vm.setWdMode(GhostViewModel.WdMode.Ble) },
                label = { Text("BLE") },
            )
            FilterChip(
                selected = wdMode == GhostViewModel.WdMode.Dual,
                onClick = { vm.setWdMode(GhostViewModel.WdMode.Dual) },
                label = { Text("Dual") },
            )
            Text(
                "Dual = board Wi-Fi + phone BT",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (wdError != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "wdstream: ${wdError}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { vm.clearWdError() }) { Text("Dismiss") }
            }
        }

        StatusRow(
            active = active,
            lat = fix?.lat,
            lon = fix?.lon,
            sats = fix?.satellites,
            observations = obs.size,
            trailPoints = trail.size,
        )

        HorizontalDivider()

        // Map/list split: user cycles through Small (180dp) / Big (380dp) /
        // Hidden. Small is the default because the list is usually what
        // matters while driving; Big is for reviewing geography; Hidden
        // gives the list the whole screen for long sessions.
        if (mapHeightDp > 0) {
            Card(
                modifier = Modifier.fillMaxWidth().height(mapHeightDp.dp).padding(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                if (trail.isEmpty() && obs.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = if (active) "Waiting for GPS fix…" else "Tap Start to begin wardriving",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    WardriveMap(
                        trail = trail,
                        observations = obs.values,
                        currentFix = fix,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = { exporter.launch("wardrive-${System.currentTimeMillis()}.csv") },
                enabled = obs.isNotEmpty(),
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Default.FileDownload, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Export CSV")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Observations (${obs.size})",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
            // Cycle: 180 (Small) -> 380 (Big) -> 0 (Hidden) -> 180
            val (icon, label) = when (mapHeightDp) {
                180 -> Icons.Default.ExpandLess to "expand map"
                380 -> Icons.Default.ExpandMore to "hide map"
                else -> Icons.Default.Map to "show map"
            }
            IconButton(onClick = {
                mapHeightDp = when (mapHeightDp) {
                    180 -> 380
                    380 -> 0
                    else -> 180
                }
            }) { Icon(icon, contentDescription = label) }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val sorted = obs.values.sortedByDescending { it.rssi ?: Int.MIN_VALUE }
            items(sorted, key = { it.id }) { o -> ObsRow(o) }
        }
    }
}

@Composable
private fun StatusRow(
    active: Boolean,
    lat: Double?,
    lon: Double?,
    sats: Int?,
    observations: Int,
    trailPoints: Int,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = if (active) "Live" else "Idle",
            style = MaterialTheme.typography.labelMedium,
            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = if (lat != null && lon != null)
                String.format(Locale.US, "%.5f, %.5f", lat, lon) else "no fix",
            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
        )
        sats?.let { Text("sats $it", style = MaterialTheme.typography.labelSmall) }
        Spacer(Modifier.weight(1f))
        Text(
            text = "$observations obs · $trailPoints pts",
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
private fun ObsRow(o: WardriveObservation) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = kindTag(o.kind),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.width(52.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = o.name ?: "(no name)",
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
            )
            Text(
                text = o.id,
                style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        Text(
            text = o.rssi?.let { "$it dBm" } ?: "—",
            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp),
            modifier = Modifier.width(80.dp),
        )
    }
}

private fun kindTag(k: ObservationKind) = when (k) {
    ObservationKind.WifiAp -> "WiFi"
    ObservationKind.WifiStation -> "STA"
    ObservationKind.Ble -> "BLE"
}
