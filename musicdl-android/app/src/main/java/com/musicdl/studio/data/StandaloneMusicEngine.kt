package com.musicdl.studio.data

import android.content.Context
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class MusicSourceMeta(
    val id: String,
    val label: String,
    val badge: String,
)

/**
 * 100% Standalone Android Music Engine — directly talks to Kuwo, Netease, QQ, and Migu
 * APIs (ported from musicdl protocols) plus Apple Music 1200px artwork upgrade.
 * Zero desktop server required.
 */
class StandaloneMusicEngine(
    private val client: OkHttpClient = defaultClient(),
) {
    private data class TimedCache<T>(val timestampMs: Long, val value: T)

    // Fast short-timeout client sharing the same connection pool for Range HQ probing
    private val probeClient: OkHttpClient = client.newBuilder()
        .connectTimeout(3500, TimeUnit.MILLISECONDS)
        .readTimeout(4500, TimeUnit.MILLISECONDS)
        .build()

    private val searchCache = ConcurrentHashMap<String, TimedCache<List<Pair<String, List<Track>>>>>()
    private val resolvedCache = ConcurrentHashMap<String, TimedCache<Track>>()
    private val lyricCache = ConcurrentHashMap<String, TimedCache<String>>()
    private val itunesCoverCache = ConcurrentHashMap<String, TimedCache<String>>()

    // -----------------------------------------------------------------------
    // Concurrent Progressive Multi-Source Search
    // -----------------------------------------------------------------------

    suspend fun searchStream(
        query: String,
        sources: List<String>,
        onBatch: (sourceLabel: String, tracks: List<Track>) -> Unit,
        onDone: (total: Int, elapsedMs: Long) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            onDone(0, 0L)
            return@withContext
        }
        val activeSources = sources.ifEmpty { DEFAULT_SOURCES }
        val started = System.nanoTime()
        val cacheKey = "${trimmed.lowercase(Locale.US)}|${activeSources.sorted().joinToString(",")}"
        val nowMs = System.currentTimeMillis()
        searchCache[cacheKey]?.takeIf { nowMs - it.timestampMs < 180_000L }?.let { cached ->
            var sum = 0
            for ((label, list) in cached.value) {
                sum += list.size
                onBatch(label, list)
            }
            onDone(sum, (System.nanoTime() - started) / 1_000_000L)
            return@withContext
        }

        val total = AtomicInteger(0)
        val collected = java.util.Collections.synchronizedList(mutableListOf<Pair<String, List<Track>>>())

        coroutineScope {
            activeSources.map { src ->
                async {
                    val rawTracks = runCatching {
                        when (src) {
                            SOURCE_KUWO -> searchKuwo(trimmed)
                            SOURCE_NETEASE -> searchNetease(trimmed)
                            SOURCE_QQ -> searchQQ(trimmed)
                            SOURCE_MIGU -> searchMigu(trimmed)
                            else -> emptyList()
                        }
                    }.getOrDefault(emptyList())

                    val tracks = rawTracks
                        .filter(::isCandidateFullTrack)
                        .sortedByDescending(::trackQualityScore)

                    if (tracks.isNotEmpty()) {
                        total.addAndGet(tracks.size)
                        val label = ALL_SOURCES.firstOrNull { it.id == src }?.label ?: src
                        collected.add(label to tracks)
                        onBatch(label, tracks)
                    }
                }
            }.awaitAll()
        }

        if (collected.isNotEmpty()) {
            if (searchCache.size > 40) searchCache.clear()
            searchCache[cacheKey] = TimedCache(System.currentTimeMillis(), collected.toList())
        }

        val elapsedMs = (System.nanoTime() - started) / 1_000_000L
        onDone(total.get(), elapsedMs)
    }

    private fun searchKuwo(keyword: String, limit: Int = 8): List<Track> {
        val encoded = URLEncoder.encode(keyword, "UTF-8")
        val url = "http://www.kuwo.cn/search/searchMusicBykeyWord" +
            "?vipver=1&client=kt&ft=music&cluster=0&strategy=2012&encoding=utf8" +
            "&rformat=json&mobi=1&issubtitle=1&show_copyright_off=1&pn=0&rn=$limit&all=$encoded"
        val body = getText(url) ?: return emptyList()
        // Kuwo sometimes uses single quotes in JSON
        val json = runCatching { JSONObject(body) }.getOrElse {
            runCatching { JSONObject(body.replace('\'', '"')) }.getOrNull()
        } ?: return emptyList()
        val list = json.optJSONArray("abslist") ?: return emptyList()
        val out = mutableListOf<Track>()
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            val rid = item.optString("MUSICRID").removePrefix("MUSIC_").trim()
            if (rid.isEmpty()) continue
            val name = decodeHtml(item.optString("SONGNAME").ifBlank { item.optString("NAME") })
            val artist = decodeHtml(item.optString("ARTIST").replace("&", ", "))
            val album = decodeHtml(item.optString("ALBUM"))
            val durS = item.optString("DURATION").toIntOrNull() ?: 0
            val rawCover = item.optString("hts_MVPIC").ifBlank { item.optString("web_albumpic_short") }.let { raw ->
                when {
                    raw.startsWith("http") -> raw
                    raw.isNotBlank() -> "https://img4.kuwo.cn/star/albumcover/$raw"
                    else -> ""
                }
            }
            val hdCover = upgradeCoverUrl(rawCover)
            val hasFlac = item.optString("MINFO").contains("flac", ignoreCase = true)
            out.add(
                Track(
                    id = "kw_$rid",
                    songName = name.ifBlank { "未知歌曲" },
                    singers = artist.ifBlank { "未知歌手" },
                    album = album.ifBlank { "-" },
                    source = SOURCE_KUWO,
                    sourceLabel = "酷我音乐",
                    sourceBadge = "酷我",
                    ext = if (hasFlac) "flac" else "mp3",
                    isLossless = hasFlac,
                    duration = formatSec(durS),
                    durationS = durS,
                    hasLyric = true,
                    coverUrl = hdCover,
                    rawCoverUrl = rawCover,
                ),
            )
        }
        return out
    }

    private fun searchNetease(keyword: String, limit: Int = 8): List<Track> {
        val form = FormBody.Builder()
            .add("s", keyword)
            .add("type", "1")
            .add("limit", limit.toString())
            .add("offset", "0")
            .build()
        val req = Request.Builder()
            .url("https://music.163.com/api/cloudsearch/pc")
            .header("User-Agent", CHROME_UA)
            .header("Referer", "https://music.163.com/")
            .post(form)
            .build()
        val body = executeText(req) ?: return emptyList()
        val songs = runCatching {
            JSONObject(body).optJSONObject("result")?.optJSONArray("songs")
        }.getOrNull() ?: return emptyList()

        val out = mutableListOf<Track>()
        for (i in 0 until songs.length()) {
            val item = songs.optJSONObject(i) ?: continue
            val sid = item.optLong("id", 0L)
            if (sid <= 0L) continue
            val name = item.optString("name").trim()
            val singers = extractNameList(item.optJSONArray("ar"))
            val al = item.optJSONObject("al")
            val album = al?.optString("name").orEmpty().trim()
            val rawCover = al?.optString("picUrl").orEmpty().trim()
            val durS = (item.optLong("dt", 0L) / 1000L).toInt().coerceAtLeast(0)
            out.add(
                Track(
                    id = "wy_$sid",
                    songName = name.ifBlank { "未知歌曲" },
                    singers = singers.ifBlank { "未知歌手" },
                    album = album.ifBlank { "-" },
                    source = SOURCE_NETEASE,
                    sourceLabel = "网易云音乐",
                    sourceBadge = "网易",
                    ext = "mp3",
                    isLossless = false,
                    duration = formatSec(durS),
                    durationS = durS,
                    hasLyric = true,
                    coverUrl = upgradeCoverUrl(rawCover),
                    rawCoverUrl = rawCover,
                ),
            )
        }
        return out
    }

    private fun searchQQ(keyword: String, limit: Int = 8): List<Track> {
        val encoded = URLEncoder.encode(keyword, "UTF-8")
        val url = "https://music-api.gdstudio.xyz/api.php?types=search&source=tencent&name=$encoded&count=$limit"
        val body = getText(url) ?: return emptyList()
        val arr = runCatching { JSONArray(body) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<Track>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val sid = item.optString("id").trim()
            if (sid.isEmpty()) continue
            val name = item.optString("name").trim()
            val artistArr = item.optJSONArray("artist")
            val singers = if (artistArr != null) {
                (0 until artistArr.length()).mapNotNull { artistArr.optString(it).takeIf { s -> s.isNotBlank() } }
                    .joinToString(", ")
            } else {
                item.optString("artist")
            }
            val album = item.optString("album").trim()
            val picId = item.optString("pic_id").trim()
            val cover = if (picId.isNotEmpty() && !picId.startsWith("http")) {
                "https://y.gtimg.cn/music/photo_new/T002R800x800M000${picId}.jpg"
            } else {
                upgradeCoverUrl(picId)
            }
            out.add(
                Track(
                    id = "qq_$sid",
                    songName = name.ifBlank { "未知歌曲" },
                    singers = singers.ifBlank { "未知歌手" },
                    album = album.ifBlank { "-" },
                    source = SOURCE_QQ,
                    sourceLabel = "QQ音乐",
                    sourceBadge = "QQ",
                    ext = "mp3",
                    isLossless = false,
                    duration = "--:--",
                    durationS = 0,
                    hasLyric = true,
                    coverUrl = cover,
                    rawCoverUrl = cover,
                ),
            )
        }
        return out
    }

    private fun searchMigu(keyword: String, limit: Int = 8): List<Track> {
        val url = "https://c.musicapp.migu.cn/v1.0/content/search_all.do".toHttpUrlOrNull()!!
            .newBuilder()
            .addQueryParameter("text", keyword)
            .addQueryParameter("pageNo", "1")
            .addQueryParameter("pageSize", limit.toString())
            .addQueryParameter("isCopyright", "1")
            .addQueryParameter("sort", "1")
            .addQueryParameter("searchSwitch", """{"song":1,"album":0,"singer":0,"tagSong":1,"mvSong":0,"bestShow":1}""")
            .build()
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", CHROME_UA)
            .header("Origin", "https://h5.nf.migu.cn")
            .header("Referer", "https://h5.nf.migu.cn/")
            .header("ua", "Android_migu")
            .header("version", "6.8.8")
            .header("channel", "014021I")
            .get()
            .build()
        val body = executeText(req) ?: return emptyList()
        val arr = runCatching {
            JSONObject(body).optJSONObject("songResultData")?.optJSONArray("result")
        }.getOrNull() ?: return emptyList()

        val out = mutableListOf<Track>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val contentId = item.optString("contentId").trim()
            val copyrightId = item.optString("copyrightId").trim()
            if (contentId.isEmpty() || copyrightId.isEmpty()) continue
            val name = item.optString("name").trim()
            val singers = extractNameList(item.optJSONArray("singers"))
            val album = extractNameList(item.optJSONArray("albums"))
            val imgs = item.optJSONArray("imgItems")
            val rawCover = if (imgs != null && imgs.length() > 0) {
                imgs.optJSONObject(imgs.length() - 1)?.optString("img").orEmpty()
            } else {
                ""
            }
            val fullCover = when {
                rawCover.startsWith("http") -> rawCover
                rawCover.isNotBlank() -> "https://d.musicapp.migu.cn$rawCover"
                else -> ""
            }
            out.add(
                Track(
                    id = "mg_${contentId}_$copyrightId",
                    songName = name.ifBlank { "未知歌曲" },
                    singers = singers.ifBlank { "未知歌手" },
                    album = album.ifBlank { "-" },
                    source = SOURCE_MIGU,
                    sourceLabel = "咪咕音乐",
                    sourceBadge = "咪咕",
                    ext = "mp3",
                    isLossless = false,
                    duration = "--:--",
                    durationS = 0,
                    hasLyric = true,
                    coverUrl = upgradeCoverUrl(fullCover),
                    rawCoverUrl = fullCover,
                ),
            )
        }
        return out
    }

    // -----------------------------------------------------------------------
    // Real-Time Playable URL + LRC Lyric + HD Cover Resolution
    // -----------------------------------------------------------------------

    suspend fun resolvePlayableTrack(track: Track): Result<Track> = withContext(Dispatchers.IO) {
        // 1. Offline local file takes top priority (instant)
        if (track.localPath.isNotBlank() && File(track.localPath).exists()) {
            return@withContext Result.success(track)
        }

        // 2. In-memory TTL cache (15 min) for instant replay / prev-next switch
        val nowMs = System.currentTimeMillis()
        resolvedCache[track.id]?.takeIf { nowMs - it.timestampMs < 900_000L }?.let { cached ->
            return@withContext Result.success(cached.value)
        }

        // 3. Resolve directly from the track's own source (audio-first, non-blocking fallback lyrics)
        val direct = resolveBySource(track)
        if (direct != null && direct.audioUrl.startsWith("http")) {
            val enriched = enrichCoverIfNeeded(direct)
            if (resolvedCache.size > 80) resolvedCache.clear()
            resolvedCache[track.id] = TimedCache(System.currentTimeMillis(), enriched)
            return@withContext Result.success(enriched)
        }

        // 4. Smart cross-source fallback (so saved/imported tracks almost never fail)
        val fallbackQuery = "${track.songName} ${track.singers}".trim()
        if (fallbackQuery.isNotEmpty()) {
            val kuwoHits = runCatching { searchKuwo(fallbackQuery, limit = 2) }.getOrDefault(emptyList())
            for (hit in kuwoHits) {
                val resolved = resolveBySource(hit)
                if (resolved != null && resolved.audioUrl.startsWith("http")) {
                    val merged = enrichCoverIfNeeded(
                        track.copy(
                            audioUrl = resolved.audioUrl,
                            ext = resolved.ext,
                            isLossless = resolved.isLossless,
                            lyric = track.lyric.ifBlank { resolved.lyric },
                            hasLyric = track.lyric.isNotBlank() || resolved.lyric.isNotBlank(),
                            coverUrl = track.coverUrl.ifBlank { resolved.coverUrl },
                        ),
                    )
                    if (resolvedCache.size > 80) resolvedCache.clear()
                    resolvedCache[track.id] = TimedCache(System.currentTimeMillis(), merged)
                    return@withContext Result.success(merged)
                }
            }
        }

        Result.failure(IOException("未能获取《${track.songName}》的可用音频流，请尝试换一个音源"))
    }

    private fun resolveBySource(track: Track): Track? {
        return when {
            track.id.startsWith("kw_") || track.source == SOURCE_KUWO -> {
                val rid = track.id.removePrefix("kw_")
                resolveKuwoTrack(track, rid)
            }
            track.id.startsWith("wy_") || track.source == SOURCE_NETEASE -> {
                val sid = track.id.removePrefix("wy_")
                resolveNeteaseTrack(track, sid)
            }
            track.id.startsWith("qq_") || track.source == SOURCE_QQ -> {
                val sid = track.id.removePrefix("qq_")
                resolveQQTrack(track, sid)
            }
            track.id.startsWith("mg_") || track.source == SOURCE_MIGU -> {
                val parts = track.id.removePrefix("mg_").split("_")
                if (parts.size >= 2) resolveMiguTrack(track, parts[0], parts[1]) else null
            }
            else -> null
        }
    }

    private fun resolveKuwoTrack(track: Track, rid: String): Track? {
        var audioUrl = ""
        var lyric = track.lyric
        var cover = track.coverUrl

        // Route 1: GDStudio API (fast & reliable) — validate full-track & HQ (>=160kbps, >=1.5MB)
        for (br in listOf("999", "320", "192")) {
            val body = getText("https://music-api.gdstudio.xyz/api.php?types=url&id=$rid&source=kuwo&br=$br")
            val u = body?.let { runCatching { JSONObject(it).optString("url") }.getOrNull() }.orEmpty()
            if (u.startsWith("http") && verifyFullHqAudioUrl(u, track.durationS)) {
                audioUrl = u
                break
            }
        }

        // Route 2: Haitangw API
        if (audioUrl.isEmpty()) {
            for (lv in listOf("lossless", "exhigh", "standard")) {
                val body = getText("https://musicapi.haitangw.net/music/kw.php?id=$rid&level=$lv&type=json")
                val u = body?.let {
                    runCatching { JSONObject(it).optJSONObject("data")?.optString("url") }.getOrNull()
                }.orEmpty()
                if (u.startsWith("http") && verifyFullHqAudioUrl(u, track.durationS)) {
                    audioUrl = u
                    break
                }
            }
        }

        // Route 3: CCWU API (also returns lyrics & cover)
        if (audioUrl.isEmpty()) {
            val body = getText("http://kw.006lp.ccwu.cc:7119/api/song?id=$rid&level=lossless&stream=0")
            val data = body?.let { runCatching { JSONObject(it).optJSONObject("data") }.getOrNull() }
            val u = data?.optString("url").orEmpty()
            if (u.startsWith("http") && verifyFullHqAudioUrl(u, track.durationS)) {
                audioUrl = u
                if (lyric.isBlank()) lyric = data?.optString("lyrics").orEmpty()
                if (cover.isBlank()) cover = upgradeCoverUrl(data?.optString("pic").orEmpty())
            }
        }

        // Route 4: LX Music API
        if (audioUrl.isEmpty()) {
            val req = Request.Builder()
                .url("https://lxmusicapi.onrender.com/url/kw/$rid/flac")
                .header("User-Agent", "lx-music-request/2.6.0")
                .header("X-Request-Key", "share-v3")
                .get()
                .build()
            val body = executeText(req)
            val u = body?.let { runCatching { JSONObject(it).optString("url") }.getOrNull() }.orEmpty()
            if (u.startsWith("http") && verifyFullHqAudioUrl(u, track.durationS)) audioUrl = u
        }

        if (audioUrl.isEmpty()) return null

        // Fetch Kuwo LRC lyric if still empty
        if (lyric.isBlank()) {
            lyric = fetchKuwoLyric(rid)
        }

        val ext = guessExtFromUrl(audioUrl, track.ext)
        return track.copy(
            audioUrl = audioUrl,
            ext = ext,
            isLossless = ext in LOSSLESS_EXTS,
            lyric = lyric,
            hasLyric = lyric.isNotBlank(),
            coverUrl = upgradeCoverUrl(cover),
        )
    }

    private fun fetchKuwoLyric(rid: String): String {
        val body = getText("http://m.kuwo.cn/newh5/singles/songinfoandlrc?musicId=$rid") ?: return ""
        val lrcList = runCatching {
            JSONObject(body).optJSONObject("data")?.optJSONArray("lrclist")
        }.getOrNull() ?: return ""
        val sb = StringBuilder()
        for (i in 0 until lrcList.length()) {
            val item = lrcList.optJSONObject(i) ?: continue
            val sec = item.optString("time").toDoubleOrNull() ?: continue
            val text = item.optString("lineLyric").trim()
            if (text.isEmpty()) continue
            val m = (sec / 60).toInt()
            val s = sec % 60.0
            sb.append(String.format(Locale.US, "[%02d:%05.2f]%s\n", m, s, text))
        }
        return sb.toString().trim()
    }

    private fun resolveNeteaseTrack(track: Track, songId: String): Track? {
        var audioUrl = ""
        var lyric = track.lyric
        var cover = track.coverUrl

        // Route 1: GDStudio
        for (br in listOf("999", "320", "192")) {
            val body = getText("https://music-api.gdstudio.xyz/api.php?types=url&id=$songId&source=netease&br=$br")
            val u = body?.let { runCatching { JSONObject(it).optString("url") }.getOrNull() }.orEmpty()
            if (u.startsWith("http") && verifyFullHqAudioUrl(u, track.durationS)) {
                audioUrl = u
                break
            }
        }

        // Route 2: Haitangw
        if (audioUrl.isEmpty()) {
            for (lv in listOf("lossless", "exhigh", "standard")) {
                val body = getText("https://musicapi.haitangw.net/music/wy.php?id=$songId&level=$lv&type=json")
                val u = body?.let {
                    runCatching { JSONObject(it).optJSONObject("data")?.optString("url") }.getOrNull()
                }.orEmpty()
                if (u.startsWith("http") && verifyFullHqAudioUrl(u, track.durationS)) {
                    audioUrl = u
                    break
                }
            }
        }

        // Route 3: RRvenn
        if (audioUrl.isEmpty()) {
            val jsonBody = JSONObject()
                .put("url", songId)
                .put("level", "lossless")
                .put("type", "json")
                .toString()
                .toRequestBody(JSON_MEDIA)
            val req = Request.Builder()
                .url("https://music.rrvenn.cn/Song_V1")
                .header("User-Agent", CHROME_UA)
                .header("Referer", "https://music.rrvenn.cn/")
                .post(jsonBody)
                .build()
            val body = executeText(req)
            val data = body?.let { runCatching { JSONObject(it).optJSONObject("data") }.getOrNull() }
            val u = data?.optString("url").orEmpty()
            if (u.startsWith("http") && verifyFullHqAudioUrl(u, track.durationS)) {
                audioUrl = u
                if (lyric.isBlank()) lyric = data?.optString("lyric").orEmpty()
                if (cover.isBlank()) cover = upgradeCoverUrl(data?.optString("pic").orEmpty())
            }
        }

        if (audioUrl.isEmpty()) return null

        // Official Netease LRC lyric
        if (lyric.isBlank()) {
            val req = Request.Builder()
                .url("https://music.163.com/api/song/lyric?id=$songId&lv=1&kv=1&tv=-1")
                .header("User-Agent", CHROME_UA)
                .header("Referer", "https://music.163.com/")
                .get()
                .build()
            val body = executeText(req)
            lyric = body?.let {
                runCatching { JSONObject(it).optJSONObject("lrc")?.optString("lyric") }.getOrNull()
            }.orEmpty()
        }

        val ext = guessExtFromUrl(audioUrl, track.ext)
        return track.copy(
            audioUrl = audioUrl,
            ext = ext,
            isLossless = ext in LOSSLESS_EXTS,
            lyric = lyric,
            hasLyric = lyric.isNotBlank(),
            coverUrl = upgradeCoverUrl(cover),
        )
    }

    private fun resolveQQTrack(track: Track, songId: String): Track? {
        var audioUrl = ""
        for (br in listOf("999", "320", "192")) {
            val body = getText("https://music-api.gdstudio.xyz/api.php?types=url&id=$songId&source=tencent&br=$br")
            val u = body?.let { runCatching { JSONObject(it).optString("url") }.getOrNull() }.orEmpty()
            if (u.startsWith("http") && verifyFullHqAudioUrl(u, track.durationS)) {
                audioUrl = u
                break
            }
        }
        if (audioUrl.isEmpty()) return null

        var lyric = track.lyric
        if (lyric.isBlank()) {
            val body = getText("https://music-api.gdstudio.xyz/api.php?types=lyric&id=$songId&source=tencent")
            lyric = body?.let { runCatching { JSONObject(it).optString("lyric") }.getOrNull() }.orEmpty()
        }

        val ext = guessExtFromUrl(audioUrl, track.ext)
        return track.copy(
            audioUrl = audioUrl,
            ext = ext,
            isLossless = ext in LOSSLESS_EXTS,
            lyric = lyric,
            hasLyric = lyric.isNotBlank(),
        )
    }

    private fun resolveMiguTrack(track: Track, contentId: String, copyrightId: String): Track? {
        val listenUrl = "https://app.pd.nf.migu.cn/MIGUM3.0/v1.0/content/sub/listenSong.do" +
            "?channel=mx&copyrightId=$copyrightId&contentId=$contentId&toneFlag=HQ&resourceType=2" +
            "&userId=15548614588710179085069&netType=00"
        if (!verifyFullHqAudioUrl(listenUrl, track.durationS)) return null

        return track.copy(
            audioUrl = listenUrl,
            ext = "mp3",
            isLossless = false,
        )
    }

    // -----------------------------------------------------------------------
    // Public Playlist Parser (Netease / QQ / Migu)
    // -----------------------------------------------------------------------

    suspend fun parsePlaylist(
        input: String,
        platform: String?,
    ): Result<Triple<String, String, List<Track>>> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = input.trim()
            if (raw.isEmpty()) throw IllegalArgumentException("请输入歌单链接或歌单 ID")

            val low = raw.lowercase(Locale.US)
            val targetPlatform = when {
                !platform.isNullOrBlank() -> platform
                "163.com" in low -> SOURCE_NETEASE
                "qq.com" in low -> SOURCE_QQ
                "migu.cn" in low -> SOURCE_MIGU
                else -> SOURCE_NETEASE
            }

            val idMatch = Regex("""(?:id|playlistId|disstid)=([0-9]+)""").find(raw)
                ?: Regex("""/playlist(?:_detail)?/([0-9]+)""").find(raw)
                ?: Regex("""^([0-9]{5,})$""").find(raw)
            val playlistId = idMatch?.groupValues?.get(1)
                ?: throw IllegalArgumentException("未能从输入中识别歌单 ID，请粘贴完整链接或纯数字 ID")

            when (targetPlatform) {
                SOURCE_NETEASE -> parseNeteasePlaylist(playlistId)
                SOURCE_QQ -> parseQQPlaylist(playlistId)
                SOURCE_MIGU -> parseMiguPlaylist(playlistId)
                else -> parseNeteasePlaylist(playlistId)
            }
        }
    }

    private fun parseNeteasePlaylist(playlistId: String): Triple<String, String, List<Track>> {
        val req = Request.Builder()
            .url("https://music.163.com/api/v6/playlist/detail?id=$playlistId&n=100")
            .header("User-Agent", CHROME_UA)
            .header("Referer", "https://music.163.com/")
            .get()
            .build()
        val body = executeText(req) ?: throw IOException("无法连接网易云歌单接口")
        val pl = JSONObject(body).optJSONObject("playlist")
            ?: throw IOException("未找到该网易云歌单（请确认歌单为公开状态）")
        val name = pl.optString("name").ifBlank { "网易云歌单 $playlistId" }
        val arr = pl.optJSONArray("tracks") ?: JSONArray()
        val tracks = mutableListOf<Track>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val sid = item.optLong("id", 0L)
            if (sid <= 0L) continue
            val al = item.optJSONObject("al")
            val rawCover = al?.optString("picUrl").orEmpty()
            val durS = (item.optLong("dt", 0L) / 1000L).toInt().coerceAtLeast(0)
            tracks.add(
                Track(
                    id = "wy_$sid",
                    songName = item.optString("name").ifBlank { "未知歌曲" },
                    singers = extractNameList(item.optJSONArray("ar")).ifBlank { "未知歌手" },
                    album = al?.optString("name").orEmpty().ifBlank { "-" },
                    source = SOURCE_NETEASE,
                    sourceLabel = "网易云音乐",
                    sourceBadge = "网易",
                    ext = "mp3",
                    duration = formatSec(durS),
                    durationS = durS,
                    hasLyric = true,
                    coverUrl = upgradeCoverUrl(rawCover),
                    rawCoverUrl = rawCover,
                ),
            )
        }
        if (tracks.isEmpty()) throw IOException("歌单曲目为空或未公开")
        return Triple("网易云音乐", name, tracks)
    }

    private fun parseQQPlaylist(playlistId: String): Triple<String, String, List<Track>> {
        val req = Request.Builder()
            .url("https://c.y.qq.com/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg?type=1&json=1&utf8=1&onlysong=0&disstid=$playlistId&format=json")
            .header("User-Agent", CHROME_UA)
            .header("Referer", "https://y.qq.com/")
            .get()
            .build()
        val body = executeText(req) ?: throw IOException("无法连接 QQ 音乐歌单接口")
        val cd = JSONObject(body).optJSONArray("cdlist")?.optJSONObject(0)
            ?: throw IOException("未找到该 QQ 音乐歌单（请确认歌单为公开状态）")
        val name = decodeHtml(cd.optString("dissname").ifBlank { "QQ音乐歌单 $playlistId" })
        val arr = cd.optJSONArray("songlist") ?: JSONArray()
        val tracks = mutableListOf<Track>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val mid = item.optString("songmid").ifBlank { item.optString("mid") }.trim()
            if (mid.isEmpty()) continue
            val albumMid = item.optString("albummid").trim()
            val cover = if (albumMid.isNotEmpty()) {
                "https://y.gtimg.cn/music/photo_new/T002R800x800M000${albumMid}.jpg"
            } else {
                ""
            }
            val durS = item.optInt("interval", 0).coerceAtLeast(0)
            tracks.add(
                Track(
                    id = "qq_$mid",
                    songName = decodeHtml(item.optString("songname").ifBlank { "未知歌曲" }),
                    singers = extractNameList(item.optJSONArray("singer")).ifBlank { "未知歌手" },
                    album = decodeHtml(item.optString("albumname").ifBlank { "-" }),
                    source = SOURCE_QQ,
                    sourceLabel = "QQ音乐",
                    sourceBadge = "QQ",
                    ext = "mp3",
                    duration = formatSec(durS),
                    durationS = durS,
                    hasLyric = true,
                    coverUrl = cover,
                    rawCoverUrl = cover,
                ),
            )
        }
        if (tracks.isEmpty()) throw IOException("QQ 音乐歌单曲目为空或未公开")
        return Triple("QQ音乐", name, tracks)
    }

    private fun parseMiguPlaylist(playlistId: String): Triple<String, String, List<Track>> {
        val req = Request.Builder()
            .url("https://app.c.nf.migu.cn/MIGUM3.0/resource/playlist/song/v2.0?pageNo=1&pageSize=80&playlistId=$playlistId")
            .header("User-Agent", CHROME_UA)
            .header("Referer", "https://h5.nf.migu.cn/")
            .get()
            .build()
        val body = executeText(req) ?: throw IOException("无法连接咪咕音乐歌单接口")
        val arr = JSONObject(body).optJSONObject("data")?.optJSONArray("songList")
            ?: throw IOException("未找到该咪咕音乐歌单")
        val tracks = mutableListOf<Track>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val contentId = item.optString("contentId").trim()
            val copyrightId = item.optString("copyrightId").trim()
            if (contentId.isEmpty() || copyrightId.isEmpty()) continue
            tracks.add(
                Track(
                    id = "mg_${contentId}_$copyrightId",
                    songName = item.optString("songName").ifBlank { item.optString("name") }.ifBlank { "未知歌曲" },
                    singers = extractNameList(item.optJSONArray("singerList")).ifBlank { "未知歌手" },
                    album = item.optString("album").ifBlank { "-" },
                    source = SOURCE_MIGU,
                    sourceLabel = "咪咕音乐",
                    sourceBadge = "咪咕",
                    ext = "mp3",
                    duration = "--:--",
                    hasLyric = true,
                ),
            )
        }
        if (tracks.isEmpty()) throw IOException("咪咕歌单曲目为空")
        return Triple("咪咕音乐", "咪咕导入歌单", tracks)
    }

    // -----------------------------------------------------------------------
    // Offline Local Download (Audio + LRC)
    // -----------------------------------------------------------------------

    suspend fun downloadTrack(context: Context, track: Track): Result<Track> = withContext(Dispatchers.IO) {
        val resolved = resolvePlayableTrack(track).getOrElse { return@withContext Result.failure(it) }
        if (resolved.localPath.isNotBlank() && File(resolved.localPath).exists()) {
            return@withContext Result.success(resolved)
        }
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir, "MusicDL")
        if (!dir.exists()) dir.mkdirs()

        val safeName = "${resolved.singers} - ${resolved.songName}"
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .take(80)
        val ext = resolved.ext.ifBlank { "mp3" }.lowercase(Locale.US)
        val outFile = File(dir, "$safeName.$ext")

        runCatching {
            val req = Request.Builder()
                .url(resolved.audioUrl)
                .header("User-Agent", CHROME_UA)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("下载失败: HTTP ${resp.code}")
                val body = resp.body ?: throw IOException("下载失败: 空内容")
                outFile.outputStream().use { out -> body.byteStream().copyTo(out) }
            }
            if (resolved.lyric.isNotBlank()) {
                File(dir, "$safeName.lrc").writeText(resolved.lyric, Charsets.UTF_8)
            }
            resolved.copy(localPath = outFile.absolutePath)
        }
    }

    // -----------------------------------------------------------------------
    // HD Cover Upgrade + Apple Music 1200x1200 Fallback
    // -----------------------------------------------------------------------

    private fun enrichCoverIfNeeded(track: Track): Track {
        val current = upgradeCoverUrl(track.coverUrl.ifBlank { track.rawCoverUrl })
        if (current.startsWith("http") && !current.contains("/120/") && !current.contains("130y130")) {
            return track.copy(coverUrl = current)
        }
        val itunes = fetchItunesHdCover(track.songName, track.singers)
        return if (itunes.isNotBlank()) track.copy(coverUrl = itunes) else track.copy(coverUrl = current)
    }

    private fun fetchItunesHdCover(songName: String, singers: String): String {
        val rawKey = "$songName $singers".trim().lowercase(Locale.US)
        if (rawKey.isEmpty()) return ""
        val nowMs = System.currentTimeMillis()
        itunesCoverCache[rawKey]?.takeIf { nowMs - it.timestampMs < 1_800_000L }?.let { return it.value }
        val term = URLEncoder.encode("$songName $singers".trim(), "UTF-8")
        val body = getText("https://itunes.apple.com/search?term=$term&entity=song&limit=1&country=hk") ?: return ""
        val art = runCatching {
            JSONObject(body).optJSONArray("results")?.optJSONObject(0)?.optString("artworkUrl100")
        }.getOrNull().orEmpty()
        val hd = if (art.startsWith("http")) art.replace(Regex("""\d+x\d+bb"""), "1200x1200bb") else ""
        if (itunesCoverCache.size > 120) itunesCoverCache.clear()
        itunesCoverCache[rawKey] = TimedCache(nowMs, hd)
        return hd
    }

    fun upgradeCoverUrl(rawUrl: String): String {
        val u = rawUrl.trim()
        if (!u.startsWith("http")) return ""
        return when {
            "music.126.net" in u -> "${u.substringBefore("?")}?param=1000y1000"
            "kuwo.cn" in u -> u
                .replace(Regex("""/(70|100|120|150|200|240|300|320|324)/"""), "/1000/")
                .replace(Regex("""_(70|100|120|150|200|240|300|320|324)\.(jpg|jpeg|png)""", RegexOption.IGNORE_CASE), "_1000.$2")
            "gtimg.cn" in u || "qq.com" in u -> u.replace(Regex("""T002R\d+x\d+"""), "T002R800x800")
            "kugou.com" in u -> u.replace("{size}", "1080").replace(Regex("""/(100|150|200|240)/"""), "/1080/")
            "migu.cn" in u -> u.substringBefore("?").replace(Regex("""/(s|m)/"""), "/l/")
            else -> u
        }
    }

    // -----------------------------------------------------------------------
    // Cross-Source Fallback Lyric Fetch & Automatic Time Alignment
    // -----------------------------------------------------------------------

    fun hasSyncedLrc(lrc: String): Boolean =
        lrc.isNotBlank() && parseLrc(lrc).size >= 3

    /**
     * Async non-blocking cross-source lyric hydration: searches Netease & Kuwo in parallel,
     * caches the aligned LRC, and updates the resolvedTrack cache.
     */
    suspend fun fetchAlignedFallbackLyricAsync(
        track: Track,
        durationOverrideS: Int = 0,
    ): String = withContext(Dispatchers.IO) {
        if (hasSyncedLrc(track.lyric)) return@withContext track.lyric
        val targetDurationS = if (durationOverrideS > 0) durationOverrideS else track.durationS
        val cleanName = track.songName.replace(Regex("""\s*[\(（\[【].*?[\)）\]】]\s*"""), " ").trim()
        val query = "$cleanName ${track.singers}".trim().ifBlank { track.songName.trim() }
        if (query.isEmpty()) return@withContext ""

        val cacheKey = "${query.lowercase(Locale.US)}|$targetDurationS"
        val nowMs = System.currentTimeMillis()
        lyricCache[cacheKey]?.takeIf { nowMs - it.timestampMs < 1_800_000L }?.let { cached ->
            return@withContext cached.value
        }

        data class Candidate(val source: String, val rawId: String, val durationS: Int, val score: Int)
        val candidates = mutableListOf<Candidate>()

        val (neteaseHits, kuwoHits) = coroutineScope {
            val wyDef = async { runCatching { searchNetease(query, limit = 5) }.getOrDefault(emptyList()) }
            val kwDef = async { runCatching { searchKuwo(query, limit = 5) }.getOrDefault(emptyList()) }
            wyDef.await() to kwDef.await()
        }

        for (h in neteaseHits) {
            val durDiff = if (targetDurationS > 0 && h.durationS > 0) kotlin.math.abs(h.durationS - targetDurationS) else 5
            val titleBonus = if (h.songName.contains(cleanName, ignoreCase = true)) 100 else 0
            candidates.add(Candidate(SOURCE_NETEASE, h.id.removePrefix("wy_"), h.durationS, titleBonus - durDiff * 3))
        }
        for (h in kuwoHits) {
            val durDiff = if (targetDurationS > 0 && h.durationS > 0) kotlin.math.abs(h.durationS - targetDurationS) else 5
            val titleBonus = if (h.songName.contains(cleanName, ignoreCase = true)) 100 else 0
            candidates.add(Candidate(SOURCE_KUWO, h.id.removePrefix("kw_"), h.durationS, titleBonus - durDiff * 3))
        }

        for (cand in candidates.sortedByDescending { it.score }.take(4)) {
            val rawLrc = when (cand.source) {
                SOURCE_NETEASE -> fetchNeteaseLyric(cand.rawId)
                SOURCE_KUWO -> fetchKuwoLyric(cand.rawId)
                else -> ""
            }
            if (hasSyncedLrc(rawLrc)) {
                val aligned = alignLrcToDuration(rawLrc, cand.durationS, targetDurationS)
                if (lyricCache.size > 120) lyricCache.clear()
                lyricCache[cacheKey] = TimedCache(System.currentTimeMillis(), aligned)
                resolvedCache[track.id]?.let { old ->
                    resolvedCache[track.id] = old.copy(value = old.value.copy(lyric = aligned, hasLyric = true))
                }
                return@withContext aligned
            }
        }
        ""
    }

    private fun fetchNeteaseLyric(songId: String): String {
        val req = Request.Builder()
            .url("https://music.163.com/api/song/lyric?id=$songId&lv=1&kv=1&tv=-1")
            .header("User-Agent", CHROME_UA)
            .header("Referer", "https://music.163.com/")
            .get()
            .build()
        val body = executeText(req) ?: return ""
        return runCatching {
            JSONObject(body).optJSONObject("lrc")?.optString("lyric")
        }.getOrNull().orEmpty()
    }

    /**
     * Automatically shifts LRC timestamps to align intro/duration differences between
     * cross-source masters when duration delta is within 1..20 seconds.
     */
    private fun alignLrcToDuration(lrc: String, sourceDurationS: Int, targetDurationS: Int): String {
        val parsed = parseLrc(lrc)
        if (parsed.isEmpty()) return lrc
        if (targetDurationS <= 0 || sourceDurationS <= 0) return lrc

        val diffSec = targetDurationS - sourceDurationS
        if (kotlin.math.abs(diffSec) < 2 || kotlin.math.abs(diffSec) > 20) return lrc

        // Shift timestamps by half-to-full delta clamped safely within [0, targetDurationS - 1]
        val offsetMs = (diffSec * 1000L)
        val maxMs = (targetDurationS * 1000L - 1000L).coerceAtLeast(1000L)
        val sb = StringBuilder()
        for (line in parsed) {
            val alignedMs = (line.timeMs + offsetMs).coerceIn(0L, maxMs)
            val m = alignedMs / 60000L
            val s = (alignedMs % 60000L) / 1000.0
            sb.append(String.format(Locale.US, "[%02d:%05.2f]%s\n", m, s, line.text))
        }
        return sb.toString().trim()
    }

    // -----------------------------------------------------------------------
    // Full-Track & High-Quality Verification + Priority Scoring
    // -----------------------------------------------------------------------

    fun isCandidateFullTrack(track: Track): Boolean {
        if (CLIP_TITLE_REGEX.containsMatchIn(track.songName)) return false
        if (track.durationS in 1 until MIN_FULL_TRACK_SECONDS) return false
        return true
    }

    fun trackQualityScore(track: Track): Int {
        var score = 0
        if (track.isLossless) score += 1000
        if (track.durationS >= 150) score += 120
        else if (track.durationS >= MIN_FULL_TRACK_SECONDS) score += 60
        if (track.hasLyric) score += 40
        if (!NON_STUDIO_REGEX.containsMatchIn(track.songName)) score += 30
        return score
    }

    /**
     * Probes total byte length via a lightweight 1-byte Range request to reject
     * VIP 30s/60s preview clips (<1.5MB) and low-bitrate (<160kbps) streams.
     */
    private fun verifyFullHqAudioUrl(url: String, durationS: Int): Boolean {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", CHROME_UA)
            .header("Range", "bytes=0-1")
            .get()
            .build()
        return runCatching {
            probeClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use false
                val ctype = resp.header("Content-Type").orEmpty().lowercase(Locale.US)
                if (ctype.startsWith("text/") || ctype.contains("json") || ctype.contains("html")) {
                    return@use false
                }
                val totalBytes = parseTotalBytes(resp.header("Content-Range"), resp.header("Content-Length"))
                if (totalBytes > 0L) {
                    if (totalBytes < MIN_FULL_TRACK_BYTES) return@use false
                    if (durationS >= MIN_FULL_TRACK_SECONDS) {
                        val kbps = (totalBytes * 8L) / (durationS.toLong() * 1000L)
                        if (kbps < MIN_HQ_BITRATE_KBPS) return@use false
                    }
                }
                true
            }
        }.getOrDefault(false)
    }

    private fun parseTotalBytes(contentRange: String?, contentLength: String?): Long {
        if (!contentRange.isNullOrBlank() && "/" in contentRange) {
            val total = contentRange.substringAfterLast("/").trim().toLongOrNull()
            if (total != null && total > 0L) return total
        }
        val len = contentLength?.trim()?.toLongOrNull() ?: 0L
        return if (len > 1024L) len else 0L
    }

    // -----------------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------------

    private fun getText(url: String): String? {
        val req = Request.Builder().url(url).header("User-Agent", CHROME_UA).get().build()
        return executeText(req)
    }

    private fun executeText(request: Request): String? = runCatching {
        client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) null else resp.body?.string()
        }
    }.getOrNull()

    private fun extractNameList(arr: JSONArray?): String {
        if (arr == null) return ""
        val names = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val n = arr.optJSONObject(i)?.optString("name")?.trim().orEmpty()
            if (n.isNotEmpty()) names.add(n)
        }
        return names.joinToString(", ")
    }

    private fun decodeHtml(text: String): String = text
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&nbsp;", " ")
        .trim()

    private fun guessExtFromUrl(url: String, fallback: String): String {
        val clean = url.substringBefore("?").lowercase(Locale.US)
        return when {
            clean.endsWith(".flac") -> "flac"
            clean.endsWith(".m4a") -> "m4a"
            clean.endsWith(".wav") -> "wav"
            clean.endsWith(".ogg") -> "ogg"
            clean.endsWith(".aac") -> "aac"
            clean.endsWith(".mp3") -> "mp3"
            else -> fallback.ifBlank { "mp3" }
        }
    }

    private fun formatSec(sec: Int): String {
        if (sec <= 0) return "--:--"
        val m = sec / 60
        val s = sec % 60
        return String.format(Locale.US, "%02d:%02d", m, s)
    }

    companion object {
        const val SOURCE_KUWO = "KuwoMusicClient"
        const val SOURCE_NETEASE = "NeteaseMusicClient"
        const val SOURCE_QQ = "QQMusicClient"
        const val SOURCE_MIGU = "MiguMusicClient"

        val ALL_SOURCES = listOf(
            MusicSourceMeta(SOURCE_KUWO, "酷我音乐", "酷我"),
            MusicSourceMeta(SOURCE_NETEASE, "网易云音乐", "网易"),
            MusicSourceMeta(SOURCE_QQ, "QQ音乐", "QQ"),
            MusicSourceMeta(SOURCE_MIGU, "咪咕音乐", "咪咕"),
        )

        val DEFAULT_SOURCES = listOf(SOURCE_KUWO, SOURCE_NETEASE, SOURCE_QQ, SOURCE_MIGU)

        private const val MIN_FULL_TRACK_SECONDS = 75
        private const val MIN_FULL_TRACK_BYTES = 1_500_000L
        private const val MIN_HQ_BITRATE_KBPS = 160L
        private val CLIP_TITLE_REGEX = Regex(
            """(片段|试听|铃声|彩铃|高潮版|剪辑|预览|30秒|60秒|preview|snippet|ringtone|\bclip\b)""",
            RegexOption.IGNORE_CASE,
        )
        private val NON_STUDIO_REGEX = Regex(
            """(dj版|dj\b|伴奏|纯音乐|翻唱|live|现场版|加速版|变速|降调|0\.8x|1\.2x|remix)""",
            RegexOption.IGNORE_CASE,
        )
        private val LOSSLESS_EXTS = setOf("flac", "wav", "alac", "ape")
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private const val CHROME_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectionPool(ConnectionPool(12, 5, TimeUnit.MINUTES))
            .dispatcher(
                Dispatcher().apply {
                    maxRequests = 48
                    maxRequestsPerHost = 12
                },
            )
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}
