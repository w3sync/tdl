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
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        while (scope.isActive) {
            runCatching {
                val jobs = api.listDownloads()
                val active = jobs.filter { it.status == "downloading" }
                if (active.isNotEmpty()) {
                    val totalSpeed = active.sumOf { it.speedBps }
                    val speedStr = formatBytes(totalSpeed) + "/s"
                    val title = if (active.size == 1) active.first().title else "${active.size} active downloads"
                    val current = active.first().currentFile.ifBlank { "Preparing..." }
                    nm.notify(NOTIF_ID, buildNotification("$title • $speedStr", current))
                } else {
                    val pausedCount = jobs.count { it.status == "paused" }
                    val sub = if (pausedCount > 0) "$pausedCount paused download(s)" else "Idle • Tap to open"
                    nm.notify(NOTIF_ID, buildNotification("TDL Engine Running", sub))
                }
            }
            delay(2000)
        }
    }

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

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingOpen = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, TdlForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val pendingStop = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingOpen)
            .addAction(android.R.drawable.ic_media_pause, "Stop", pendingStop)
            .build()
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
