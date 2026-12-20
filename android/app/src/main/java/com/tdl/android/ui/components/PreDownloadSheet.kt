package com.tdl.android.ui.components

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tdl.android.ui.TdlViewModel
import java.io.File

@Composable
fun PreDownloadDialog(vm: TdlViewModel) {
    val context = LocalContext.current
    var showFolderBrowser by remember { mutableStateOf(false) }

    val jsonPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching {
            val importsDir = File(context.filesDir, ".tdl/imports").apply { mkdirs() }
            var fileName = "import-${System.currentTimeMillis()}.json"
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) {
                    fileName = cursor.getString(idx).ifBlank { fileName }
                }
            }
            val dest = File(importsDir, fileName)
            context.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
            vm.preDownloadFilePath = dest.absolutePath
            if (vm.preDownloadTitle.isBlank()) {
                vm.preDownloadTitle = fileName
            }
            vm.loadJsonPreview(dest.absolutePath)
        }.onFailure {
            vm.downloadError = "Failed to read JSON: ${it.message}"
        }
    }

    val preview = vm.preDownloadJsonPreview
    val finalDir = remember(vm.preDownloadBaseDir, vm.preDownloadSubfolder) {
        if (vm.preDownloadSubfolder.trim().isNotBlank()) {
            File(vm.preDownloadBaseDir, vm.preDownloadSubfolder.trim()).absolutePath
        } else {
            vm.preDownloadBaseDir
        }
    }

    val aria2Available = vm.engines.any { it.id == "aria2c" && it.available }

    Dialog(
        onDismissRequest = { vm.showPreDownloadSheet = false },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.96f)
                .fillMaxHeight(0.92f),
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text("Download options", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Choose files, destination folder, and engine",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { vm.showPreDownloadSheet = false }) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }
                HorizontalDivider()

                // Scrollable Body
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item(key = "inputs") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = vm.preDownloadTitle,
                                onValueChange = { vm.preDownloadTitle = it },
                                label = { Text("Task title (optional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = vm.preDownloadUrlInput,
                                onValueChange = { vm.preDownloadUrlInput = it },
                                label = { Text("Link(s) — Telegram, HTTP, or magnet") },
                                placeholder = { Text("https://t.me/channel/123 or direct URL") },
                                minLines = 2,
                                maxLines = 4,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = vm.preDownloadFilePath,
                                    onValueChange = { vm.preDownloadFilePath = it },
                                    label = { Text("Exported JSON file") },
                                    placeholder = { Text("Select a .json file") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                FilledTonalButton(
                                    onClick = { jsonPicker.launch(arrayOf("application/json", "text/plain", "*/*")) }
                                ) {
                                    Icon(Icons.Default.FolderOpen, contentDescription = "Pick JSON", modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Pick")
                                }
                            }
                            if (vm.preDownloadFilePath.isNotBlank() && preview == null && !vm.preDownloadLoadingJson) {
                                TextButton(onClick = { vm.loadJsonPreview(vm.preDownloadFilePath) }) {
                                    Icon(Icons.Default.Checklist, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Load files from JSON to choose items")
                                }
                            }
                        }
                    }

                    // Destination Folder & New Subfolder
                    item(key = "folder") {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Save location", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    TextButton(onClick = {
                                        vm.currentBrowseDir = vm.preDownloadBaseDir
                                        showFolderBrowser = true
                                    }) {
                                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Browse")
                                    }
                                }
                                OutlinedTextField(
                                    value = vm.preDownloadSubfolder,
                                    onValueChange = { vm.preDownloadSubfolder = it },
                                    label = { Text("New subfolder (optional)") },
                                    placeholder = { Text("e.g. Series/Season 1") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    finalDir,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    // Engine & Speed Options
                    item(key = "engine") {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("Engine & speed", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(
                                        Triple("auto", "Auto", true),
                                        Triple("tdl", "TDL", true),
                                        Triple("aria2c", "aria2c", aria2Available)
                                    ).forEach { (id, label, enabled) ->
                                        FilterChip(
                                            selected = vm.preDownloadEngine == id,
                                            onClick = { vm.preDownloadEngine = id },
                                            enabled = enabled,
                                            label = { Text(if (id == "aria2c" && !enabled) "aria2c (not installed)" else label) }
                                        )
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(
                                        value = vm.preDownloadThreads.toString(),
                                        onValueChange = { v -> v.toIntOrNull()?.let { vm.preDownloadThreads = it.coerceIn(1, 32) } },
                                        label = { Text("Threads / file") },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedTextField(
                                        value = vm.preDownloadLimit.toString(),
                                        onValueChange = { v -> v.toIntOrNull()?.let { vm.preDownloadLimit = it.coerceIn(1, 16) } },
                                        label = { Text("Parallel tasks") },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Add paused (start later)", style = MaterialTheme.typography.bodyMedium)
                                    Switch(
                                        checked = vm.preDownloadStartPaused,
                                        onCheckedChange = { vm.preDownloadStartPaused = it }
                                    )
                                }
                            }
                        }
                    }

                    // JSON File Selection Checklist
                    if (vm.preDownloadLoadingJson) {
                        item(key = "json_loading") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(10.dp))
                                Text("Reading JSON entries...")
                            }
                        }
                    } else if (preview != null && preview.items.isNotEmpty()) {
                        item(key = "json_header") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "Files in JSON (${vm.preDownloadSelectedIds.size}/${preview.items.size} selected)",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    AssistChip(onClick = { vm.selectAllJsonItems() }, label = { Text("Select all") })
                                    AssistChip(onClick = { vm.deselectAllJsonItems() }, label = { Text("None") })
                                    AssistChip(onClick = { vm.invertJsonSelection() }, label = { Text("Invert") })
                                }
                                OutlinedTextField(
                                    value = vm.preDownloadJsonSearch,
                                    onValueChange = { vm.preDownloadJsonSearch = it },
                                    label = { Text("Filter files by name, type, or ID") },
                                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }

                        val filteredItems = preview.items.filter { item ->
                            val q = vm.preDownloadJsonSearch.trim()
                            q.isEmpty() ||
                                item.file.contains(q, ignoreCase = true) ||
                                item.type.contains(q, ignoreCase = true) ||
                                item.id.toString().contains(q)
                        }
                        items(filteredItems, key = { "json_${it.id}" }) { item ->
                            val checked = item.id in vm.preDownloadSelectedIds
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                tonalElevation = if (checked) 2.dp else 0.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { vm.toggleJsonItem(item.id) }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { vm.toggleJsonItem(item.id) }
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            item.file.ifBlank { item.text.take(60).ifBlank { "Message #${item.id}" } },
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            "#${item.id}  ${item.type}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }

                    vm.downloadError?.let { err ->
                        item(key = "error") {
                            Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                // Footer CTAs
                HorizontalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = { vm.showPreDownloadSheet = false },
                        modifier = Modifier.weight(0.8f)
                    ) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = { vm.confirmPreDownload() },
                        modifier = Modifier.weight(1.4f)
                    ) {
                        Icon(
                            if (vm.preDownloadStartPaused) Icons.Default.PauseCircle else Icons.Default.Download,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (vm.preDownloadStartPaused) "Add paused" else "Start download")
                    }
                }
            }
        }
    }

    if (showFolderBrowser) {
        FolderBrowserDialog(
            currentPath = vm.currentBrowseDir,
            onNavigate = { vm.currentBrowseDir = it },
            onCreateFolder = { parent, name ->
                val f = File(parent, name.trim())
                if (name.isNotBlank() && (f.exists() || f.mkdirs())) {
                    vm.currentBrowseDir = f.absolutePath
                }
            },
            onSelect = { path ->
                vm.preDownloadBaseDir = path
                showFolderBrowser = false
            },
            onDismiss = { showFolderBrowser = false }
        )
    }
}
