package com.tdl.android.ui

import android.app.Application
import android.os.Environment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tdl.android.data.PreferencesStore
import com.tdl.android.model.*
import com.tdl.android.network.TdlApiClient
import com.tdl.android.runtime.BinaryManager
import com.tdl.android.runtime.BootstrapManager
import com.tdl.android.runtime.HelperBinarySpec
import com.tdl.android.service.TdlForegroundService
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

class TdlViewModel(app: Application) : AndroidViewModel(app) {
    val api = TdlApiClient()
    private val prefsStore = PreferencesStore(app)

    val bootstrapState = BootstrapManager.state
    val serviceRunning = TdlForegroundService.isRunning
    val serviceLogs = TdlForegroundService.logs

    // Navigation tab index (persisted across tab switches)
    var selectedTab by mutableIntStateOf(0)

    // UI Preferences (theme, dynamic color, auto-download, etc.)
    var uiPrefs by mutableStateOf(prefsStore.load())

    // Downloads Tab state
    var downloads by mutableStateOf<List<DownloadJob>>(emptyList())
    var downloadFilter by mutableStateOf("all") // all, active, paused, completed, failed
    var downloadSearch by mutableStateOf("")
    var showDownloadSearch by mutableStateOf(false)
    var downloadError by mutableStateOf<String?>(null)

    // Pre-Download Sheet state (for new URLs OR JSON with selective deselection!)
    var showPreDownloadSheet by mutableStateOf(false)
    var preDownloadTitle by mutableStateOf("")
    var preDownloadUrlInput by mutableStateOf("")
    var preDownloadFilePath by mutableStateOf("")
    var preDownloadBaseDir by mutableStateOf(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath + "/tdl"
    )
    var preDownloadSubfolder by mutableStateOf("")
    var preDownloadEngine by mutableStateOf("auto")
    var preDownloadThreads by mutableIntStateOf(4)
    var preDownloadLimit by mutableIntStateOf(2)
    var preDownloadStartPaused by mutableStateOf(false)
    var preDownloadJsonPreview by mutableStateOf<JsonPreview?>(null)
    var preDownloadSelectedIds by mutableStateOf<Set<Int>>(emptySet())
    var preDownloadLoadingJson by mutableStateOf(false)
    var preDownloadJsonSearch by mutableStateOf("")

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

    // Settings, Engines & Logs state
    var settings by mutableStateOf(AppSettings())
    var settingsSavedMessage by mutableStateOf<String?>(null)
    var currentBrowseDir by mutableStateOf(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
    )
    var engines by mutableStateOf<List<EngineInfo>>(emptyList())
    var binaryInstallStatus by mutableStateOf<Map<String, String>>(emptyMap())
    var daemonLogs by mutableStateOf<List<String>>(emptyList())
    var daemonLogsLoading by mutableStateOf(false)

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
            preDownloadBaseDir = settings.dir
            preDownloadEngine = settings.engine
            preDownloadThreads = settings.threads
            preDownloadLimit = settings.limit
        }
        runCatching { namespaces = api.getNamespaces() }
        runCatching { downloads = api.listDownloads() }
        runCatching { engines = api.getEngines() }
        refreshAuthStatus()
    }

    private fun startPollingLoop() {
        viewModelScope.launch {
            while (isActive) {
                if (bootstrapState.value.ready && serviceRunning.value) {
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

    fun updateUiPrefs(updated: UiPreferences) {
        uiPrefs = updated
        prefsStore.save(updated)
    }

    // --- Pre-Download Sheet & JSON Selection ---
    fun openNewDownloadSheet(prefillUrl: String = "", prefillJsonPath: String = "", prefillTitle: String = "") {
        downloadError = null
        preDownloadTitle = prefillTitle
        preDownloadUrlInput = prefillUrl
        preDownloadFilePath = prefillJsonPath
        preDownloadBaseDir = settings.dir
        preDownloadSubfolder = ""
        preDownloadEngine = settings.engine
        preDownloadThreads = settings.threads
        preDownloadLimit = settings.limit
        preDownloadStartPaused = false
        preDownloadJsonPreview = null
        preDownloadSelectedIds = emptySet()
        preDownloadJsonSearch = ""
        showPreDownloadSheet = true

        if (prefillJsonPath.isNotBlank()) {
            loadJsonPreview(prefillJsonPath)
        }
    }

    fun loadJsonPreview(path: String) {
        val clean = path.trim()
        if (clean.isEmpty()) {
            preDownloadJsonPreview = null
            preDownloadSelectedIds = emptySet()
            return
        }
        viewModelScope.launch {
            preDownloadLoadingJson = true
            downloadError = null
            val local = BinaryManager.parseJsonLocal(clean)
            if (local.isSuccess) {
                val preview = local.getOrThrow()
                preDownloadJsonPreview = preview
                preDownloadSelectedIds = preview.items.map { it.id }.toSet()
            } else {
                runCatching { api.previewJson(clean) }
                    .onSuccess { preview ->
                        preDownloadJsonPreview = preview
                        preDownloadSelectedIds = preview.items.map { it.id }.toSet()
                    }
                    .onFailure {
                        downloadError = "Could not parse JSON: ${it.message}"
                        preDownloadJsonPreview = null
                        preDownloadSelectedIds = emptySet()
                    }
            }
            preDownloadLoadingJson = false
        }
    }

    fun toggleJsonItem(id: Int) {
        preDownloadSelectedIds = if (id in preDownloadSelectedIds) {
            preDownloadSelectedIds - id
        } else {
            preDownloadSelectedIds + id
        }
    }

    fun selectAllJsonItems() {
        preDownloadJsonPreview?.let { p ->
            preDownloadSelectedIds = p.items.map { it.id }.toSet()
        }
    }

    fun deselectAllJsonItems() {
        preDownloadSelectedIds = emptySet()
    }

    fun invertJsonSelection() {
        preDownloadJsonPreview?.let { p ->
            val all = p.items.map { it.id }.toSet()
            preDownloadSelectedIds = all - preDownloadSelectedIds
        }
    }

    fun confirmPreDownload() {
        val urls = preDownloadUrlInput.lines().map { it.trim() }.filter { it.isNotBlank() }
        val filePath = preDownloadFilePath.trim()
        if (urls.isEmpty() && filePath.isEmpty()) {
            downloadError = "Enter a link or pick a JSON file"
            return
        }

        val targetDir = if (preDownloadSubfolder.trim().isNotBlank()) {
            File(preDownloadBaseDir, preDownloadSubfolder.trim()).absolutePath
        } else {
            preDownloadBaseDir
        }

        viewModelScope.launch {
            downloadError = null
            runCatching {
                File(targetDir).mkdirs()
                val filesToDownload = mutableListOf<String>()
                if (filePath.isNotEmpty()) {
                    val preview = preDownloadJsonPreview
                    if (preview != null && preview.items.isNotEmpty()) {
                        if (preDownloadSelectedIds.isEmpty()) {
                            throw IllegalStateException("Select at least one file from the JSON")
                        }
                        if (preDownloadSelectedIds.size < preview.items.size) {
                            val filtered = BinaryManager.writeFilteredJson(
                                getApplication(), filePath, preDownloadSelectedIds
                            ).getOrThrow()
                            filesToDownload.add(filtered.absolutePath)
                        } else {
                            filesToDownload.add(filePath)
                        }
                    } else {
                        filesToDownload.add(filePath)
                    }
                }

                api.startDownload(
                    title = preDownloadTitle.trim(),
                    urls = urls,
                    files = filesToDownload,
                    dir = targetDir,
                    engine = preDownloadEngine,
                    threads = preDownloadThreads,
                    limit = preDownloadLimit,
                    startPaused = preDownloadStartPaused
                )
                downloads = api.listDownloads()
                showPreDownloadSheet = false
                selectedTab = 0
            }.onFailure {
                downloadError = it.message ?: "Failed to start download"
            }
        }
    }

    fun startDownloadFromJson(jsonPath: String) {
        openNewDownloadSheet(prefillJsonPath = jsonPath, prefillTitle = File(jsonPath).name)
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

    fun pauseAll() {
        viewModelScope.launch {
            downloads.filter { it.status == "downloading" || it.status == "queued" }.forEach {
                runCatching { api.pauseDownload(it.id) }
            }
            runCatching { downloads = api.listDownloads() }
        }
    }

    fun resumeAll() {
        viewModelScope.launch {
            downloads.filter { it.status == "paused" }.forEach {
                runCatching { api.resumeDownload(it.id) }
            }
            runCatching { downloads = api.listDownloads() }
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

    // --- Settings, Engines, Daemon & Logs ---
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

    fun refreshEngines() {
        viewModelScope.launch {
            runCatching { engines = api.getEngines() }
        }
    }

    fun installHelperBinary(spec: HelperBinarySpec, customUrl: String? = null) {
        viewModelScope.launch {
            binaryInstallStatus = binaryInstallStatus + (spec.id to "Downloading...")
            val res = BinaryManager.installBinary(getApplication(), spec, customUrl)
            binaryInstallStatus = binaryInstallStatus + (
                spec.id to (res.fold(
                    onSuccess = { "Installed (${it.length() / 1024 / 1024} MB)" },
                    onFailure = { "Failed: ${it.message}" }
                ))
            )
            refreshEngines()
        }
    }

    fun removeHelperBinary(id: String) {
        BinaryManager.removeBinary(getApplication(), id)
        binaryInstallStatus = binaryInstallStatus + (id to "Removed")
        refreshEngines()
    }

    fun refreshLogs() {
        viewModelScope.launch {
            daemonLogsLoading = true
            val remote = runCatching { api.getLogs(250) }.getOrNull()
            daemonLogs = if (!remote.isNullOrEmpty()) {
                remote
            } else {
                TdlForegroundService.readLocalLogFile(getApplication(), 250)
            }
            daemonLogsLoading = false
        }
    }

    fun clearAllLogs() {
        viewModelScope.launch {
            runCatching { api.clearLogs() }
            TdlForegroundService.clearLocalLogFile(getApplication())
            daemonLogs = emptyList()
        }
    }

    fun killDaemon() {
        TdlForegroundService.kill(getApplication())
        settingsSavedMessage = "Background daemon killed"
    }

    fun startDaemon() {
        val ctx = getApplication<Application>()
        TdlForegroundService.start(ctx)
        viewModelScope.launch {
            delay(1500)
            loadInitialData()
        }
    }

    fun restartService() {
        val ctx = getApplication<Application>()
        TdlForegroundService.restart(ctx)
        viewModelScope.launch {
            delay(1500)
            loadInitialData()
        }
    }
}
