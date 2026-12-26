package com.tdl.android.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.tdl.android.network.TdlApiClient
import com.tdl.android.runtime.BootstrapManager
import com.tdl.android.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

class TdlForegroundService : Service() {
    companion object {
        private const val CHANNEL_ID = "tdl_service_channel"
        private const val NOTIF_ID = 1001
        const val ACTION_STOP = "com.tdl.android.STOP_SERVICE"
        const val ACTION_KILL = "com.tdl.android.KILL_SERVICE"
        const val ACTION_RESTART = "com.tdl.android.RESTART_SERVICE"
        const val ACTION_PAUSE_DOWNLOADS = "com.tdl.android.PAUSE_DOWNLOADS"
        const val ACTION_RESUME_DOWNLOADS = "com.tdl.android.RESUME_DOWNLOADS"
        const val ACTION_CANCEL_DOWNLOADS = "com.tdl.android.CANCEL_DOWNLOADS"
        const val EXTRA_JOB_ID = "extra_job_id"

        private val _isRunning = MutableStateFlow(false)
        val isRunning = _isRunning.asStateFlow()

        private val _logs = MutableStateFlow<List<String>>(emptyList())
        val logs = _logs.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, TdlForegroundService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, TdlForegroundService::class.java))
        }

        fun kill(context: Context) {
            val intent = Intent(context, TdlForegroundService::class.java).apply {
                action = ACTION_KILL
            }
            context.startService(intent)
        }

        fun restart(context: Context) {
            val intent = Intent(context, TdlForegroundService::class.java).apply {
                action = ACTION_RESTART
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun readLocalLogFile(context: Context, maxLines: Int = 200): List<String> {
            val logFile = File(context.filesDir, ".tdl/log/latest.log")
            if (!logFile.exists()) return emptyList()
            return runCatching {
                logFile.readLines().takeLast(maxLines)
            }.getOrDefault(emptyList())
        }

        fun clearLocalLogFile(context: Context) {
            _logs.value = emptyList()
            val logFile = File(context.filesDir, ".tdl/log/latest.log")
            if (logFile.exists()) {
                runCatching { logFile.writeText("") }
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var daemonProcess: Process? = null
    private var monitorJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val api = TdlApiClient()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        acquireLocks()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP, ACTION_KILL -> {
                appendLog("Stopping daemon by user request...")
                scope.launch {
                    runCatching { api.shutdown() }
                    daemonProcess?.destroyForcibly()
                    daemonProcess = null
                    stopSelf()
                }
                return START_NOT_STICKY
            }
            ACTION_RESTART -> {
                appendLog("Restarting daemon by user request...")
                scope.launch {
                    runCatching { api.shutdown() }
                    daemonProcess?.destroyForcibly()
                    daemonProcess = null
                }
            }
            ACTION_PAUSE_DOWNLOADS -> {
                val jobId = intent.getStringExtra(EXTRA_JOB_ID)
                scope.launch {
                    runCatching {
                        if (!jobId.isNullOrBlank()) {
                            api.pauseDownload(jobId)
                        } else {
                            api.listDownloads()
                                .filter { it.status == "downloading" || it.status == "queued" }
                                .forEach { runCatching { api.pauseDownload(it.id) } }
                        }
                        updateNotificationNow()
                    }
                }
            }
            ACTION_RESUME_DOWNLOADS -> {
                val jobId = intent.getStringExtra(EXTRA_JOB_ID)
                scope.launch {
                    runCatching {
                        if (!jobId.isNullOrBlank()) {
                            api.resumeDownload(jobId)
                        } else {
                            api.listDownloads()
                                .filter { it.status == "paused" }
                                .forEach { runCatching { api.resumeDownload(it.id) } }
                        }
                        updateNotificationNow()
                    }
                }
            }
            ACTION_CANCEL_DOWNLOADS -> {
                val jobId = intent.getStringExtra(EXTRA_JOB_ID)
                scope.launch {
                    runCatching {
                        if (!jobId.isNullOrBlank()) {
                            api.cancelDownload(jobId)
                        } else {
                            api.listDownloads()
                                .filter { it.status == "downloading" || it.status == "queued" || it.status == "paused" }
                                .forEach { runCatching { api.cancelDownload(it.id) } }
                        }
                        updateNotificationNow()
                    }
                }
            }
        }

        startForeground(NOTIF_ID, buildNotification("TDL Engine Running", "Ready for downloads"))
        _isRunning.value = true

        if (monitorJob == null || monitorJob?.isActive != true) {
            monitorJob = scope.launch {
                launch { runDaemonLoop() }
                launch { pollDownloadsNotificationLoop() }
            }
        }
        return START_STICKY
    }

    private suspend fun runDaemonLoop() {
        while (scope.isActive) {
            // If an orphaned daemon is already running from a previous process, ask it to shut down cleanly
            // so BoltDB lock and port 18765 are released.
            if (api.health()) {
                appendLog("Existing daemon detected, requesting graceful restart...")
                api.shutdown()
                delay(600)
                if (api.health()) {
                    appendLog("Existing daemon still healthy; monitoring it.")
                    while (scope.isActive && api.health()) {
                        delay(2000)
                    }
                    continue
                }
            }

            val bin = BootstrapManager.resolveBinaryFile(this@TdlForegroundService)
            if (bin == null) {
                appendLog("ERROR: tdl binary not found")
                delay(3000)
                continue
            }
            var proc: Process? = null
            try {
                appendLog("Starting ${bin.name} daemon...")
                val pb = ProcessBuilder(bin.absolutePath, "daemon", "--addr", "127.0.0.1:18765")
                pb.directory(filesDir)
                pb.environment()["TDL_HOME"] = filesDir.absolutePath
                pb.environment()["HOME"] = filesDir.absolutePath
                pb.environment()["TDL_BIN_DIR"] = File(filesDir, "bin").apply { mkdirs() }.absolutePath
                pb.redirectErrorStream(true)
                proc = pb.start()
                daemonProcess = proc

                proc.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        appendLog(line)
                    }
                }
                val code = proc.waitFor()
                appendLog("Daemon exited with code $code")
            } catch (t: Throwable) {
                appendLog("Daemon error: ${t.message}")
            } finally {
                runCatching { proc?.destroyForcibly() }
                if (daemonProcess === proc) daemonProcess = null
            }
            delay(1500)
        }
    }

    private suspend fun pollDownloadsNotificationLoop() {
        while (scope.isActive) {
            runCatching { updateNotificationNow() }
            delay(1500)
        }
    }

    private suspend fun updateNotificationNow() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val jobs = api.listDownloads()
        val active = jobs.filter { it.status == "downloading" || it.status == "queued" }
        val paused = jobs.filter { it.status == "paused" }

        when {
            active.isNotEmpty() -> {
                val totalSpeed = active.sumOf { it.speedBps }
                val totalBytes = active.sumOf { it.totalBytes }
                val dlBytes = active.sumOf { it.downloadedBytes }
                val totalItems = active.sumOf { it.totalItems }
                val doneItems = active.sumOf { it.completedItems }

                val (progress, indeterminate) = when {
                    totalBytes > 0 -> ((dlBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) to false
                    totalItems > 0 -> ((doneItems * 100L) / totalItems).toInt().coerceIn(0, 100) to false
                    else -> 0 to true
                }

                val speedStr = if (totalSpeed > 0) "${formatBytes(totalSpeed)}/s" else "Connecting..."
                val baseTitle = if (active.size == 1) active.first().title else "${active.size} active downloads"
                val title = if (!indeterminate) "$baseTitle • $progress%" else baseTitle

                val sizeText = if (totalBytes > 0) "${formatBytes(dlBytes)} / ${formatBytes(totalBytes)}" else ""
                val fileText = active.first().currentFile.ifBlank { "" }
                val sub = listOf(speedStr, sizeText, fileText).filter { it.isNotBlank() }.joinToString(" • ")

                val targetId = if (active.size == 1) active.first().id else null
                nm.notify(
                    NOTIF_ID,
                    buildNotification(
                        title = title,
                        text = sub.ifBlank { "Downloading..." },
                        progress = progress,
                        indeterminate = indeterminate,
                        showProgress = true,
                        state = NotifDownloadState.ACTIVE,
                        jobId = targetId
                    )
                )
            }
            paused.isNotEmpty() -> {
                val totalBytes = paused.sumOf { it.totalBytes }
                val dlBytes = paused.sumOf { it.downloadedBytes }
                val totalItems = paused.sumOf { it.totalItems }
                val doneItems = paused.sumOf { it.completedItems }

                val progress = when {
                    totalBytes > 0 -> ((dlBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
                    totalItems > 0 -> ((doneItems * 100L) / totalItems).toInt().coerceIn(0, 100)
                    else -> 0
                }
                val hasKnownProgress = totalBytes > 0 || totalItems > 0
                val title = if (paused.size == 1) "${paused.first().title} (Paused)" else "${paused.size} paused downloads"
                val sub = if (totalBytes > 0) {
                    "$progress% • ${formatBytes(dlBytes)} / ${formatBytes(totalBytes)}"
                } else {
                    "Paused • Tap Resume to continue"
                }

                val targetId = if (paused.size == 1) paused.first().id else null
                nm.notify(
                    NOTIF_ID,
                    buildNotification(
                        title = title,
                        text = sub,
                        progress = progress,
                        indeterminate = false,
                        showProgress = hasKnownProgress,
                        state = NotifDownloadState.PAUSED,
                        jobId = targetId
                    )
                )
            }
            else -> {
                nm.notify(
                    NOTIF_ID,
                    buildNotification(
                        title = "TDL Engine Running",
                        text = "Idle • Tap to open",
                        state = NotifDownloadState.IDLE
                    )
                )
            }
        }
    }

    private enum class NotifDownloadState { IDLE, ACTIVE, PAUSED }

    private fun appendLog(line: String) {
        val current = _logs.value
        _logs.value = (current + line).takeLast(200)
    }

    private fun acquireLocks() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TDL::DaemonWakeLock").apply {
            acquire(24 * 60 * 60 * 1000L)
        }
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION")
        wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "TDL::WifiLock").apply {
            acquire()
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "TDL Background Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps Telegram downloads running in the background"
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun servicePendingIntent(requestCode: Int, action: String, jobId: String? = null): PendingIntent {
        val intent = Intent(this, TdlForegroundService::class.java).apply {
            this.action = action
            if (!jobId.isNullOrBlank()) putExtra(EXTRA_JOB_ID, jobId)
        }
        return PendingIntent.getService(
            this, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildNotification(
        title: String,
        text: String,
        progress: Int = 0,
        indeterminate: Boolean = false,
        showProgress: Boolean = false,
        state: NotifDownloadState = NotifDownloadState.IDLE,
        jobId: String? = null
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingOpen = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(
                when (state) {
                    NotifDownloadState.ACTIVE -> android.R.drawable.stat_sys_download
                    NotifDownloadState.PAUSED -> android.R.drawable.ic_media_pause
                    NotifDownloadState.IDLE -> android.R.drawable.stat_sys_download_done
                }
            )
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingOpen)

        if (showProgress) {
            builder.setProgress(100, progress, indeterminate)
        } else {
            builder.setProgress(0, 0, false)
        }

        when (state) {
            NotifDownloadState.ACTIVE -> {
                builder.addAction(
                    android.R.drawable.ic_media_pause,
                    "Pause",
                    servicePendingIntent(2, ACTION_PAUSE_DOWNLOADS, jobId)
                )
                builder.addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    "Cancel",
                    servicePendingIntent(3, ACTION_CANCEL_DOWNLOADS, jobId)
                )
            }
            NotifDownloadState.PAUSED -> {
                builder.addAction(
                    android.R.drawable.ic_media_play,
                    "Resume",
                    servicePendingIntent(4, ACTION_RESUME_DOWNLOADS, jobId)
                )
                builder.addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    "Cancel",
                    servicePendingIntent(3, ACTION_CANCEL_DOWNLOADS, jobId)
                )
            }
            NotifDownloadState.IDLE -> Unit
        }

        builder.addAction(
            android.R.drawable.ic_lock_power_off,
            "Close",
            servicePendingIntent(1, ACTION_STOP)
        )

        return builder.build()
    }

    override fun onDestroy() {
        _isRunning.value = false
        val proc = daemonProcess
        daemonProcess = null
        runCatching { proc?.destroy() }
        runCatching { proc?.destroyForcibly() }
        runCatching { wakeLock?.release() }
        runCatching { wifiLock?.release() }
        scope.cancel()
        super.onDestroy()
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return "%.1f KB".format(kb)
        val mb = kb / 1024.0
        if (mb < 1024) return "%.1f MB".format(mb)
        return "%.2f GB".format(mb / 1024.0)
    }
}
