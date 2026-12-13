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
import java.io.File

@Composable
fun SettingsScreen(
    vm: TdlViewModel,
    onRequestStoragePermission: () -> Unit
) {
    val scrollState = rememberScrollState()
    val bootstrap by vm.bootstrapState.collectAsState()
    val serviceRunning by vm.serviceRunning.collectAsState()
    val logs by vm.serviceLogs.collectAsState()

    var showFolderBrowser by remember { mutableStateOf(false) }
    var showCreateFolder by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var showLogs by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            "Settings",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )

        // Download Folder Card
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Download Folder", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = vm.settings.dir,
                    onValueChange = { vm.settings = vm.settings.copy(dir = it) },
                    label = { Text("Folder Path") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = {
                            vm.currentBrowseDir = vm.settings.dir
                            showFolderBrowser = true
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Choose Folder")
                    }
                    FilledTonalButton(
                        onClick = {
                            newFolderName = ""
                            showCreateFolder = true
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Create Folder")
                    }
                }
                TextButton(onClick = onRequestStoragePermission) {
                    Icon(Icons.Default.Security, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Grant All Files Access Permission")
                }
            }
        }

        // Parallel & Transfer Settings
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Transfer & Parallelism", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = vm.settings.limit.toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { vm.settings = vm.settings.copy(limit = it.coerceIn(1, 32)) }
                        },
                        label = { Text("Parallel Downloads") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = vm.settings.threads.toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { vm.settings = vm.settings.copy(threads = it.coerceIn(1, 32)) }
                        },
                        label = { Text("Threads / File") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = vm.settings.poolSize.toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { vm.settings = vm.settings.copy(poolSize = it.coerceIn(0, 64)) }
                        },
                        label = { Text("DC Pool Size") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = vm.settings.delayMs.toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { vm.settings = vm.settings.copy(delayMs = it.coerceAtLeast(0)) }
                        },
                        label = { Text("Task Delay (ms)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                OutlinedTextField(
                    value = vm.settings.proxy,
                    onValueChange = { vm.settings = vm.settings.copy(proxy = it) },
                    label = { Text("Proxy (e.g. socks5://127.0.0.1:1080)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = vm.settings.template,
                    onValueChange = { vm.settings = vm.settings.copy(template = it) },
                    label = { Text("Filename Template") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = vm.settings.namespace,
                    onValueChange = { vm.settings = vm.settings.copy(namespace = it) },
                    label = { Text("Session Namespace") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                SettingSwitch("Rewrite extension by MIME", vm.settings.rewriteExt) {
                    vm.settings = vm.settings.copy(rewriteExt = it)
                }
                SettingSwitch("Skip same name & size", vm.settings.skipSame) {
                    vm.settings = vm.settings.copy(skipSame = it)
                }
                SettingSwitch("Auto download grouped media", vm.settings.group) {
                    vm.settings = vm.settings.copy(group = it)
                }
                SettingSwitch("Use Takeout session", vm.settings.takeout) {
                    vm.settings = vm.settings.copy(takeout = it)
                }
                SettingSwitch("Download newest first (--desc)", vm.settings.desc) {
                    vm.settings = vm.settings.copy(desc = it)
                }
                SettingSwitch("Debug logging", vm.settings.debug) {
                    vm.settings = vm.settings.copy(debug = it)
                }

                Button(
                    onClick = { vm.saveSettings() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Save, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Save Settings")
                }

                vm.settingsSavedMessage?.let {
                    Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        // Essential Libs / Binaries & Long-Running Service Card
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Engine & Background Service", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "Service: ${if (serviceRunning) "Running (Foreground)" else "Stopped"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (serviceRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                )
                Text("Binary: ${bootstrap.binaryPath}", style = MaterialTheme.typography.bodySmall)
                Text("Version: ${bootstrap.binaryVersion}", style = MaterialTheme.typography.bodySmall)

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = { vm.restartService() },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Restart & Verify")
                    }
                    OutlinedButton(
                        onClick = { showLogs = !showLogs },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (showLogs) "Hide Logs" else "View Logs")
                    }
                }

                if (showLogs) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            logs.takeLast(30).joinToString("\n").ifBlank { "No logs yet" },
                            modifier = Modifier.padding(10.dp),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
        }
    }

    // Folder Browser Dialog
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
                vm.settings = vm.settings.copy(dir = path)
                vm.saveSettings(vm.settings)
                showFolderBrowser = false
            },
            onDismiss = { showFolderBrowser = false }
        )
    }

    // Create Folder Dialog
    if (showCreateFolder) {
        AlertDialog(
            onDismissRequest = { showCreateFolder = false },
            title = { Text("Create Folder") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Parent: ${vm.settings.dir}", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = newFolderName,
                        onValueChange = { newFolderName = it },
                        label = { Text("New Folder Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    vm.createFolder(vm.settings.dir, newFolderName)
                    showCreateFolder = false
                }) {
                    Text("Create & Select")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateFolder = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SettingSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun FolderBrowserDialog(
    currentPath: String,
    onNavigate: (String) -> Unit,
    onCreateFolder: (String, String) -> Unit,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val dir = remember(currentPath) { File(currentPath) }
    val subdirs = remember(currentPath) {
        dir.listFiles()?.filter { it.isDirectory && !it.isHidden }?.sortedBy { it.name.lowercase() }
            ?: emptyList()
    }
    var newName by remember { mutableStateOf("") }
    var showNewInput by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Choose Folder", style = MaterialTheme.typography.titleMedium)
                IconButton(onClick = { showNewInput = !showNewInput }) {
                    Icon(Icons.Default.CreateNewFolder, contentDescription = "New Folder")
                }
            }
        },
        text = {
            Column(modifier = Modifier.heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(currentPath, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                if (showNewInput) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = newName,
                            onValueChange = { newName = it },
                            label = { Text("Folder name") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(onClick = {
                            onCreateFolder(currentPath, newName)
                            newName = ""
                            showNewInput = false
                        }) { Text("Add") }
                    }
                }
                LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                    dir.parentFile?.let { parent ->
                        item {
                            ListItem(
                                leadingContent = { Icon(Icons.Default.ArrowUpward, contentDescription = null) },
                                headlineContent = { Text("..") },
                                modifier = Modifier.clickable { onNavigate(parent.absolutePath) }
                            )
                        }
                    }
                    items(subdirs, key = { it.absolutePath }) { sub ->
                        ListItem(
                            leadingContent = { Icon(Icons.Default.Folder, contentDescription = null) },
                            headlineContent = { Text(sub.name) },
                            modifier = Modifier.clickable { onNavigate(sub.absolutePath) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSelect(currentPath) }) { Text("Select This Folder") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
