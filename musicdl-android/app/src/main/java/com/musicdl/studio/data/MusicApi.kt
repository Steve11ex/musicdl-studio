package com.musicdl.studio.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * HTTP client for the MusicDL Studio LAN backend plus the Google Drive
 * Apps Script cloud-sync protocol (identical to desktop `backend/cloud_sync.py`).
 */
class MusicApi(
    private val client: OkHttpClient = defaultClient(),
) {

    // -----------------------------------------------------------------------
    // LAN backend
    // -----------------------------------------------------------------------

    suspend fun checkHealth(baseUrl: String): Result<String> = withContext(Dispatchers.IO) {
        resultOf {
            val url = baseHttpUrl(baseUrl).newBuilder().addPathSegments("api/health").build()
            val request = Request.Builder().url(url).get().build()
            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty().trim()
                if (!response.isSuccessful) {
                    throw IOException("连接失败: ${httpDetail(response, raw)}")
                }
                val status = runCatching { JSONObject(raw).stringOr("status") }.getOrNull()
                status?.takeIf { it.isNotBlank() } ?: raw
            }
        }
    }

    /**
     * Streams `/api/search/stream` SSE events, invoking [onBatch] as soon as
     * each source batch arrives and [onDone] once the stream finishes.
     * Callbacks are invoked on the IO dispatcher.
     *
     * Throws [IOException] on HTTP/network/backend errors.
     */
    suspend fun searchStream(
        baseUrl: String,
        query: String,
        onBatch: (sourceLabel: String, tracks: List<Track>) -> Unit,
        onDone: (total: Int, elapsedMs: Long) -> Unit,
    ) {
        val url = baseHttpUrl(baseUrl).newBuilder()
            .addPathSegments("api/search/stream")
            .addQueryParameter("q", query)
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Accept", "text/event-stream")
            .get()
            .build()
        val call = client.newCall(request)

        withContext(Dispatchers.IO) {
            val cancelHandle = coroutineContext[Job]?.invokeOnCompletion { cause ->
                if (cause != null) call.cancel()
            }
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        val raw = response.body?.string().orEmpty()
                        throw IOException("搜索失败: ${httpDetail(response, raw)}")
                    }
                    val source = response.body?.source()
                        ?: throw IOException("搜索失败: 服务器返回了空响应")

                    val startedAtNanos = System.nanoTime()
                    var total = 0
                    var doneCalled = false

                    while (true) {
                        ensureActive()
                        val line = source.readUtf8Line() ?: break
                        val trimmed = line.trim()
                        if (!trimmed.startsWith("data:")) continue
                        val data = trimmed.removePrefix("data:").trim()
                        if (data.isEmpty()) continue
                        val event = runCatching { JSONObject(data) }.getOrNull() ?: continue

                        when (event.stringOr("type")) {
                            "batch" -> {
                                val label = event.stringOrFirst(
                                    "source_label",
                                    "source",
                                    fallback = "未知音源",
                                )
                                val tracks = parseTracks(event.optJSONArray("tracks"))
                                total += tracks.size
                                onBatch(label, tracks)
                            }

                            "done" -> {
                                val finalTotal = event.intOrFirst("total", fallback = total)
                                val elapsedMs = event.longOrFirst(
                                    "elapsed_ms",
                                    "elapsedMs",
                                    fallback = elapsedMsSince(startedAtNanos),
                                )
                                doneCalled = true
                                onDone(finalTotal, elapsedMs)
                            }

                            "error" -> {
                                throw IOException(
                                    event.stringOrFirst("error", "message", fallback = "搜索失败"),
                                )
                            }

                            else -> Unit // "start" / "source_error" are informational
                        }
                    }

                    if (!doneCalled) {
                        onDone(total, elapsedMsSince(startedAtNanos))
                    }
                }
            } finally {
                cancelHandle?.dispose()
            }
        }
    }

    suspend fun parsePlaylist(
        baseUrl: String,
        input: String,
        platform: String?,
    ): Result<Triple<String, String, List<Track>>> = withContext(Dispatchers.IO) {
        resultOf {
            val url = baseHttpUrl(baseUrl).newBuilder().addPathSegments("api/playlist/parse").build()
            val body = JSONObject()
                .put("url", input.trim())
                .put("platform", platform ?: JSONObject.NULL)
            val request = Request.Builder()
                .url(url)
                .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IOException("解析歌单失败: ${httpDetail(response, raw)}")
                }
                val obj = parseJsonObject(raw, "解析歌单失败")
                val error = obj.stringOrFirst("error", "detail", "message")
                if (error.isNotBlank()) throw IOException(error)

                val sourceLabel = obj.stringOrFirst("source_label", "sourceLabel").ifBlank { "歌单" }
                val suggestedName = obj.stringOrFirst("suggested_name", "suggestedName")
                    .ifBlank { "${sourceLabel}导入歌单" }
                val tracks = parseTracks(obj.optJSONArray("tracks"))
                Triple(sourceLabel, suggestedName, tracks)
            }
        }
    }

    fun resolveCoverUrl(baseUrl: String, track: Track): String {
        val cover = track.coverUrl.trim()
        if (cover.isEmpty()) return ""
        if (!cover.startsWith("/")) return cover
        val base = normalizeBaseUrl(baseUrl)
        return base.trimEnd('/') + cover
    }

    fun resolveStreamUrl(baseUrl: String, track: Track): String {
        return baseHttpUrl(baseUrl).newBuilder()
            .addPathSegments("api/stream")
            .addPathSegment(track.id)
            .build()
            .toString()
    }

    // -----------------------------------------------------------------------
    // Google Drive cloud sync (Apps Script Web App)
    // -----------------------------------------------------------------------

    /**
     * Uploads [payload] to the configured Apps Script endpoint using the same
     * `{"token": ..., "payload": ...}` request as the desktop client.
     *
     * @return a human-readable summary such as `上传 12 首喜欢 · 3 个收藏夹`.
     */
    suspend fun uploadToGoogleDrive(
        config: CloudSyncConfig,
        payload: JSONObject,
    ): Result<String> = withContext(Dispatchers.IO) {
        resultOf {
            val url = validateAppsScriptUrl(config.appsScriptUrl)
            val body = JSONObject()
                .put("token", config.secretToken)
                .put("payload", payload)
            val request = Request.Builder()
                .url(url)
                .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IOException("上传失败: ${httpDetail(response, raw)}")
                }
                val obj = parseJsonObject(raw, "上传失败")
                ensureScriptOk(obj, "上传失败")

                val favCount = payload.optJSONArray("favorites")?.length() ?: 0
                val colCount = payload.optJSONArray("collections")?.length() ?: 0
                "上传 $favCount 首喜欢 · $colCount 个收藏夹"
            }
        }
    }

    suspend fun pullFromGoogleDrive(config: CloudSyncConfig): Result<JSONObject> =
        withContext(Dispatchers.IO) {
            resultOf {
                val urlString = validateAppsScriptUrl(config.appsScriptUrl)
                val httpUrl = urlString.toHttpUrlOrNull()
                    ?: throw IllegalArgumentException("Google Apps Script Web App URL 格式无效")
                val url = httpUrl.newBuilder()
                    .addQueryParameter("token", config.secretToken)
                    .build()
                val request = Request.Builder().url(url).get().build()
                client.newCall(request).execute().use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        throw IOException("拉取失败: ${httpDetail(response, raw)}")
                    }
                    val obj = parseJsonObject(raw, "拉取失败")
                    ensureScriptOk(obj, "拉取失败")

                    val payload = obj.optJSONObject("payload") ?: obj
                    if (!payload.has("favorites") && !payload.has("collections")) {
                        throw IOException("拉取失败: 云端未找到有效的同步数据")
                    }
                    payload
                }
            }
        }

    // -----------------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------------

    private fun baseHttpUrl(baseUrl: String): HttpUrl {
        val normalized = normalizeBaseUrl(baseUrl)
        return normalized.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("服务器地址格式无效: $baseUrl")
    }

    private fun normalizeBaseUrl(baseUrl: String): String {
        val trimmed = baseUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) throw IllegalArgumentException("服务器地址不能为空")
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "http://$trimmed"
        }
    }

    private fun validateAppsScriptUrl(url: String): String {
        val cleaned = url.trim()
        if (cleaned.isEmpty()) {
            throw IllegalArgumentException("请先配置 Google Apps Script Web App URL")
        }
        if (!cleaned.startsWith("http://", ignoreCase = true) &&
            !cleaned.startsWith("https://", ignoreCase = true)
        ) {
            throw IllegalArgumentException("Google Apps Script Web App URL 格式无效")
        }
        return cleaned
    }

    private fun ensureScriptOk(obj: JSONObject, action: String) {
        if (obj.has("ok") && !obj.isNull("ok") && !obj.optBoolean("ok", true)) {
            var err = obj.stringOr("error").ifBlank { "脚本返回失败" }
            if (err.equals("unauthorized", ignoreCase = true)) {
                err = "安全口令无效"
            }
            throw IOException("$action: $err")
        }
    }

    private fun parseJsonObject(raw: String, action: String): JSONObject {
        return try {
            JSONObject(raw)
        } catch (e: JSONException) {
            throw IOException("$action: 返回内容不是有效的 JSON")
        }
    }

    private fun httpDetail(response: Response, raw: String): String {
        var detail = "HTTP ${response.code}"
        if (raw.isNotBlank()) {
            runCatching {
                val obj = JSONObject(raw)
                val message = obj.stringOrFirst("error", "detail", "message")
                if (message.isNotBlank()) detail = message
            }
        }
        return detail
    }

    private fun parseTracks(array: JSONArray?): List<Track> {
        if (array == null) return emptyList()
        val result = ArrayList<Track>(array.length())
        for (i in 0 until array.length()) {
            array.optJSONObject(i)?.let { result.add(Track.fromJson(it)) }
        }
        return result
    }

    private fun elapsedMsSince(startedAtNanos: Long): Long =
        (System.nanoTime() - startedAtNanos) / 1_000_000L

    private inline fun <T> resultOf(block: () -> T): Result<T> {
        return try {
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        /** Ready-to-paste Google Apps Script matching desktop `backend/cloud_sync.py`. */
        val APPS_SCRIPT_TEMPLATE: String = """
            const FOLDER_NAME = 'MusicDL Studio';
            const FILE_NAME = 'musicdl_cloud_sync.json';
            // Optional: set a shared secret here, then enter the same token in MusicDL Studio.
            const SECRET_TOKEN = '';

            function verifyToken_(e, body) {
              if (!SECRET_TOKEN) return true;
              var queryToken = (e && e.parameter && e.parameter.token) || '';
              var bodyToken = (body && body.token) || '';
              var headerToken = '';
              if (e && e.postData && e.postData.headers) {
                for (var key in e.postData.headers) {
                  if (String(key).toLowerCase() === 'x-sync-token') {
                    headerToken = e.postData.headers[key];
                    break;
                  }
                }
              }
              return String(queryToken) === SECRET_TOKEN
                || String(bodyToken) === SECRET_TOKEN
                || String(headerToken) === SECRET_TOKEN;
            }

            function json_(obj) {
              return ContentService
                .createTextOutput(JSON.stringify(obj))
                .setMimeType(ContentService.MimeType.JSON);
            }

            function getFolder_() {
              var it = DriveApp.getFoldersByName(FOLDER_NAME);
              return it.hasNext() ? it.next() : DriveApp.createFolder(FOLDER_NAME);
            }

            function doGet(e) {
              try {
                if (!verifyToken_(e, null)) {
                  return json_({ ok: false, error: 'unauthorized' });
                }
                var folder = getFolder_();
                var files = folder.getFilesByName(FILE_NAME);
                if (!files.hasNext()) {
                  return json_({ version: 1, exported_at: 0, favorites: [], collections: [] });
                }
                var file = files.next();
                var raw = file.getBlob().getDataAsString();
                return json_(raw ? JSON.parse(raw) : { version: 1, favorites: [], collections: [] });
              } catch (err) {
                return json_({ ok: false, error: String(err) });
              }
            }

            function doPost(e) {
              try {
                var body = {};
                if (e && e.postData && e.postData.contents) {
                  try {
                    body = JSON.parse(e.postData.contents);
                  } catch (parseErr) {
                    body = {};
                  }
                }
                if (!verifyToken_(e, body)) {
                  return json_({ ok: false, error: 'unauthorized' });
                }
                var payload = (body && body.payload) ? body.payload : body;
                if (!payload || typeof payload !== 'object'
                    || (payload.favorites === undefined && payload.collections === undefined)) {
                  return json_({ ok: false, error: 'invalid payload' });
                }
                var folder = getFolder_();
                var files = folder.getFilesByName(FILE_NAME);
                var file = files.hasNext()
                  ? files.next()
                  : folder.createFile(FILE_NAME, '{}', MimeType.JSON);
                file.setContent(JSON.stringify(payload));
                return json_({
                  ok: true,
                  updated_at: Math.floor(Date.now() / 1000),
                  file_id: file.getId()
                });
              } catch (err) {
                return json_({ ok: false, error: String(err) });
              }
            }
        """.trimIndent()
    }
}
