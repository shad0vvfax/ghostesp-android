package com.ghostesp.companion.ui

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ghostesp.companion.vm.GhostViewModel
import com.ghostesp.companion.vm.LogEntry
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun TerminalScreen(vm: GhostViewModel, padding: PaddingValues) {
    val log by vm.log.collectAsState()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var input by remember { mutableStateOf("") }

    val exporter = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri != null) writeLogToUri(context, uri, vm.log.value.map { it.text })
    }

    // Sticky-bottom scroll: only auto-follow when the user is already near
    // the end. If they scrolled up to read something, don't yank the view.
    LaunchedEffect(log.size) {
        if (log.isEmpty()) return@LaunchedEffect
        val info = listState.layoutInfo
        val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
        val nearBottom = lastVisible < 0 || lastVisible >= log.size - 3
        if (nearBottom) listState.animateScrollToItem(log.size - 1)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Serial log", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            BaudMenu(vm)
            TextButton(
                onClick = {
                    val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                    exporter.launch("ghostesp-serial-$ts.txt")
                },
                enabled = log.isNotEmpty(),
            ) {
                Icon(Icons.Default.FileDownload, contentDescription = null)
                Text(" Export")
            }
            TextButton(onClick = { vm.clearLog() }) { Text("Clear") }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 8.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            // SelectionContainer around the LazyColumn itself eats the
            // weight constraint (known Compose issue), so wrap each line
            // individually. Selection spans one line, which is what you
            // want for copying a command / error / MAC anyway.
            items(log, key = { it.id }) { entry ->
                SelectionContainer { LogLine(entry.text) }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("type a command, e.g. scanap") },
                singleLine = true,
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp),
            )
            IconButton(onClick = {
                if (input.isNotBlank()) {
                    vm.send(input)
                    scope.launch { input = "" }
                }
            }) {
                Icon(Icons.Default.Send, contentDescription = "Send")
            }
        }
    }
}

@Composable
private fun LogLine(line: String) {
    val color = when {
        line.startsWith("> ") -> MaterialTheme.colorScheme.primary
        line.startsWith("! ") -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurface
    }
    Text(
        text = line,
        color = color,
        style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

private fun writeLogToUri(context: Context, uri: android.net.Uri, log: List<String>) {
    runCatching {
        context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
            out.bufferedWriter().use { w ->
                for (line in log) { w.write(line); w.write("\n") }
            }
        }
    }
}

// Baud-rate picker exposed next to Export/Clear. Needed for the UART bridge
// port on dual-port ESP32-S3 boards (e.g. Lonely Binary S3 Gold's CH340K
// backup port) when 115200 produces gibberish. The native USB port (VID
// 0x303A) ignores baud entirely, so the picker is still shown but has no
// effect there.
@Composable
private fun BaudMenu(vm: GhostViewModel) {
    val baud by vm.baud.collectAsState()
    var expanded by remember { mutableStateOf(false) }
    TextButton(onClick = { expanded = true }) {
        Icon(Icons.Default.Speed, contentDescription = null)
        Text(" $baud")
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        // Covers every baud ESP-IDF's console or an esptool reflash would
        // pick, lowest to highest. 74880 is the ESP8266-era ROM boot-strap
        // rate that still shows up on some S3 boards booting from strapping.
        intArrayOf(9600, 19200, 38400, 57600, 74880, 115200, 230400, 460800, 921600, 1500000).forEach { rate ->
            DropdownMenuItem(
                text = { Text("$rate${if (rate == baud) "  ✓" else ""}") },
                onClick = { vm.setBaud(rate); expanded = false },
            )
        }
    }
}
