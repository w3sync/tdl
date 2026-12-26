package com.tdl.android.runtime

import android.content.Context
import android.os.Build
import com.tdl.android.model.JsonFileItem
import com.tdl.android.model.JsonPreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

data class HelperBinarySpec(
    val id: String,
    val name: String,
    val description: String,
    val defaultRepo: String,
    val upstreamRepo: String,
    val note: String,
    val downloadUrlForAbi: (String) -> String?
)

/**
 * Extensible registry of optional companion binaries that accelerate or expand downloads.
 * Supports downloading from:
 *  - Verified default GitHub release URLs
 *  - Any custom GitHub repository URL (auto-resolves latest release asset for device ABI)
 *  - Any direct binary or .zip release asset URL
 */
object BinaryManager {
    val specs: List<HelperBinarySpec> = listOf(
        HelperBinarySpec(
            id = "aria2c",
            name = "aria2c",
            description = "Multi-connection accelerator for HTTP/HTTPS/FTP & magnet links",
            defaultRepo = "https://github.com/devgianlu/aria2-android",
            upstreamRepo = "https://github.com/aria2/aria2",
            note = "Official aria2/aria2 only publishes desktop/source releases. Default uses devgianlu/aria2-android.",
            downloadUrlForAbi = { abi ->
                when {
                    abi.contains("arm64") ->
                        "https://github.com/devgianlu/aria2-android/releases/latest/download/aria2c-arm64-v8a"
                    abi.contains("armeabi") ->
                        "https://github.com/devgianlu/aria2-android/releases/latest/download/aria2-armeabi-v7a"
                    abi.contains("x86_64") ->
                        "https://github.com/devgianlu/aria2-android/releases/latest/download/aria2c-x86_64"
                    abi.contains("x86") ->
                        "https://github.com/devgianlu/aria2-android/releases/latest/download/aria2c-x86"
                    else ->
                        "https://github.com/devgianlu/aria2-android/releases/latest/download/aria2c-arm64-v8a"
                }
            }
        ),
        HelperBinarySpec(
            id = "yt-dlp",
            name = "yt-dlp",
            description = "Fast extractor for web videos, playlists & audio",
            defaultRepo = "https://github.com/yt-dlp/yt-dlp",
            upstreamRepo = "https://github.com/yt-dlp/yt-dlp",
            note = "Downloads from official yt-dlp/yt-dlp release (note: zipapp requires Python runtime to execute on Android).",
            downloadUrlForAbi = {
                "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp"
            }
        ),
        HelperBinarySpec(
            id = "ffmpeg",
            name = "FFmpeg",
            description = "Remux & merge split video/audio streams",
            defaultRepo = "https://github.com/husen-hn/ffmpeg-android-binary",
            upstreamRepo = "https://github.com/FFmpeg/FFmpeg",
            note = "Official FFmpeg/FFmpeg only publishes source. Default uses husen-hn/ffmpeg-android-binary (.zip auto-extracted).",
            downloadUrlForAbi = { abi ->
                when {
                    abi.contains("arm64") ->
                        "https://github.com/husen-hn/ffmpeg-android-binary/releases/latest/download/arm64-v8a.zip"
                    abi.contains("armeabi") ->
                        "https://github.com/husen-hn/ffmpeg-android-binary/releases/latest/download/armeabi-v7a.zip"
                    abi.contains("x86_64") ->
                        "https://github.com/husen-hn/ffmpeg-android-binary/releases/latest/download/x86_64.zip"
                    else ->
                        "https://github.com/husen-hn/ffmpeg-android-binary/releases/latest/download/arm64-v8a.zip"
                }
            }
        )
    )

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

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

    private fun parseGitHubRepoSlug(input: String): String? {
        val trimmed = input.trim().trimEnd('/')
        val fullMatch = Regex("^https?://github\\.com/([^/]+/[^/]+?)(?:\\.git)?$", RegexOption.IGNORE_CASE)
            .find(trimmed)
        if (fullMatch != null) return fullMatch.groupValues[1]

        val shortMatch = Regex("^([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)$").find(trimmed)
        if (shortMatch != null) return shortMatch.groupValues[1]

        return null
    }

    private fun resolveLatestReleaseAsset(repoSlug: String, binaryId: String, abi: String): String {
        val apiUrl = "https://api.github.com/repos/$repoSlug/releases/latest"
        val req = Request.Builder()
            .url(apiUrl)
            .header("User-Agent", "tdl-android")
            .header("Accept", "application/vnd.github+json")
            .build()

        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("GitHub API error (HTTP ${resp.code}) for $repoSlug")
            }
            val body = resp.body?.string() ?: throw IllegalStateException("Empty GitHub API response")
            val json = JSONObject(body)
            val assets = json.optJSONArray("assets") ?: JSONArray()
            if (assets.length() == 0) {
                throw IllegalStateException("No release assets found in $repoSlug")
            }

            val abiTokens = when {
                abi.contains("arm64") -> listOf("arm64-v8a", "arm64", "aarch64")
                abi.contains("armeabi") -> listOf("armeabi-v7a", "armv7", "armhf", "arm")
                abi.contains("x86_64") -> listOf("x86_64", "amd64")
                abi.contains("x86") -> listOf("x86", "i686", "386")
                else -> listOf(abi.lowercase())
            }
            val idTokens = listOf(binaryId.lowercase(), binaryId.lowercase().removeSuffix("c"))

            var bestUrl: String? = null
            var bestScore = -1
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name").lowercase()
                val dlUrl = a.optString("browser_download_url")
                if (dlUrl.isBlank()) continue
                if (name.endsWith(".sha256") || name.endsWith(".sig") || name.endsWith(".asc") || name.endsWith(".txt")) continue

                var score = 0
                if (abiTokens.any { name.contains(it) }) score += 10
                if (name.contains("android")) score += 5
                if (idTokens.any { name.contains(it) }) score += 4
                if (!name.endsWith(".zip") && !name.endsWith(".tar.gz")) score += 2

                if (score > bestScore) {
                    bestScore = score
                    bestUrl = dlUrl
                }
            }
            return bestUrl
                ?: throw IllegalStateException("No matching Android asset found for $abi in $repoSlug")
        }
    }

    private fun resolveDownloadUrl(spec: HelperBinarySpec, customInput: String?, abi: String): String {
        val raw = customInput?.trim().orEmpty()
        if (raw.isEmpty()) {
            return spec.downloadUrlForAbi(abi)
                ?: throw IllegalStateException("No default download URL for ${spec.name} ($abi)")
        }
        val slug = parseGitHubRepoSlug(raw)
        if (slug != null) {
            return resolveLatestReleaseAsset(slug, spec.id, abi)
        }
        return raw
    }

    suspend fun installBinary(context: Context, spec: HelperBinarySpec, customUrl: String? = null): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
                val url = resolveDownloadUrl(spec, customUrl, abi)

                val target = getBinaryFile(context, spec.id)
                val isZip = url.substringBefore('?').lowercase().endsWith(".zip")
                val tmp = File(binDir(context), if (isZip) "${spec.id}.zip.tmp" else "${spec.id}.tmp")

                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "tdl-android")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Download failed (HTTP ${resp.code}): $url")
                    }
                    resp.body?.byteStream()?.use { input ->
                        tmp.outputStream().use { output -> input.copyTo(output) }
                    } ?: throw IllegalStateException("Empty response body")
                }

                if (isZip) {
                    val outDir = binDir(context)
                    var extractedMain: File? = null
                    ZipInputStream(tmp.inputStream().buffered()).use { zis ->
                        while (true) {
                            val entry = zis.nextEntry ?: break
                            if (entry.isDirectory) continue
                            val baseName = File(entry.name).name
                            if (baseName.isBlank()) continue
                            if (baseName == spec.id || baseName == "ffprobe" || baseName.endsWith(".so")) {
                                val outFile = File(outDir, baseName)
                                outFile.outputStream().use { output -> zis.copyTo(output) }
                                outFile.setExecutable(true, false)
                                if (baseName == spec.id) extractedMain = outFile
                            }
                            zis.closeEntry()
                        }
                    }
                    tmp.delete()
                    extractedMain
                        ?: throw IllegalStateException("Archive did not contain '${spec.id}' binary")
                } else {
                    if (target.exists()) target.delete()
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                    target.setExecutable(true, false)
                    target
                }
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
