package com.musicdl.studio.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Visual skins, kept in sync with the desktop client's theme ids
 * (`dark` / `light` / `ocean` / `aesthetic`).
 */
enum class AppSkin(
    val id: String,
    val shortLabel: String,
    val fullLabel: String,
    val subtitle: String,
) {
    DARK("dark", "黑夜", "黑夜模式", "深空暗黑 · 沉静沉浸"),
    LIGHT("light", "白天", "白天模式", "浅色陶瓷 · 清爽通透"),
    OCEAN("ocean", "海浪", "海浪风格", "深海蔚蓝 · 轻柔波纹"),
    AESTHETIC("aesthetic", "唯美", "唯美风格", "樱粉晚霞 · 梦幻流光");

    companion object {
        fun fromId(id: String?): AppSkin {
            val key = id?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == key } ?: DARK
        }
    }
}

enum class PlayMode(val label: String) {
    LOOP("列表循环"),
    SINGLE("单曲循环"),
    SHUFFLE("随机播放");

    fun next(): PlayMode = when (this) {
        LOOP -> SINGLE
        SINGLE -> SHUFFLE
        SHUFFLE -> LOOP
    }
}

/**
 * A single playable track. JSON keys use the desktop client's snake_case
 * schema so favorites / collections sync cleanly between desktop and Android.
 */
data class Track(
    val id: String = "",
    val songName: String = "",
    val singers: String = "",
    val album: String = "",
    val source: String = "",
    val sourceLabel: String = "",
    val sourceBadge: String = "",
    val ext: String = "mp3",
    val isLossless: Boolean = false,
    val duration: String = "--:--",
    val durationS: Int = 0,
    val hasLyric: Boolean = false,
    val lyric: String = "",
    val coverUrl: String = "",
    val rawCoverUrl: String = "",
    val audioUrl: String = "",
    val localPath: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("song_name", songName)
        .put("singers", singers)
        .put("album", album)
        .put("source", source)
        .put("source_label", sourceLabel)
        .put("source_badge", sourceBadge)
        .put("ext", ext)
        .put("is_lossless", isLossless)
        .put("duration", duration)
        .put("duration_s", durationS)
        .put("has_lyric", hasLyric)
        .put("lyric", lyric)
        .put("cover_url", coverUrl)
        .put("raw_cover_url", rawCoverUrl)
        .put("audio_url", audioUrl)
        .put("local_path", localPath)

    companion object {
        fun fromJson(obj: JSONObject): Track {
            val ext = obj.stringOrFirst("ext", "extension", fallback = "mp3")
                .lowercase()
                .removePrefix(".")
                .ifBlank { "mp3" }
            val lyric = obj.stringOr("lyric")
            val durationS = obj.intOrFirst("duration_s", "durationS", fallback = 0).coerceAtLeast(0)
            val duration = obj.stringOrFirst("duration", fallback = "")
                .ifBlank { formatDurationSeconds(durationS) }
            val hasLyric = if (obj.has("has_lyric") && !obj.isNull("has_lyric")) {
                obj.optBoolean("has_lyric", false)
            } else {
                lyric.isNotBlank()
            }
            val isLossless = if (obj.has("is_lossless") && !obj.isNull("is_lossless")) {
                obj.optBoolean("is_lossless", false)
            } else {
                ext in LOSSLESS_EXTENSIONS
            }
            return Track(
                id = obj.stringOrFirst("id", "track_id"),
                songName = obj.stringOrFirst("song_name", "songName", "name"),
                singers = obj.stringOrFirst("singers", "singer", "artist"),
                album = obj.stringOrFirst("album", "album_name", fallback = "-").ifBlank { "-" },
                source = obj.stringOr("source"),
                sourceLabel = obj.stringOrFirst("source_label", "sourceLabel"),
                sourceBadge = obj.stringOrFirst("source_badge", "sourceBadge"),
                ext = ext,
                isLossless = isLossless,
                duration = duration,
                durationS = durationS,
                hasLyric = hasLyric,
                lyric = lyric,
                coverUrl = obj.stringOrFirst("cover_url", "coverUrl"),
                rawCoverUrl = obj.stringOrFirst("raw_cover_url", "rawCoverUrl"),
                audioUrl = obj.stringOrFirst("audio_url", "audioUrl"),
                localPath = obj.stringOrFirst("local_path", "localPath"),
            )
        }

        private val LOSSLESS_EXTENSIONS = setOf("flac", "wav", "ape", "alac", "aiff", "dsf")

        private fun formatDurationSeconds(seconds: Int): String {
            if (seconds <= 0) return "--:--"
            val h = seconds / 3600
            val m = (seconds % 3600) / 60
            val s = seconds % 60
            return if (h > 0) {
                String.format(Locale.US, "%d:%02d:%02d", h, m, s)
            } else {
                String.format(Locale.US, "%02d:%02d", m, s)
            }
        }
    }
}

data class MusicCollection(
    val id: String = "",
    val name: String = "",
    val sourcePlatform: String = "",
    val sourceUrl: String = "",
    val tracks: List<Track> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("source_platform", sourcePlatform)
        .put("source_url", sourceUrl)
        .put("tracks", JSONArray().apply { tracks.forEach { put(it.toJson()) } })

    companion object {
        fun fromJson(obj: JSONObject): MusicCollection {
            val tracks = mutableListOf<Track>()
            obj.optJSONArray("tracks")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { tracks.add(Track.fromJson(it)) }
                }
            }
            return MusicCollection(
                id = obj.stringOrFirst("id", "collection_id"),
                name = obj.stringOrFirst("name", fallback = "未命名收藏夹").ifBlank { "未命名收藏夹" },
                sourcePlatform = obj.stringOrFirst("source_platform", "sourcePlatform"),
                sourceUrl = obj.stringOrFirst("source_url", "sourceUrl"),
                tracks = tracks,
            )
        }
    }
}

data class LyricLine(
    val timeMs: Long,
    val text: String,
)

private val LRC_TIMESTAMP_REGEX = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
private val LRC_OFFSET_REGEX = Regex("""^\[offset:\s*([+-]?\d+)]$""", RegexOption.IGNORE_CASE)

/**
 * Parses standard LRC text into time-sorted lines.
 * Supports `[mm:ss]`, `[mm:ss.xx]`, `[mm:ss.xxx]`, multiple timestamps per line
 * and the `[offset:±ms]` header tag.
 */
fun parseLrc(lrc: String): List<LyricLine> {
    if (lrc.isBlank()) return emptyList()

    val rawLines = lrc.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toList()

    var offsetMs = 0L
    for (line in rawLines) {
        val offsetMatch = LRC_OFFSET_REGEX.matchEntire(line)
        if (offsetMatch != null) {
            offsetMs = offsetMatch.groupValues[1].toLongOrNull() ?: 0L
        }
    }

    val parsed = mutableListOf<LyricLine>()
    for (line in rawLines) {
        if (LRC_OFFSET_REGEX.matches(line)) continue
        val matches = LRC_TIMESTAMP_REGEX.findAll(line).toList()
        if (matches.isEmpty()) continue

        val text = line.substring(matches.last().range.last + 1).trim()
        if (text.isEmpty()) continue

        for (match in matches) {
            val minutes = match.groupValues[1].toLongOrNull() ?: 0L
            val seconds = match.groupValues[2].toLongOrNull() ?: 0L
            val fraction = match.groupValues[3]
            val millis = when (fraction.length) {
                0 -> 0L
                1 -> (fraction.toLongOrNull() ?: 0L) * 100L
                2 -> (fraction.toLongOrNull() ?: 0L) * 10L
                else -> fraction.take(3).toLongOrNull() ?: 0L
            }
            val timeMs = (minutes * 60_000L + seconds * 1_000L + millis + offsetMs).coerceAtLeast(0L)
            parsed.add(LyricLine(timeMs, text))
        }
    }
    return parsed.sortedBy { it.timeMs }
}

data class CloudSyncConfig(
    val appsScriptUrl: String = "",
    val secretToken: String = "",
    val lastSyncAt: Long = 0L,
    val lastSyncSummary: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("apps_script_url", appsScriptUrl)
        .put("secret_token", secretToken)
        .put("last_sync_at", lastSyncAt)
        .put("last_sync_summary", lastSyncSummary)

    companion object {
        fun fromJson(obj: JSONObject): CloudSyncConfig = CloudSyncConfig(
            appsScriptUrl = obj.stringOrFirst("apps_script_url", "appsScriptUrl"),
            secretToken = obj.stringOrFirst("secret_token", "secretToken"),
            lastSyncAt = obj.longOrFirst("last_sync_at", "lastSyncAt", fallback = 0L),
            lastSyncSummary = obj.stringOrFirst("last_sync_summary", "lastSyncSummary"),
        )
    }
}

// ---------------------------------------------------------------------------
// JSON helpers (Android's org.json treats JSONObject.NULL awkwardly in optString)
// ---------------------------------------------------------------------------

internal fun JSONObject.stringOr(key: String, fallback: String = ""): String =
    if (has(key) && !isNull(key)) optString(key, fallback) else fallback

internal fun JSONObject.stringOrFirst(vararg keys: String, fallback: String = ""): String {
    for (key in keys) {
        if (has(key) && !isNull(key)) return optString(key, fallback)
    }
    return fallback
}

internal fun JSONObject.intOrFirst(vararg keys: String, fallback: Int = 0): Int {
    for (key in keys) {
        if (has(key) && !isNull(key)) {
            return when (val value = opt(key)) {
                is Number -> value.toInt()
                is String -> value.toIntOrNull() ?: fallback
                else -> fallback
            }
        }
    }
    return fallback
}

internal fun JSONObject.longOrFirst(vararg keys: String, fallback: Long = 0L): Long {
    for (key in keys) {
        if (has(key) && !isNull(key)) {
            return when (val value = opt(key)) {
                is Number -> value.toLong()
                is String -> value.toLongOrNull() ?: fallback
                else -> fallback
            }
        }
    }
    return fallback
}
