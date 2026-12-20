package com.tdl.android.model

data class AppSettings(
    val namespace: String = "default",
    val proxy: String = "",
    val dir: String = "/storage/emulated/0/Download/tdl",
    val threads: Int = 4,
    val limit: Int = 2,
    val poolSize: Int = 8,
    val delayMs: Int = 0,
    val template: String = "{{ .DialogID }}_{{ .MessageID }}_{{ filenamify .FileName }}",
    val rewriteExt: Boolean = false,
    val skipSame: Boolean = false,
    val group: Boolean = false,
    val takeout: Boolean = false,
    val desc: Boolean = false,
    val debug: Boolean = false,
    val engine: String = "auto",
    val maxRetries: Int = 3,
    val aria2Args: String = ""
)

data class UiPreferences(
    val themeMode: String = "system", // "system", "dark", "light"
    val dynamicColor: Boolean = true,
    val autoStartService: Boolean = true,
    val autoDownloadClipboard: Boolean = false,
    val wifiOnly: Boolean = false,
    val showNotifications: Boolean = true
)

data class DownloadJob(
    val id: String,
    val title: String,
    val urls: List<String>,
    val files: List<String>,
    val dir: String,
    val engine: String = "tdl",
    val status: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val speedBps: Long,
    val completedItems: Int,
    val totalItems: Int,
    val currentFile: String,
    val error: String = "",
    val createdAt: String = "",
    val updatedAt: String = ""
)

data class ExportJob(
    val id: String,
    val chat: String,
    val type: String,
    val input: List<Int>,
    val thread: Int,
    val filter: String,
    val output: String,
    val withContent: Boolean,
    val all: Boolean,
    val status: String,
    val error: String = ""
)

data class ChatDialog(
    val id: Long,
    val type: String,
    val visibleName: String,
    val username: String
)

data class UserInfo(
    val id: Long,
    val username: String,
    val firstName: String,
    val lastName: String,
    val phone: String
)

data class AuthStatus(
    val loggedIn: Boolean,
    val namespace: String,
    val user: UserInfo? = null,
    val error: String = ""
)

data class AuthSessionState(
    val sessionId: String,
    val mode: String,
    val state: String,
    val qrUrl: String = "",
    val user: UserInfo? = null,
    val error: String = ""
)

data class EngineInfo(
    val id: String,
    val name: String,
    val description: String,
    val available: Boolean,
    val path: String = "",
    val version: String = ""
)

data class JsonFileItem(
    val id: Int,
    val type: String,
    val file: String,
    val date: Int = 0,
    val text: String = ""
)

data class JsonPreview(
    val path: String,
    val chatId: Long = 0L,
    val count: Int = 0,
    val items: List<JsonFileItem> = emptyList()
)

data class BootstrapItem(
    val name: String,
    val description: String,
    val status: String, // pending, running, ready, error
    val detail: String = ""
)

data class BootstrapState(
    val ready: Boolean = false,
    val running: Boolean = true,
    val items: List<BootstrapItem> = emptyList(),
    val binaryPath: String = "",
    val binaryVersion: String = "",
    val error: String? = null
)
