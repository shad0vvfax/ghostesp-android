package com.ghostesp.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
// FilterChip removed with the old FlowRow-based category picker; the
// dropdown uses DropdownMenuItem + OutlinedButton instead.
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ghostesp.companion.data.Category
import com.ghostesp.companion.data.Command
import com.ghostesp.companion.data.CommandCatalog
import com.ghostesp.companion.vm.GhostViewModel

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CommandsScreen(vm: GhostViewModel, padding: PaddingValues, onSent: () -> Unit = {}) {
    var query by rememberSaveable { mutableStateOf("") }
    var categoryFilter by rememberSaveable { mutableStateOf<Category?>(null) }
    var selected by remember { mutableStateOf<Command?>(null) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val filtered = remember(query, categoryFilter) {
        CommandCatalog.all.filter { c ->
            val catOk = categoryFilter == null || c.category == categoryFilter
            val q = query.trim().lowercase()
            val qOk = q.isEmpty() ||
                c.name.lowercase().contains(q) ||
                c.description.lowercase().contains(q) ||
                c.usage.lowercase().contains(q)
            catOk && qOk
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(padding)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search commands…") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )

        CategoryRow(current = categoryFilter, onPick = { categoryFilter = it })

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(filtered, key = { it.name }) { cmd ->
                CommandCard(cmd) { selected = cmd }
            }
        }
    }

    selected?.let { cmd ->
        ModalBottomSheet(
            onDismissRequest = { selected = null },
            sheetState = sheetState,
        ) {
            CommandDetails(
                cmd = cmd,
                onSend = { line ->
                    vm.send(line)
                    selected = null
                    onSent()
                },
                onDismiss = { selected = null },
            )
        }
    }
}

@Composable
private fun CategoryRow(current: Category?, onPick: (Category?) -> Unit) {
    // Previously a FlowRow of ~12 FilterChips that ate ~8 rows of
    // vertical space and pushed the command list far below the fold.
    // Collapsed to a single OutlinedButton that opens a DropdownMenu;
    // the list grows instead of the category picker.
    var open by remember { mutableStateOf(false) }
    val label = current?.label ?: "All categories"
    Box(modifier = Modifier.padding(horizontal = 12.dp)) {
        OutlinedButton(
            onClick = { open = true },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(label, modifier = Modifier.weight(1f))
            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("All categories") },
                onClick = { onPick(null); open = false },
            )
            Category.entries.forEach { c ->
                DropdownMenuItem(
                    text = { Text(c.label) },
                    onClick = { onPick(c); open = false },
                )
            }
        }
    }
}

@Composable
private fun CommandCard(cmd: Command, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().wrapContentHeight(),
        colors = CardDefaults.cardColors(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = cmd.name,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                AssistChip(onClick = onClick, label = { Text(cmd.category.label) })
            }
            if (cmd.description.isNotBlank()) {
                Text(
                    text = cmd.description,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            Text(
                text = cmd.usage,
                style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                color = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun CommandDetails(cmd: Command, onSend: (String) -> Unit, onDismiss: () -> Unit) {
    var line by remember(cmd.name) { mutableStateOf(cmd.defaultLine) }

    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(cmd.name, style = MaterialTheme.typography.headlineSmall)
        Text(cmd.description, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
        Text(
            text = "Usage: ${cmd.usage}",
            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
            color = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.padding(top = 6.dp),
        )

        if (cmd.presets.isNotEmpty()) {
            Text(
                "Presets",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(top = 12.dp),
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                cmd.presets.forEach { p ->
                    AssistChip(
                        onClick = { line = p.line },
                        label = { Text(p.label) },
                    )
                }
            }
        }

        OutlinedTextField(
            value = line,
            onValueChange = { line = it },
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp),
            singleLine = true,
            label = { Text("Command") },
        )

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            TextButton(onClick = onDismiss) { Text("Cancel") }
            androidx.compose.material3.Button(onClick = { onSend(line) }) {
                Icon(Icons.Default.PlayArrow, contentDescription = null)
                Box(modifier = Modifier.padding(start = 4.dp)) { Text("Send") }
            }
        }
    }
}
