package com.tdl.android.runtime

import android.content.Context
import android.os.Build
import android.os.Environment
import com.tdl.android.model.BootstrapItem
import com.tdl.android.model.BootstrapState
import com.tdl.android.network.TdlApiClient
import com.tdl.android.service.TdlForegroundService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

object BootstrapManager {
    private val _state = MutableStateFlow(BootstrapState())
    val state: StateFlow<BootstrapState> = _state.asStateFlow()

    fun resolveBinaryFile(context: Context): File? {
        val nativeLib = File(context.applicationInfo.nativeLibraryDir, "libtdl.so")
        if (nativeLib.exists() && nativeLib.canExecute()) {
            return nativeLib
        }
        val localBin = File(context.filesDir, "bin/tdl")
        if (localBin.exists()) {
            localBin.setExecutable(true, false)
            if (localBin.canExecute()) return localBin
        }
        return null
    }

    suspend fun initialize(context: Context, api: TdlApiClient, forceCheck: Boolean = false) {
        if (_state.value.ready && !forceCheck && api.health()) {
            TdlForegroundService.start(context)
            return
        }

        val items = mutableListOf(
            BootstrapItem("Workspace & Storage", "Initialize .tdl data & download directories", "pending"),
            BootstrapItem("TDL Engine Binary", "Verify or download native tdl engine", "pending"),
            BootstrapItem("Runtime Verification", "Verify binary execution & version", "pending"),
            BootstrapItem("Background Daemon", "Start long-running foreground service", "pending")
        )
        _state.value = BootstrapState(ready = false, running = true, items = items.toList())

        try {
            // Step 1: Workspace & Storage
            items[0] = items[0].copy(status = "running")
            _state.value = _state.value.copy(items = items.toList())
            withContext(Dispatchers.IO) {
                File(context.filesDir, ".tdl/log").mkdirs()
                File(context.filesDir, ".tdl/extensions/data").mkdirs()
                File(context.filesDir, "bin").mkdirs()
                val dlDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "tdl"
                )
                runCatching { dlDir.mkdirs() }
            }
            items[0] = items[0].copy(status = "ready", detail = context.filesDir.absolutePath)
            _state.value = _state.value.copy(items = items.toList())

            // Step 2: Essential binary check / download fallback
            items[1] = items[1].copy(status = "running")
            _state.value = _state.value.copy(items = items.toList())
            var binFile = resolveBinaryFile(context)
            if (binFile == null) {
                binFile = downloadEssentialBinary(context)
            }
            if (binFile == null || !binFile.exists()) {
                throw IllegalStateException("Essential tdl binary not found for ABI ${Build.SUPPORTED_ABIS.firstOrNull()}")
            }
            items[1] = items[1].copy(
                status = "ready",
                detail = "${binFile.name} (${binFile.length() / 1024 / 1024} MB)"
            )
            _state.value = _state.value.copy(items = items.toList(), binaryPath = binFile.absolutePath)

            // Step 3: Runtime Verification
            items[2] = items[2].copy(status = "running")
            _state.value = _state.value.copy(items = items.toList())
            val version = withContext(Dispatchers.IO) {
                val pb = ProcessBuilder(binFile.absolutePath, "version")
                pb.environment()["TDL_HOME"] = context.filesDir.absolutePath
                pb.redirectErrorStream(true)
                val proc = pb.start()
                val out = proc.inputStream.bufferedReader().readText().trim()
                proc.waitFor(10, TimeUnit.SECONDS)
                out.lines().firstOrNull { it.isNotBlank() } ?: "tdl-android"
            }
            items[2] = items[2].copy(status = "ready", detail = version)
            _state.value = _state.value.copy(items = items.toList(), binaryVersion = version)

            // Step 4: Start Foreground Service & Wait for Daemon Health
            items[3] = items[3].copy(status = "running")
            _state.value = _state.value.copy(items = items.toList())
            TdlForegroundService.start(context)
            var healthy = false
            repeat(30) {
                if (api.health()) {
                    healthy = true
                    return@repeat
                }
                delay(250)
            }
            if (!healthy) {
                throw IllegalStateException("Daemon failed to respond on 127.0.0.1:18765")
            }
            items[3] = items[3].copy(status = "ready", detail = "127.0.0.1:18765")
            _state.value = _state.value.copy(ready = true, running = false, items = items.toList(), error = null)
        } catch (t: Throwable) {
            val idx = items.indexOfFirst { it.status == "running" }
            if (idx >= 0) {
                items[idx] = items[idx].copy(status = "error", detail = t.message ?: "Failed")
            }
            _state.value = _state.value.copy(
                ready = false,
                running = false,
                items = items.toList(),
                error = t.message ?: "Initialization failed"
            )
        }
    }

    private suspend fun downloadEssentialBinary(context: Context): File? = withContext(Dispatchers.IO) {
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
        val arch = when {
            abi.contains("arm64") -> "arm64"
            abi.contains("armeabi") -> "armv7"
            abi.contains("x86_64") -> "amd64"
            else -> "arm64"
        }
        val target = File(context.filesDir, "bin/tdl")
        val url = "https://github.com/w3sync/tdl/releases/latest/download/tdl-android-$arch"
        val client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .build()
        val req = Request.Builder().url(url).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext null
            resp.body?.byteStream()?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
        }
        target.setExecutable(true, false)
        target
    }
}
