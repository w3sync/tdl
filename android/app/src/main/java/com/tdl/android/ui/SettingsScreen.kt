package com.tdl.android.ui

import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.tdl.android.runtime.BinaryManager
import com.tdl.android.runtime.HelperBinarySpec
import com.tdl.android.ui.components.CreateFolderDialog
import com.tdl.android.ui.components.FolderBrowserDialog
import com.tdl.android.ui.components.LogsViewerDialog
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    vm: TdlViewModel,
    onRequestStoragePermission: () -> Unit
) {
    val scrollState = rememberScrollState()
    val bootstrap by vm.bootstrapState.collectAsState()
    val serviceRunning by vm.serviceRunning.collectAsState()
    val serviceLogs by vm.serviceLogs.collectAsState()

    var showFolderBrowser by remember { mutableStateOf(false) }
    var showCreateFolder by remember { mutableStateOf(false) }
    var showLogs by remember { mutableStateOf(false) }
    var installDialogSpec by remember { mutableStateOf<HelperBinarySpec?>(null) }

    LaunchedEffect(Unit) {
        vm.refreshEngines()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings", fontWeight = FontWeight.SemiBold) },
                actions = {
                    FilledTonalButton(
                        onClick = { vm.saveSettings() },
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Save")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            vm.settingsSavedMessage?.let { msg ->
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        msg,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            // 1. Appearance & Behavior
            SettingsGroup(title = "Appearance", icon = Icons.Default.Palette) {
                Text("Theme", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("system" to "System", "dark" to "Dark", "light" to "Light").forEach { (mode, label) ->
                        FilterChip(
                            selected = vm.uiPrefs.themeMode == mode,
                            onClick = { vm.updateUiPrefs(vm.uiPrefs.copy(themeMode = mode)) },
                            label = { Text(label) }
                        )
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    SettingSwitch("Dynamic color (Material You)", "Adapt palette from wallpaper", vm.uiPrefs.dynamicColor) {
                        vm.updateUiPrefs(vm.uiPrefs.copy(dynamicColor = it))
                    }
                }
                SettingSwitch("Auto-start daemon on launch", "Start background service when app opens", vm.uiPrefs.autoStartService) {
                    vm.updateUiPrefs(vm.uiPrefs.copy(autoStartService = it))
                }
                SettingSwitch("Download notifications", "Show live progress and speed", vm.uiPrefs.showNotifications) {
                    vm.updateUiPrefs(vm.uiPrefs.copy(showNotifications = it))
                }
            }

            // 2. Download Engine & Speed
            SettingsGroup(title = "Engine & speed", icon = Icons.Default.Speed) {
                Text("Default download engine", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("auto" to "Auto", "tdl" to "TDL", "aria2c" to "aria2c").forEach { (id, label) ->
                        FilterChip(
                            selected = vm.settings.engine == id,
                            onClick = { vm.settings = vm.settings.copy(engine = id) },
                            label = { Text(label) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberSettingField(
                        value = vm.settings.limit,
                        label = "Parallel tasks",
                        modifier = Modifier.weight(1f)
                    ) { vm.settings = vm.settings.copy(limit = it.coerceIn(1, 32)) }
                    NumberSettingField(
                        value = vm.settings.threads,
                        label = "Threads / file",
                        modifier = Modifier.weight(1f)
                    ) { vm.settings = vm.settings.copy(threads = it.coerceIn(1, 32)) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberSettingField(
                        value = vm.settings.poolSize,
                        label = "DC pool size",
                        modifier = Modifier.weight(1f)
                    ) { vm.settings = vm.settings.copy(poolSize = it.coerceIn(0, 64)) }
                    NumberSettingField(
                        value = vm.settings.maxRetries,
                        label = "Auto retries",
                        modifier = Modifier.weight(1f)
                    ) { vm.settings = vm.settings.copy(maxRetries = it.coerceIn(0, 10)) }
                }
                NumberSettingField(
                    value = vm.settings.delayMs,
                    label = "Delay between tasks (ms)",
                    modifier = Modifier.fillMaxWidth()
                ) { vm.settings = vm.settings.copy(delayMs = it.coerceAtLeast(0)) }

                OutlinedTextField(
                    value = vm.settings.aria2Args,
                    onValueChange = { vm.settings = vm.settings.copy(aria2Args = it) },
                    label = { Text("Extra aria2c arguments (optional)") },
                    placeholder = { Text("--file-allocation=none --max-overall-download-limit=0") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                SettingSwitch("Wi-Fi only mode", "Restrict large downloads to Wi-Fi", vm.uiPrefs.wifiOnly) {
                    vm.updateUiPrefs(vm.uiPrefs.copy(wifiOnly = it))
                }
                SettingSwitch("Auto-queue clipboard links", "Detect copied links on app open", vm.uiPrefs.autoDownloadClipboard) {
                    vm.updateUiPrefs(vm.uiPrefs.copy(autoDownloadClipboard = it))
                }
            }

            // 3. Storage & File Naming
            SettingsGroup(title = "Storage & files", icon = Icons.Default.Folder) {
                OutlinedTextField(
                    value = vm.settings.dir,
                    onValueChange = { vm.settings = vm.settings.copy(dir = it) },
                    label = { Text("Default download folder") },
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
                        Text("Choose folder")
                    }
                    FilledTonalButton(
                        onClick = { showCreateFolder = true },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Create folder")
                    }
                }
                TextButton(onClick = onRequestStoragePermission) {
                    Icon(Icons.Default.Security, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Grant all files access permission")
                }
                OutlinedTextField(
                    value = vm.settings.template,
                    onValueChange = { vm.settings = vm.settings.copy(template = it) },
                    label = { Text("Filename template") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                SettingSwitch("Rewrite extension by MIME", "Fix missing or wrong extensions", vm.settings.rewriteExt) {
                    vm.settings = vm.settings.copy(rewriteExt = it)
                }
                SettingSwitch("Skip same name & size", "Avoid duplicate downloads", vm.settings.skipSame) {
                    vm.settings = vm.settings.copy(skipSame = it)
                }
                SettingSwitch("Auto-download grouped media", "Include album siblings", vm.settings.group) {
                    vm.settings = vm.settings.copy(group = it)
                }
                SettingSwitch("Download newest first", "Reverse chronological order (--desc)", vm.settings.desc) {
                    vm.settings = vm.settings.copy(desc = it)
                }
                SettingSwitch("Takeout session", "Lower Telegram flood-wait limits", vm.settings.takeout) {
                    vm.settings = vm.settings.copy(takeout = it)
                }
            }

            // 4. Network & Account
            SettingsGroup(title = "Network & session", icon = Icons.Default.Public) {
                OutlinedTextField(
                    value = vm.settings.proxy,
                    onValueChange = { vm.settings = vm.settings.copy(proxy = it) },
                    label = { Text("Proxy URL") },
                    placeholder = { Text("socks5://127.0.0.1:1080 or http://...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = vm.settings.namespace,
                    onValueChange = { vm.settings = vm.settings.copy(namespace = it) },
                    label = { Text("Session namespace") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                SettingSwitch("Verbose debug logs", "Include MTProto debug entries in latest.log", vm.settings.debug) {
                    vm.settings = vm.settings.copy(debug = it)
                }
            }

            // 5. Helper Binaries & Accelerators (Extensible)
            SettingsGroup(title = "Helper binaries", icon = Icons.Default.Extension) {
                Text(
                    "Install optional binaries to accelerate HTTP/magnet links or extract web media.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                BinaryManager.specs.forEach { spec ->
                    val info = vm.engines.firstOrNull { it.id == spec.id }
                    val installed = info?.available == true
                    val statusText = vm.binaryInstallStatus[spec.id]

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                if (installed) Icons.Default.CheckCircle else Icons.Default.DownloadForOffline,
                                contentDescription = null,
                                tint = if (installed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(spec.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    statusText ?: info?.version?.ifBlank { "Installed" } ?: spec.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (installed) {
                                TextButton(onClick = { vm.removeHelperBinary(spec.id) }) {
                                    Text("Remove")
                                }
                            } else {
                                FilledTonalButton(onClick = { installDialogSpec = spec }) {
                                    Text("Install")
                                }
                            }
                        }
                    }
                }
            }

            // 6. Background Daemon & Logs
            SettingsGroup(title = "Background daemon & logs", icon = Icons.Default.Memory) {
                Text(
                    "Status: ${if (serviceRunning) "Running (foreground service)" else "Stopped"}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = if (serviceRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                )
                Text(
                    "Core binary: ${bootstrap.binaryVersion.ifBlank { "Unknown" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (bootstrap.binaryPath.isNotBlank()) {
                    Text(
                        bootstrap.binaryPath,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = { if (serviceRunning) vm.restartService() else vm.startDaemon() },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            if (serviceRunning) Icons.Default.RestartAlt else Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(if (serviceRunning) "Restart" else "Start")
                    }
                    OutlinedButton(
                        onClick = { vm.killDaemon() },
                        enabled = serviceRunning,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.StopCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Kill daemon")
                    }
                }
                Button(
                    onClick = { showLogs = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Article, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("View logs")
                }
            }

            Spacer(Modifier.height(12.dp))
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
                vm.settings = vm.settings.copy(dir = path)
                vm.saveSettings(vm.settings)
                showFolderBrowser = false
            },
            onDismiss = { showFolderBrowser = false }
        )
    }

    if (showCreateFolder) {
        CreateFolderDialog(
            parentPath = vm.settings.dir,
            onCreate = { name ->
                vm.createFolder(vm.settings.dir, name)
                showCreateFolder = false
            },
            onDismiss = { showCreateFolder = false }
        )
    }

    if (showLogs) {
        LogsViewerDialog(
            daemonLogs = vm.daemonLogs,
            serviceLogs = serviceLogs,
            loading = vm.daemonLogsLoading,
            onRefresh = { vm.refreshLogs() },
            onClear = { vm.clearAllLogs() },
            onDismiss = { showLogs = false }
        )
    }

    installDialogSpec?.let { spec ->
        var useDefault by remember(spec.id) { mutableStateOf(true) }
        var customUrl by remember(spec.id) { mutableStateOf(spec.defaultRepo) }
        AlertDialog(
            onDismissRequest = { installDialogSpec = null },
            title = { Text("Install ${spec.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(spec.description, style = MaterialTheme.typography.bodySmall)
                    Text(
                        spec.note,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = useDefault,
                            onClick = { useDefault = true },
                            label = { Text("Default repo") }
                        )
                        FilterChip(
                            selected = !useDefault,
                            onClick = { useDefault = false },
                            label = { Text("Custom URL / repo") }
                        )
                    }
                    if (useDefault) {
                        Text(
                            "Source: ${spec.defaultRepo}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        OutlinedTextField(
                            value = customUrl,
                            onValueChange = { customUrl = it },
                            label = { Text("GitHub repo URL or direct asset URL") },
                            placeholder = { Text(spec.upstreamRepo) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            "Accepts owner/repo, https://github.com/owner/repo, or a direct binary/.zip URL.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val source = if (useDefault) null else customUrl.trim().ifBlank { null }
                    vm.installHelperBinary(spec, source)
                    installDialogSpec = null
                }) { Text("Download & install") }
            },
            dismissButton = {
                TextButton(onClick = { installDialogSpec = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SettingsGroup(
    title: String,
    icon: ImageVector,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            content()
        }
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun NumberSettingField(
    value: Int,
    label: String,
    modifier: Modifier = Modifier,
    onValue: (Int) -> Unit
) {
    OutlinedTextField(
        value = value.toString(),
        onValueChange = { v -> v.toIntOrNull()?.let(onValue) },
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        modifier = modifier
    )
}
