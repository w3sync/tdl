package com.tdl.android.network

import com.tdl.android.model.AppSettings
import com.tdl.android.model.AuthSessionState
import com.tdl.android.model.AuthStatus
import com.tdl.android.model.ChatDialog
import com.tdl.android.model.DownloadJob
import com.tdl.android.model.EngineInfo
import com.tdl.android.model.ExportJob
import com.tdl.android.model.JsonFileItem
import com.tdl.android.model.JsonPreview
import com.tdl.android.model.UserInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class TdlApiClient(
    private val baseUrl: String = "http://127.0.0.1:18765/api"
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private suspend fun request(method: String, path: String, body: JSONObject? = null): JSONObject =
        withContext(Dispatchers.IO) {
            val reqBuilder = Request.Builder().url("$baseUrl$path")
            when (method) {
                "GET" -> reqBuilder.get()
                "POST" -> reqBuilder.post((body?.toString() ?: "{}").toRequestBody(jsonMedia))
                "PUT" -> reqBuilder.put((body?.toString() ?: "{}").toRequestBody(jsonMedia))
                "DELETE" -> reqBuilder.delete()
            }
            client.newCall(reqBuilder.build()).execute().use { resp ->
                val text = resp.body?.string() ?: "{}"
                val obj = runCatching { JSONObject(text) }.getOrElse { JSONObject() }
                if (!resp.isSuccessful) {
                    val errMsg = obj.optString("error", "HTTP ${resp.code}")
                    throw RuntimeException(errMsg)
                }
                obj
            }
        }

    suspend fun health(): Boolean = runCatching {
        request("GET", "/health").optBoolean("ok", false)
    }.getOrDefault(false)

    suspend fun shutdown(): Boolean = runCatching {
        request("POST", "/shutdown").optBoolean("ok", false)
    }.getOrDefault(false)

    suspend fun getEngines(): List<EngineInfo> {
        val o = request("GET", "/engines")
        val arr = o.optJSONArray("engines") ?: return emptyList()
        return List(arr.length()) { i ->
            val e = arr.getJSONObject(i)
            EngineInfo(
                id = e.optString("id"),
                name = e.optString("name"),
                description = e.optString("description"),
                available = e.optBoolean("available", false),
                path = e.optString("path", ""),
                version = e.optString("version", "")
            )
        }
    }

    suspend fun getLogs(lines: Int = 200): List<String> {
        val o = request("GET", "/logs?lines=$lines")
        val arr = o.optJSONArray("lines") ?: return emptyList()
        return List(arr.length()) { arr.optString(it) }
    }

    suspend fun clearLogs(): Boolean = runCatching {
        request("DELETE", "/logs").optBoolean("ok", false)
    }.getOrDefault(false)

    suspend fun previewJson(path: String): JsonPreview {
        val o = request("POST", "/json/preview", JSONObject().apply { put("path", path) })
        val arr = o.optJSONArray("items") ?: JSONArray()
        return JsonPreview(
            path = o.optString("path", path),
            chatId = o.optLong("chatId", 0L),
            count = o.optInt("count", arr.length()),
            items = List(arr.length()) { i ->
                val m = arr.getJSONObject(i)
                JsonFileItem(
                    id = m.optInt("id"),
                    type = m.optString("type", "message"),
                    file = m.optString("file", ""),
                    date = m.optInt("date", 0),
                    text = m.optString("text", "")
                )
            }
        )
    }

    suspend fun getSettings(): AppSettings {
        val o = request("GET", "/settings")
        return AppSettings(
            namespace = o.optString("namespace", "default"),
            proxy = o.optString("proxy", ""),
            dir = o.optString("dir", "/storage/emulated/0/Download/tdl"),
            threads = o.optInt("threads", 4),
            limit = o.optInt("limit", 2),
            poolSize = o.optInt("poolSize", 8),
            delayMs = o.optInt("delayMs", 0),
            template = o.optString("template", "{{ .DialogID }}_{{ .MessageID }}_{{ filenamify .FileName }}"),
            rewriteExt = o.optBoolean("rewriteExt", false),
            skipSame = o.optBoolean("skipSame", false),
            group = o.optBoolean("group", false),
            takeout = o.optBoolean("takeout", false),
            desc = o.optBoolean("desc", false),
            debug = o.optBoolean("debug", false),
            engine = o.optString("engine", "auto"),
            maxRetries = o.optInt("maxRetries", 3),
            aria2Args = o.optString("aria2Args", "")
        )
    }

    suspend fun updateSettings(s: AppSettings): AppSettings {
        val body = JSONObject().apply {
            put("namespace", s.namespace)
            put("proxy", s.proxy)
            put("dir", s.dir)
            put("threads", s.threads)
            put("limit", s.limit)
            put("poolSize", s.poolSize)
            put("delayMs", s.delayMs)
            put("template", s.template)
            put("rewriteExt", s.rewriteExt)
            put("skipSame", s.skipSame)
            put("group", s.group)
            put("takeout", s.takeout)
            put("desc", s.desc)
            put("debug", s.debug)
            put("engine", s.engine)
            put("maxRetries", s.maxRetries)
            put("aria2Args", s.aria2Args)
        }
        request("PUT", "/settings", body)
        return s
    }

    suspend fun getNamespaces(): List<String> {
        val arr = request("GET", "/namespaces").optJSONArray("namespaces") ?: return listOf("default")
        return List(arr.length()) { arr.getString(it) }.ifEmpty { listOf("default") }
    }

    suspend fun getAuthStatus(ns: String = ""): AuthStatus {
        val q = if (ns.isNotBlank()) "?ns=$ns" else ""
        val o = request("GET", "/auth/status$q")
        val uObj = o.optJSONObject("user")
        val user = uObj?.let {
            UserInfo(
                id = it.optLong("id"),
                username = it.optString("username", ""),
                firstName = it.optString("firstName", ""),
                lastName = it.optString("lastName", ""),
                phone = it.optString("phone", "")
            )
        }
        return AuthStatus(
            loggedIn = o.optBoolean("loggedIn", false),
            namespace = o.optString("namespace", ns.ifBlank { "default" }),
            user = user,
            error = o.optString("error", "")
        )
    }

    suspend fun logout(ns: String = "") {
        request("POST", "/auth/logout", JSONObject().apply { put("namespace", ns) })
    }

    suspend fun startCodeAuth(phone: String, ns: String = ""): String {
        val o = request("POST", "/auth/code/start", JSONObject().apply {
            put("phone", phone)
            put("namespace", ns)
        })
        return o.getString("sessionId")
    }

    suspend fun submitCode(sessionId: String, code: String) {
        request("POST", "/auth/code/verify", JSONObject().apply {
            put("sessionId", sessionId)
            put("code", code)
        })
    }

    suspend fun submitCodePassword(sessionId: String, password: String) {
        request("POST", "/auth/code/password", JSONObject().apply {
            put("sessionId", sessionId)
            put("password", password)
        })
    }

    suspend fun startQrAuth(ns: String = ""): String {
        val o = request("POST", "/auth/qr/start", JSONObject().apply {
            put("namespace", ns)
        })
        return o.getString("sessionId")
    }

    suspend fun submitQrPassword(sessionId: String, password: String) {
        request("POST", "/auth/qr/password", JSONObject().apply {
            put("sessionId", sessionId)
            put("password", password)
        })
    }

    suspend fun getAuthSession(sessionId: String): AuthSessionState {
        val o = request("GET", "/auth/session/$sessionId")
        val uObj = o.optJSONObject("user")
        val user = uObj?.let {
            UserInfo(
                id = it.optLong("id"),
                username = it.optString("username", ""),
                firstName = it.optString("firstName", ""),
                lastName = it.optString("lastName", ""),
                phone = it.optString("phone", "")
            )
        }
        return AuthSessionState(
            sessionId = o.optString("sessionId", sessionId),
            mode = o.optString("mode", ""),
            state = o.optString("state", ""),
            qrUrl = o.optString("qrUrl", ""),
            user = user,
            error = o.optString("error", "")
        )
    }

    suspend fun listChats(refresh: Boolean = false): List<ChatDialog> {
        val o = request("GET", "/chats?refresh=$refresh")
        val arr = o.optJSONArray("chats") ?: return emptyList()
        return List(arr.length()) { idx ->
            val c = arr.getJSONObject(idx)
            ChatDialog(
                id = c.optLong("id"),
                type = c.optString("type", ""),
                visibleName = c.optString("visible_name", ""),
                username = c.optString("username", "")
            )
        }
    }

    suspend fun startExport(
        chat: String,
        type: String,
        input: List<Int>,
        thread: Int,
        filter: String,
        output: String,
        withContent: Boolean,
        all: Boolean
    ): ExportJob {
        val body = JSONObject().apply {
            put("chat", chat)
            put("type", type)
            put("input", JSONArray(input))
            put("thread", thread)
            put("filter", filter)
            put("output", output)
            put("withContent", withContent)
            put("all", all)
        }
        return parseExportJob(request("POST", "/export", body))
    }

    suspend fun getExport(id: String): ExportJob {
        return parseExportJob(request("GET", "/export/$id"))
    }

    private fun parseExportJob(o: JSONObject): ExportJob {
        val arr = o.optJSONArray("input") ?: JSONArray()
        return ExportJob(
            id = o.getString("id"),
            chat = o.optString("chat", ""),
            type = o.optString("type", "id"),
            input = List(arr.length()) { arr.getInt(it) },
            thread = o.optInt("thread", 0),
            filter = o.optString("filter", "true"),
            output = o.optString("output", ""),
            withContent = o.optBoolean("withContent", false),
            all = o.optBoolean("all", false),
            status = o.optString("status", "running"),
            error = o.optString("error", "")
        )
    }

    suspend fun listDownloads(): List<DownloadJob> {
        val o = request("GET", "/downloads")
        val arr = o.optJSONArray("downloads") ?: return emptyList()
        return List(arr.length()) { idx -> parseDownloadJob(arr.getJSONObject(idx)) }
    }

    suspend fun startDownload(
        title: String,
        urls: List<String>,
        files: List<String>,
        dir: String,
        engine: String = "auto",
        threads: Int = 0,
        limit: Int = 0,
        startPaused: Boolean = false
    ): DownloadJob {
        val body = JSONObject().apply {
            put("title", title)
            put("urls", JSONArray(urls))
            put("files", JSONArray(files))
            put("dir", dir)
            put("engine", engine)
            if (threads > 0) put("threads", threads)
            if (limit > 0) put("limit", limit)
            put("startPaused", startPaused)
        }
        return parseDownloadJob(request("POST", "/downloads", body))
    }

    suspend fun pauseDownload(id: String): DownloadJob =
        parseDownloadJob(request("POST", "/downloads/$id/pause"))

    suspend fun resumeDownload(id: String): DownloadJob =
        parseDownloadJob(request("POST", "/downloads/$id/resume"))

    suspend fun cancelDownload(id: String): DownloadJob =
        parseDownloadJob(request("POST", "/downloads/$id/cancel"))

    suspend fun deleteDownload(id: String) {
        request("DELETE", "/downloads/$id")
    }

    private fun parseDownloadJob(o: JSONObject): DownloadJob {
        val urlsArr = o.optJSONArray("urls") ?: JSONArray()
        val filesArr = o.optJSONArray("files") ?: JSONArray()
        return DownloadJob(
            id = o.getString("id"),
            title = o.optString("title", ""),
            urls = List(urlsArr.length()) { urlsArr.getString(it) },
            files = List(filesArr.length()) { filesArr.getString(it) },
            dir = o.optString("dir", ""),
            engine = o.optString("engine", "tdl"),
            status = o.optString("status", "queued"),
            downloadedBytes = o.optLong("downloadedBytes", 0L),
            totalBytes = o.optLong("totalBytes", 0L),
            speedBps = o.optLong("speedBps", 0L),
            completedItems = o.optInt("completedItems", 0),
            totalItems = o.optInt("totalItems", 0),
            currentFile = o.optString("currentFile", ""),
            error = o.optString("error", ""),
            createdAt = o.optString("createdAt", ""),
            updatedAt = o.optString("updatedAt", "")
        )
    }
}
