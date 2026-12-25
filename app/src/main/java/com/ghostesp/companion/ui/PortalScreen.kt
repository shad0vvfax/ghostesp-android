package com.ghostesp.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AssistChip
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
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ghostesp.companion.data.PortalPresets
import com.ghostesp.companion.serial.ConnectionState
import com.ghostesp.companion.vm.GhostViewModel
import com.ghostesp.companion.vm.ParseMode

enum class PortalSource(val label: String) {
    SdFile("SD file"),
    Default("Default"),
    Custom("Custom HTML"),
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PortalScreen(vm: GhostViewModel, padding: PaddingValues) {
    val state by vm.state.collectAsState()
    val files by vm.portalFiles.collectAsState()
    val running by vm.portalRunning.collectAsState()
    val hasBuffer by vm.portalHasBuffer.collectAsState()
    val uploading by vm.portalUploading.collectAsState()
    val parseMode by vm.parseMode.collectAsState()

    var source by rememberSaveable { mutableIntStateOf(0) }
    val sourceEnum = PortalSource.entries[source]

    var ssid by rememberSaveable { mutableStateOf("") }
    var psk by rememberSaveable { mutableStateOf("") }
    var selectedFile by rememberSaveable { mutableStateOf<String?>(null) }
    var html by rememberSaveable { mutableStateOf("") }

    val scroll = rememberScrollState()

    Column(
        modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(scroll),
    ) {
        if (state != ConnectionState.Connected) {
            Text(
                text = "Not connected. Plug in the board and tap Connect.",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        StatusHeader(running = running, hasBuffer = hasBuffer, uploading = uploading)

        HorizontalDivider()

        Text(
            text = "AP for the portal",
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = ssid,
                onValueChange = { ssid = it },
                label = { Text("AP SSID") },
                singleLine = true,
                modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            )
            OutlinedTextField(
                value = psk,
                onValueChange = { psk = it },
                label = { Text("PSK (optional)") },
                singleLine = true,
                modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            )
        }

        Text(
            text = "Source",
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
        )
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        ) {
            PortalSource.entries.forEachIndexed { i, s ->
                SegmentedButton(
                    selected = source == i,
                    onClick = { source = i },
                    shape = SegmentedButtonDefaults.itemShape(index = i, count = PortalSource.entries.size),
                ) { Text(s.label) }
            }
        }

        when (sourceEnum) {
            PortalSource.SdFile -> SdFilePane(
                files = files,
                parsing = parseMode == ParseMode.PortalList,
                selected = selectedFile,
                onRefresh = { vm.listPortals() },
                onPick = { selectedFile = it },
            )
            PortalSource.Default -> DefaultPane()
            PortalSource.Custom -> CustomHtmlPane(
                html = html,
                onHtmlChange = { html = it },
                hasBuffer = hasBuffer,
                uploading = uploading,
                onLoadBuffer = { vm.loadHtmlBuffer(html) },
                onInsertPreset = { html = it },
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val canStart = ssid.isNotBlank() && state == ConnectionState.Connected && !running &&
                when (sourceEnum) {
                    PortalSource.SdFile -> selectedFile != null
                    PortalSource.Default -> true
                    PortalSource.Custom -> hasBuffer
                }
            Button(
                onClick = {
                    when (sourceEnum) {
                        PortalSource.SdFile -> selectedFile?.let { vm.startPortalFromFile(it, ssid, psk) }
                        PortalSource.Default -> vm.startDefaultPortal(ssid, psk)
                        PortalSource.Custom -> vm.startPortalFromBuffer(ssid, psk)
                    }
                },
                enabled = canStart,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Start portal")
            }
            OutlinedButton(
                onClick = { vm.stopPortal() },
                enabled = running,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Default.Stop, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Stop")
            }
        }

        HorizontalDivider(modifier = Modifier.padding(top = 12.dp))

        // Karma lure — rogue-AP beacon spam that auto-hands to a captive
        // portal once a nearby device auto-joins a spoofed SSID.
        KarmaLureCard(vm)
    }
}

@Composable
private fun StatusHeader(running: Boolean, hasBuffer: Boolean, uploading: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (running) "Portal: live" else "Portal: idle",
            style = MaterialTheme.typography.titleMedium,
            color = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.weight(1f))
        if (uploading) {
            CircularProgressIndicator(modifier = Modifier.height(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(4.dp))
            Text("Uploading…", style = MaterialTheme.typography.labelSmall)
        } else if (hasBuffer) {
            Text("buffered HTML ready", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
        }
    }
}

@Composable
private fun SdFilePane(
    files: List<String>,
    parsing: Boolean,
    selected: String?,
    onRefresh: () -> Unit,
    onPick: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Portal files on SD", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = onRefresh) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("listportals")
            }
        }
        if (parsing) {
            Row(modifier = Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.height(14.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(6.dp))
                Text("Listing…", style = MaterialTheme.typography.labelSmall)
            }
        }
        Spacer(Modifier.height(6.dp))
        if (files.isEmpty() && !parsing) {
            Text(
                text = "No portals yet — tap listportals.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            files.forEach { f ->
                val isSel = f == selected
                Card(
                    onClick = { onPick(f) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    colors = if (isSel) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                    else CardDefaults.cardColors(),
                ) {
                    Text(
                        text = f,
                        style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun DefaultPane() {
    Text(
        text = "Starts the firmware's embedded default captive portal.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(16.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomHtmlPane(
    html: String,
    onHtmlChange: (String) -> Unit,
    hasBuffer: Boolean,
    uploading: Boolean,
    onLoadBuffer: () -> Unit,
    onInsertPreset: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
        Text("Presets", style = MaterialTheme.typography.labelLarge)
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PortalPresets.all.forEach { p ->
                FilterChip(
                    selected = false,
                    onClick = { onInsertPreset(p.html) },
                    label = { Text(p.label) },
                )
            }
            AssistChip(onClick = { onInsertPreset("") }, label = { Text("Clear") })
        }

        Spacer(Modifier.height(8.dp))

        OutlinedTextField(
            value = html,
            onValueChange = onHtmlChange,
            label = { Text("HTML (${html.length} chars)") },
            textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
            modifier = Modifier.fillMaxWidth().height(260.dp),
        )

        Spacer(Modifier.height(8.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = onLoadBuffer,
                enabled = html.isNotBlank() && !uploading,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Default.Upload, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text(if (uploading) "Uploading…" else "Load into buffer")
            }
            if (hasBuffer) {
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = {
                    // "Clear" the buffer indicator; firmware keeps its last buffer until next load.
                    onHtmlChange(html)
                }) {
                    Icon(Icons.Default.Download, contentDescription = null)
                    Spacer(Modifier.width(2.dp))
                    Text("Buffered")
                }
            }
        }

        Text(
            text = "Load sends: evilportal -c sethtmlstr → [HTML/BEGIN] → body → [HTML/CLOSE].",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}
