package com.tdl.android.runtime

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import com.tdl.android.model.JsonFileItem
import com.tdl.android.model.JsonPreview
import java.io.File
import java.util.concurrent.TimeUnit

data class HelperBinarySpec(
    val id: String,
    val name: String,
    val description: String,
    val downloadUrlForAbi: (String) -> String?
)

/**
 * Extensible registry of optional companion binaries that accelerate or expand downloads.
 * Add new tools here without changing the Settings UI.
 */
object BinaryManager {
    val specs: List<HelperBinarySpec> = listOf(
        HelperBinarySpec(
            id = "aria2c",
            name = "aria2c",
            description = "Multi-connection accelerator for HTTP/HTTPS/FTP & magnet links",
            downloadUrlForAbi = { abi ->
                val arch = abiToArch(abi)
                "https://github.com/w3sync/tdl/releases/latest/download/aria2c-android-$arch"
            }
        ),
        HelperBinarySpec(
            id = "yt-dlp",
            name = "yt-dlp",
            description = "Fast extractor for web videos, playlists & audio",
            downloadUrlForAbi = { abi ->
                val arch = abiToArch(abi)
                "https://github.com/w3sync/tdl/releases/latest/download/yt-dlp-android-$arch"
            }
        ),
        HelperBinarySpec(
            id = "ffmpeg",
            name = "FFmpeg",
            description = "Remux & merge split video/audio streams",
            downloadUrlForAbi = { abi ->
                val arch = abiToArch(abi)
                "https://github.com/w3sync/tdl/releases/latest/download/ffmpeg-android-$arch"
            }
        )
    )

    private fun abiToArch(abi: String): String = when {
        abi.contains("arm64") -> "arm64"
        abi.contains("armeabi") -> "armv7"
        abi.contains("x86_64") -> "amd64"
        else -> "arm64"
    }

    fun binDir(context: Context): File = File(context.filesDir, "bin").apply { mkdirs() }

    fun getBinaryFile(context: Context, id: String): File = File(binDir(context), id)

    fun isInstalled(context: Context, id: String): Boolean {
        val f = getBinaryFile(context, id)
        return f.exists() && f.length() > 0 && f.canExecute()
    }

    fun removeBinary(context: Context, id: String): Boolean {
        val f = getBinaryFile(context, id)
        return !f.exists() || f.delete()
    }

    suspend fun installBinary(context: Context, spec: HelperBinarySpec, customUrl: String? = null): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
                val url = customUrl?.takeIf { it.isNotBlank() }
                    ?: spec.downloadUrlForAbi(abi)
                    ?: throw IllegalStateException("No download URL for ${spec.name} ($abi)")

                val target = getBinaryFile(context, spec.id)
                val tmp = File(binDir(context), "${spec.id}.tmp")

                val client = OkHttpClient.Builder()
                    .connectTimeout(15, TimeUnit.SECONDS)
                    .readTimeout(180, TimeUnit.SECONDS)
                    .followRedirects(true)
                    .build()

                val req = Request.Builder().url(url).build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Download failed (HTTP ${resp.code}): $url")
                    }
                    resp.body?.byteStream()?.use { input ->
                        tmp.outputStream().use { output -> input.copyTo(output) }
                    } ?: throw IllegalStateException("Empty response body")
                }

                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                target.setExecutable(true, false)
                target
            }
        }

    /**
     * Parses a tdl export JSON file locally so users can inspect & deselect items
     * even before/without hitting the daemon.
     */
    suspend fun parseJsonLocal(path: String): Result<JsonPreview> = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(path)
            val root = JSONObject(file.readText())
            val chatId = root.optLong("id", 0L)
            val arr = root.optJSONArray("messages") ?: JSONArray()
            val items = List(arr.length()) { i ->
                val m = arr.getJSONObject(i)
                JsonFileItem(
                    id = m.optInt("id"),
                    type = m.optString("type", "message"),
                    file = m.optString("file", ""),
                    date = m.optInt("date", 0),
                    text = m.optString("text", "")
                )
            }
            JsonPreview(path = path, chatId = chatId, count = items.size, items = items)
        }
    }

    /**
     * Writes a filtered copy of a tdl export JSON keeping only the selected message IDs.
     */
    suspend fun writeFilteredJson(
        context: Context,
        sourcePath: String,
        selectedIds: Set<Int>
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val src = File(sourcePath)
            val root = JSONObject(src.readText())
            val arr = root.optJSONArray("messages") ?: JSONArray()
            val filtered = JSONArray()
            for (i in 0 until arr.length()) {
                val m = arr.getJSONObject(i)
                if (selectedIds.contains(m.optInt("id"))) {
                    filtered.put(m)
                }
            }
            root.put("messages", filtered)
            val importsDir = File(context.filesDir, ".tdl/imports").apply { mkdirs() }
            val out = File(importsDir, "${src.nameWithoutExtension}-sel-${System.currentTimeMillis()}.json")
            out.writeText(root.toString())
            out
        }
    }
}
