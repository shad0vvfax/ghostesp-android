package com.ghostesp.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ghostesp.companion.vm.GhostViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShellScreen(
    vm: GhostViewModel,
    padding: PaddingValues,
    // Entry point to the GhostLink pane for users whose chain is idle
    // (chip is hidden). Wired from MainScreen.
    onOpenGhostLink: () -> Unit = {},
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var showFlash by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxSize().padding(padding)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.weight(1f)) {
                SegmentedButton(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3),
                ) { Text("Cmds") }
                SegmentedButton(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3),
                ) { Text("Terminal") }
                SegmentedButton(
                    selected = tab == 2,
                    onClick = { tab = 2 },
                    shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3),
                ) { Text("BadUSB") }
            }
            OutlinedButton(onClick = { showFlash = true }) { Text("Flash") }
            OutlinedButton(onClick = onOpenGhostLink) { Text("Link") }
        }
        when (tab) {
            0 -> CommandsScreen(vm, PaddingValues(0.dp), onSent = { tab = 1 })
            1 -> TerminalScreen(vm, PaddingValues(0.dp))
            2 -> BadUsbScreen(vm, PaddingValues(0.dp))
        }
    }

    if (showFlash) {
        FlashDialog(vm = vm, onDismiss = { showFlash = false })
    }
}
