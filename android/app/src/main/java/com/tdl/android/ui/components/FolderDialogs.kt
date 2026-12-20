package com.tdl.android.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File

@Composable
fun FolderBrowserDialog(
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
                Text("Choose folder", style = MaterialTheme.typography.titleMedium)
                IconButton(onClick = { showNewInput = !showNewInput }) {
                    Icon(Icons.Default.CreateNewFolder, contentDescription = "Create new folder")
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        currentPath,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                if (showNewInput) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = newName,
                            onValueChange = { newName = it },
                            label = { Text("New folder name") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(onClick = {
                            if (newName.isNotBlank()) {
                                onCreateFolder(currentPath, newName)
                                newName = ""
                                showNewInput = false
                            }
                        }) { Text("Create") }
                    }
                }
                LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                    dir.parentFile?.let { parent ->
                        item(key = "..") {
                            ListItem(
                                leadingContent = { Icon(Icons.Default.ArrowUpward, contentDescription = "Parent folder") },
                                headlineContent = { Text("..") },
                                modifier = Modifier.clickable { onNavigate(parent.absolutePath) }
                            )
                        }
                    }
                    items(subdirs, key = { it.absolutePath }) { sub ->
                        ListItem(
                            leadingContent = {
                                Icon(
                                    Icons.Default.Folder,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            headlineContent = { Text(sub.name) },
                            modifier = Modifier.clickable { onNavigate(sub.absolutePath) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSelect(currentPath) }) { Text("Select folder") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun CreateFolderDialog(
    parentPath: String,
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var folderName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create folder") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Inside: $parentPath", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    label = { Text("Folder name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(folderName.trim()) },
                enabled = folderName.isNotBlank()
            ) {
                Text("Create & select")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
