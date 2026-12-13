package com.tdl.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
fun ExportScreen(vm: TdlViewModel) {
    val scrollState = rememberScrollState()
    var showChatPicker by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "Export Chat JSON",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            "Export messages by Message ID, Last N, or Timestamp for downloading",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = vm.exportChat,
                onValueChange = { vm.exportChat = it },
                label = { Text("Chat ID / @username (blank = Saved)") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            FilledTonalButton(
                onClick = {
                    if (vm.chats.isEmpty()) vm.loadChats(false)
                    showChatPicker = true
                }
            ) {
                Icon(Icons.Default.List, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Pick")
            }
        }

        // Export Type
        Text("Export Mode", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("id" to "By ID", "last" to "Last N", "time" to "By Time").forEach { (key, label) ->
                FilterChip(
                    selected = vm.exportType == key,
                    onClick = { vm.exportType = key },
                    label = { Text(label) }
                )
            }
        }

        if (vm.exportType == "last") {
            OutlinedTextField(
                value = vm.exportStartId,
                onValueChange = { vm.exportStartId = it },
                label = { Text("Last N Messages") },
                placeholder = { Text("100") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = vm.exportStartId,
                    onValueChange = { vm.exportStartId = it },
                    label = { Text(if (vm.exportType == "id") "Start Message ID" else "Start Unix Time") },
                    placeholder = { Text("0") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = vm.exportEndId,
                    onValueChange = { vm.exportEndId = it },
                    label = { Text(if (vm.exportType == "id") "End Message ID" else "End Unix Time") },
                    placeholder = { Text("max") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = vm.exportThreadId,
                onValueChange = { vm.exportThreadId = it },
                label = { Text("Topic / Reply ID (optional)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = vm.exportOutputName,
                onValueChange = { vm.exportOutputName = it },
                label = { Text("Output JSON Name") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
        }

        OutlinedTextField(
            value = vm.exportFilter,
            onValueChange = { vm.exportFilter = it },
            label = { Text("Filter Expression") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Include message text content")
            Switch(checked = vm.exportWithContent, onCheckedChange = { vm.exportWithContent = it })
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Include non-media messages (--all)")
            Switch(checked = vm.exportAll, onCheckedChange = { vm.exportAll = it })
        }

        vm.exportError?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }

        Button(
            onClick = { vm.startExport() },
            enabled = vm.activeExport?.status != "running",
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.FileDownload, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(if (vm.activeExport?.status == "running") "Exporting..." else "Export JSON")
        }

        vm.activeExport?.let { exp ->
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Export Status: ${exp.status.uppercase()}", fontWeight = FontWeight.Bold)
                        if (exp.status == "running") {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        }
                    }
                    Text("File: ${exp.output}", style = MaterialTheme.typography.bodySmall)
                    if (exp.error.isNotBlank()) {
                        Text(exp.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    if (exp.status == "completed") {
                        Button(
                            onClick = { vm.startDownloadFromJson(exp.output) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Download from this JSON")
                        }
                    }
                }
            }
        }
    }

    if (showChatPicker) {
        var search by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showChatPicker = false },
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Select Chat")
                    IconButton(onClick = { vm.loadChats(true) }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                    }
                }
            },
            text = {
                Column(modifier = Modifier.heightIn(max = 400.dp)) {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        label = { Text("Search") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    if (vm.chatsLoading) {
                        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    } else {
                        val filtered = vm.chats.filter {
                            search.isBlank() ||
                                it.visibleName.contains(search, ignoreCase = true) ||
                                it.username.contains(search, ignoreCase = true) ||
                                it.id.toString().contains(search)
                        }
                        LazyColumn {
                            items(filtered, key = { it.id }) { c ->
                                ListItem(
                                    headlineContent = { Text(c.visibleName.ifBlank { c.username.ifBlank { c.id.toString() } }) },
                                    supportingContent = { Text("${c.type} • ID: ${c.id}") },
                                    modifier = Modifier.clickable {
                                        vm.exportChat = c.id.toString()
                                        showChatPicker = false
                                    }
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showChatPicker = false }) { Text("Close") }
            }
        )
    }
}
