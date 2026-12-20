package com.tdl.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tdl.android.model.DownloadJob
import com.tdl.android.ui.components.LogsViewerDialog
import com.tdl.android.ui.components.PreDownloadDialog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    vm: TdlViewModel,
    listState: LazyListState
) {
    val serviceRunning by vm.serviceRunning.collectAsState()
    val serviceLogs by vm.serviceLogs.collectAsState()
    var showMenu by remember { mutableStateOf(false) }
    var showLogs by remember { mutableStateOf(false) }

    val activeJobs = vm.downloads.filter { it.status == "downloading" || it.status == "queued" }
    val pausedJobs = vm.downloads.filter { it.status == "paused" }
    val completedJobs = vm.downloads.filter { it.status == "completed" }
    val failedJobs = vm.downloads.filter { it.status == "failed" || it.status == "canceled" }
    val totalSpeed = activeJobs.sumOf { it.speedBps }

    val filteredJobs = remember(vm.downloads, vm.downloadFilter, vm.downloadSearch) {
        val byStatus = when (vm.downloadFilter) {
            "active" -> activeJobs
            "paused" -> pausedJobs
            "completed" -> completedJobs
            "failed" -> failedJobs
            else -> vm.downloads
        }
        val q = vm.downloadSearch.trim()
        if (q.isEmpty()) byStatus else byStatus.filter {
            it.title.contains(q, ignoreCase = true) ||
                it.currentFile.contains(q, ignoreCase = true) ||
                it.dir.contains(q, ignoreCase = true)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Downloads", fontWeight = FontWeight.SemiBold)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (serviceRunning) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.error
                                    )
                            )
                            Text(
                                text = when {
                                    totalSpeed > 0 -> "${formatBytes(totalSpeed)}/s  ${activeJobs.size} active"
                                    serviceRunning -> "Engine ready"
                                    else -> "Daemon stopped"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { vm.showDownloadSearch = !vm.showDownloadSearch }) {
                        Icon(Icons.Default.Search, contentDescription = "Search downloads")
                    }
                    IconButton(onClick = { showMenu = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "More actions")
                    }
                    DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Pause all") },
                            leadingIcon = { Icon(Icons.Default.Pause, contentDescription = null) },
                            onClick = {
                                showMenu = false
                                vm.pauseAll()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Resume all") },
                            leadingIcon = { Icon(Icons.Default.PlayArrow, contentDescription = null) },
                            onClick = {
                                showMenu = false
                                vm.resumeAll()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("View logs") },
                            leadingIcon = { Icon(Icons.Default.Article, contentDescription = null) },
                            onClick = {
                                showMenu = false
                                showLogs = true
                            }
                        )
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Restart daemon") },
                            leadingIcon = { Icon(Icons.Default.RestartAlt, contentDescription = null) },
                            onClick = {
                                showMenu = false
                                vm.restartService()
                            }
                        )
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { vm.openNewDownloadSheet() },
                icon = { Icon(Icons.Default.Add, contentDescription = "Add download") },
                text = { Text("Add") }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (vm.showDownloadSearch) {
                OutlinedTextField(
                    value = vm.downloadSearch,
                    onValueChange = { vm.downloadSearch = it },
                    placeholder = { Text("Search by title, file, or folder") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (vm.downloadSearch.isNotEmpty()) {
                            IconButton(onClick = { vm.downloadSearch = "" }) {
                                Icon(Icons.Default.Clear, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }

            // Status filter chips (FOSS download manager style)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    Triple("all", "All", vm.downloads.size),
                    Triple("active", "Active", activeJobs.size),
                    Triple("paused", "Paused", pausedJobs.size),
                    Triple("completed", "Done", completedJobs.size),
                    Triple("failed", "Failed", failedJobs.size)
                ).forEach { (key, label, count) ->
                    FilterChip(
                        selected = vm.downloadFilter == key,
                        onClick = { vm.downloadFilter = key },
                        label = { Text(if (count > 0) "$label ($count)" else label) }
                    )
                }
            }

            if (filteredJobs.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(72.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.Download,
                                contentDescription = null,
                                modifier = Modifier.size(36.dp),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        Text(
                            if (vm.downloads.isEmpty()) "No downloads in queue" else "No matching downloads",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            if (vm.downloads.isEmpty())
                                "Add a Telegram link, direct URL, or exported JSON to start."
                            else "Try clearing the filter or search query.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (vm.downloads.isEmpty()) {
                            FilledTonalButton(onClick = { vm.openNewDownloadSheet() }) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Add link or JSON")
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 92.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(filteredJobs, key = { it.id }) { job ->
                        DownloadItemCard(
                            job = job,
                            onPause = { vm.pauseDownload(job.id) },
                            onResume = { vm.resumeDownload(job.id) },
                            onCancel = { vm.cancelDownload(job.id) },
                            onDelete = { vm.deleteDownload(job.id) }
                        )
                    }
                }
            }
        }
    }

    if (vm.showPreDownloadSheet) {
        PreDownloadDialog(vm = vm)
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
}

@Composable
private fun DownloadItemCard(
    job: DownloadJob,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit
) {
    val progress = when {
        job.status == "completed" -> 1f
        job.totalBytes > 0 -> (job.downloadedBytes.toFloat() / job.totalBytes.toFloat()).coerceIn(0f, 1f)
        job.totalItems > 0 -> (job.completedItems.toFloat() / job.totalItems.toFloat()).coerceIn(0f, 1f)
        else -> 0f
    }
    val pct = (progress * 100).toInt()
    val eta = if (job.status == "downloading" && job.speedBps > 0 && job.totalBytes > job.downloadedBytes) {
        formatEta((job.totalBytes - job.downloadedBytes) / job.speedBps)
    } else ""

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(
                            when (job.status) {
                                "completed" -> MaterialTheme.colorScheme.primaryContainer
                                "failed" -> MaterialTheme.colorScheme.errorContainer
                                "paused" -> MaterialTheme.colorScheme.secondaryContainer
                                else -> MaterialTheme.colorScheme.primaryContainer
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = fileTypeIcon(job.currentFile.ifBlank { job.title }, job.files.isNotEmpty()),
                        contentDescription = null,
                        tint = when (job.status) {
                            "failed" -> MaterialTheme.colorScheme.onErrorContainer
                            "paused" -> MaterialTheme.colorScheme.onSecondaryContainer
                            else -> MaterialTheme.colorScheme.onPrimaryContainer
                        }
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        job.title.ifBlank { "Download" },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (job.currentFile.isNotBlank() && job.status == "downloading") job.currentFile
                        else job.dir.substringAfterLast('/'),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Engine badge
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Text(
                        job.engine.ifBlank { "tdl" },
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            // Progress bar
            if (job.status == "downloading" && job.totalBytes <= 0 && job.totalItems <= 0) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)))
            } else {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
                )
            }

            // Metrics row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = buildString {
                        append(formatBytes(job.downloadedBytes))
                        if (job.totalBytes > 0) append(" / ${formatBytes(job.totalBytes)}")
                        if (job.totalItems > 0) append("  (${job.completedItems}/${job.totalItems})")
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = when {
                        job.status == "downloading" && job.speedBps > 0 ->
                            if (eta.isNotEmpty()) "${formatBytes(job.speedBps)}/s  $eta" else "${formatBytes(job.speedBps)}/s"
                        job.status == "completed" -> "100%  Done"
                        job.status == "paused" -> "$pct%  Paused"
                        job.status == "failed" -> "Failed"
                        job.status == "canceled" -> "Canceled"
                        else -> "$pct%"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = when (job.status) {
                        "downloading" -> MaterialTheme.colorScheme.primary
                        "failed" -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }

            if (job.error.isNotBlank()) {
                Text(
                    job.error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Compact action controls (48dp touch targets)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                when (job.status) {
                    "downloading", "queued" -> {
                        FilledTonalIconButton(onClick = onPause) {
                            Icon(Icons.Default.Pause, contentDescription = "Pause download")
                        }
                        Spacer(Modifier.width(6.dp))
                        IconButton(onClick = onCancel) {
                            Icon(Icons.Default.Close, contentDescription = "Cancel download")
                        }
                    }
                    "paused", "failed", "canceled" -> {
                        FilledTonalIconButton(onClick = onResume) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Resume download")
                        }
                    }
                }
                Spacer(Modifier.width(4.dp))
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = "Remove download")
                }
            }
        }
    }
}

private fun fileTypeIcon(name: String, isJson: Boolean): ImageVector {
    val low = name.lowercase()
    return when {
        low.endsWith(".mp4") || low.endsWith(".mkv") || low.endsWith(".webm") || low.endsWith(".mov") -> Icons.Default.Movie
        low.endsWith(".mp3") || low.endsWith(".flac") || low.endsWith(".m4a") || low.endsWith(".ogg") -> Icons.Default.MusicNote
        low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".png") || low.endsWith(".webp") -> Icons.Default.Image
        low.endsWith(".zip") || low.endsWith(".rar") || low.endsWith(".7z") || low.endsWith(".tar") -> Icons.Default.FolderZip
        low.endsWith(".pdf") || low.endsWith(".doc") || low.endsWith(".epub") -> Icons.Default.Description
        isJson || low.endsWith(".json") -> Icons.Default.DataObject
        else -> Icons.Default.InsertDriveFile
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return "%.1f KB".format(kb)
    val mb = kb / 1024.0
    if (mb < 1024) return "%.1f MB".format(mb)
    return "%.2f GB".format(mb / 1024.0)
}

fun formatEta(seconds: Long): String {
    if (seconds <= 0) return ""
    val m = seconds / 60
    val s = seconds % 60
    return if (m >= 60) "${m / 60}h ${m % 60}m" else if (m > 0) "${m}m ${s}s" else "${s}s"
}
