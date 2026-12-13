package com.tdl.android.ui

import android.app.Application
import android.os.Environment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tdl.android.model.AppSettings
import com.tdl.android.model.AuthSessionState
import com.tdl.android.model.AuthStatus
import com.tdl.android.model.ChatDialog
import com.tdl.android.model.DownloadJob
import com.tdl.android.model.ExportJob
import com.tdl.android.network.TdlApiClient
import com.tdl.android.runtime.BootstrapManager
import com.tdl.android.service.TdlForegroundService
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

class TdlViewModel(app: Application) : AndroidViewModel(app) {
    val api = TdlApiClient()
    val bootstrapState = BootstrapManager.state
    val serviceRunning = TdlForegroundService.isRunning
    val serviceLogs = TdlForegroundService.logs

    // Navigation tab index (kept in ViewModel so state is preserved)
    var selectedTab by mutableIntStateOf(0)

    // Downloads Tab state
    var downloads by mutableStateOf<List<DownloadJob>>(emptyList())
    var downloadUrlInput by mutableStateOf("")
    var downloadTitleInput by mutableStateOf("")
    var downloadFileInput by mutableStateOf("")
    var downloadError by mutableStateOf<String?>(null)

    // Export Tab state
    var chats by mutableStateOf<List<ChatDialog>>(emptyList())
    var chatsLoading by mutableStateOf(false)
    var exportChat by mutableStateOf("")
    var exportType by mutableStateOf("id") // "id", "last", "time"
    var exportStartId by mutableStateOf("")
    var exportEndId by mutableStateOf("")
    var exportThreadId by mutableStateOf("")
    var exportFilter by mutableStateOf("true")
    var exportOutputName by mutableStateOf("tdl-export.json")
    var exportWithContent by mutableStateOf(false)
    var exportAll by mutableStateOf(false)
    var activeExport by mutableStateOf<ExportJob?>(null)
    var exportError by mutableStateOf<String?>(null)

    // Account Tab state
    var authStatus by mutableStateOf(AuthStatus(loggedIn = false, namespace = "default"))
    var authLoading by mutableStateOf(false)
    var namespaces by mutableStateOf<List<String>>(listOf("default"))
    var phoneInput by mutableStateOf("")
    var codeInput by mutableStateOf("")
    var passwordInput by mutableStateOf("")
    var authSession by mutableStateOf<AuthSessionState?>(null)
    var authMessage by mutableStateOf<String?>(null)

    // Settings Tab state
    var settings by mutableStateOf(AppSettings())
    var settingsSavedMessage by mutableStateOf<String?>(null)
    var currentBrowseDir by mutableStateOf(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
    )

    init {
        startBootstrap()
        startPollingLoop()
    }

    fun startBootstrap(force: Boolean = false) {
        viewModelScope.launch {
            BootstrapManager.initialize(getApplication(), api, force)
            if (bootstrapState.value.ready) {
                loadInitialData()
            }
        }
    }

    private suspend fun loadInitialData() {
        runCatching {
            settings = api.getSettings()
            currentBrowseDir = settings.dir
        }
        runCatching { namespaces = api.getNamespaces() }
        runCatching { downloads = api.listDownloads() }
        refreshAuthStatus()
    }

    private fun startPollingLoop() {
        viewModelScope.launch {
            while (isActive) {
                if (bootstrapState.value.ready) {
                    runCatching { downloads = api.listDownloads() }
                    activeExport?.let { exp ->
                        if (exp.status == "running") {
                            runCatching { activeExport = api.getExport(exp.id) }
                        }
                    }
                    authSession?.let { sess ->
                        if (sess.state in listOf("starting", "need_code", "waiting_scan", "need_password")) {
                            runCatching {
                                val updated = api.getAuthSession(sess.sessionId)
                                authSession = updated
                                if (updated.state == "done") {
                                    refreshAuthStatus()
                                }
                            }
                        }
                    }
                }
                delay(1000)
            }
        }
    }

    // --- Downloads ---
    fun addDownload() {
        val urls = downloadUrlInput.lines().map { it.trim() }.filter { it.isNotBlank() }
        val files = downloadFileInput.lines().map { it.trim() }.filter { it.isNotBlank() }
        if (urls.isEmpty() && files.isEmpty()) {
            downloadError = "Enter a Telegram link or JSON file path"
            return
        }
        downloadError = null
        viewModelScope.launch {
            runCatching {
                api.startDownload(
                    title = downloadTitleInput.trim(),
                    urls = urls,
                    files = files,
                    dir = settings.dir
                )
                downloadUrlInput = ""
                downloadTitleInput = ""
                downloadFileInput = ""
                downloads = api.listDownloads()
            }.onFailure {
                downloadError = it.message ?: "Failed to start download"
            }
        }
    }

    fun startDownloadFromJson(jsonPath: String) {
        viewModelScope.launch {
            runCatching {
                api.startDownload(
                    title = File(jsonPath).name,
                    urls = emptyList(),
                    files = listOf(jsonPath),
                    dir = settings.dir
                )
                downloads = api.listDownloads()
                selectedTab = 0
            }.onFailure {
                exportError = it.message
            }
        }
    }

    fun pauseDownload(id: String) {
        viewModelScope.launch {
            runCatching {
                api.pauseDownload(id)
                downloads = api.listDownloads()
            }
        }
    }

    fun resumeDownload(id: String) {
        viewModelScope.launch {
            runCatching {
                api.resumeDownload(id)
                downloads = api.listDownloads()
            }
        }
    }

    fun cancelDownload(id: String) {
        viewModelScope.launch {
            runCatching {
                api.cancelDownload(id)
                downloads = api.listDownloads()
            }
        }
    }

    fun deleteDownload(id: String) {
        viewModelScope.launch {
            runCatching {
                api.deleteDownload(id)
                downloads = api.listDownloads()
            }
        }
    }

    // --- Export ---
    fun loadChats(refresh: Boolean = false) {
        viewModelScope.launch {
            chatsLoading = true
            exportError = null
            runCatching {
                chats = api.listChats(refresh)
            }.onFailure {
                exportError = it.message ?: "Failed to load chats"
            }
            chatsLoading = false
        }
    }

    fun startExport() {
        exportError = null
        val inputList = mutableListOf<Int>()
        when (exportType) {
            "last" -> {
                val n = exportStartId.trim().toIntOrNull() ?: 100
                inputList.add(n)
            }
            else -> {
                exportStartId.trim().toIntOrNull()?.let { inputList.add(it) }
                exportEndId.trim().toIntOrNull()?.let { inputList.add(it) }
            }
        }
        val thread = exportThreadId.trim().toIntOrNull() ?: 0
        val outName = exportOutputName.trim().ifBlank { "tdl-export.json" }
        val outPath = if (outName.startsWith("/")) outName else File(settings.dir, outName).absolutePath

        viewModelScope.launch {
            runCatching {
                activeExport = api.startExport(
                    chat = exportChat.trim(),
                    type = exportType,
                    input = inputList,
                    thread = thread,
                    filter = exportFilter.trim().ifBlank { "true" },
                    output = outPath,
                    withContent = exportWithContent,
                    all = exportAll
                )
            }.onFailure {
                exportError = it.message ?: "Export failed"
            }
        }
    }

    // --- Auth ---
    fun refreshAuthStatus() {
        viewModelScope.launch {
            authLoading = true
            runCatching {
                authStatus = api.getAuthStatus(settings.namespace)
                namespaces = api.getNamespaces()
            }
            authLoading = false
        }
    }

    fun startCodeLogin() {
        if (phoneInput.isBlank()) {
            authMessage = "Enter phone number with country code"
            return
        }
        authMessage = null
        viewModelScope.launch {
            runCatching {
                val sid = api.startCodeAuth(phoneInput.trim(), settings.namespace)
                authSession = api.getAuthSession(sid)
            }.onFailure {
                authMessage = it.message
            }
        }
    }

    fun submitCode() {
        val sid = authSession?.sessionId ?: return
        viewModelScope.launch {
            runCatching {
                api.submitCode(sid, codeInput.trim())
                codeInput = ""
            }.onFailure {
                authMessage = it.message
            }
        }
    }

    fun submitPassword() {
        val sess = authSession ?: return
        viewModelScope.launch {
            runCatching {
                if (sess.mode == "qr") {
                    api.submitQrPassword(sess.sessionId, passwordInput)
                } else {
                    api.submitCodePassword(sess.sessionId, passwordInput)
                }
                passwordInput = ""
            }.onFailure {
                authMessage = it.message
            }
        }
    }

    fun startQrLogin() {
        authMessage = null
        viewModelScope.launch {
            runCatching {
                val sid = api.startQrAuth(settings.namespace)
                authSession = api.getAuthSession(sid)
            }.onFailure {
                authMessage = it.message
            }
        }
    }

    fun logout() {
        viewModelScope.launch {
            runCatching {
                api.logout(settings.namespace)
                authSession = null
                refreshAuthStatus()
            }
        }
    }

    // --- Settings & Folders ---
    fun saveSettings(updated: AppSettings = settings) {
        viewModelScope.launch {
            runCatching {
                settings = api.updateSettings(updated)
                settingsSavedMessage = "Settings saved"
                delay(2000)
                settingsSavedMessage = null
            }.onFailure {
                settingsSavedMessage = "Error: ${it.message}"
            }
        }
    }

    fun createFolder(parentPath: String, folderName: String): Boolean {
        val clean = folderName.trim()
        if (clean.isEmpty()) return false
        val target = File(parentPath, clean)
        val ok = target.exists() || target.mkdirs()
        if (ok) {
            settings = settings.copy(dir = target.absolutePath)
            saveSettings(settings)
        }
        return ok
    }

    fun restartService() {
        val ctx = getApplication<Application>()
        TdlForegroundService.stop(ctx)
        startBootstrap(force = true)
    }
}
