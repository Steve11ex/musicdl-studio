package com.musicdl.studio.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Device-local persistence backed by SharedPreferences.
 * The sync payload mirrors the desktop client's `data/user_state.json` export
 * format (snake_case keys, version 1) for Google Drive interoperability.
 */
class LocalStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    var enabledSources: List<String>
        get() = synchronized(lock) {
            val raw = prefs.getString(KEY_SOURCES, null) ?: return StandaloneMusicEngine.DEFAULT_SOURCES
            val list = raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            list.ifEmpty { StandaloneMusicEngine.DEFAULT_SOURCES }
        }
        set(value) {
            val clean = value.ifEmpty { StandaloneMusicEngine.DEFAULT_SOURCES }
            synchronized(lock) {
                prefs.edit().putString(KEY_SOURCES, clean.joinToString(",")).apply()
            }
        }

    var downloads: List<Track>
        get() = synchronized(lock) {
            readTracks(KEY_DOWNLOADS).filter { it.localPath.isNotBlank() && java.io.File(it.localPath).exists() }
        }
        set(value) {
            synchronized(lock) { writeTracks(KEY_DOWNLOADS, value) }
        }

    fun addDownload(track: Track) {
        synchronized(lock) {
            val current = readTracks(KEY_DOWNLOADS).filterNot { it.id == track.id }
            writeTracks(KEY_DOWNLOADS, listOf(track) + current)
        }
    }

    fun removeDownload(trackId: String) {
        synchronized(lock) {
            val current = readTracks(KEY_DOWNLOADS)
            current.filter { it.id == trackId }.forEach { t ->
                if (t.localPath.isNotBlank()) runCatching { java.io.File(t.localPath).delete() }
            }
            writeTracks(KEY_DOWNLOADS, current.filterNot { it.id == trackId })
        }
    }

    var skin: AppSkin
        get() = AppSkin.fromId(prefs.getString(KEY_SKIN, AppSkin.DARK.id))
        set(value) {
            prefs.edit().putString(KEY_SKIN, value.id).apply()
        }

    var favorites: List<Track>
        get() = synchronized(lock) { readTracks(KEY_FAVORITES) }
        set(value) {
            synchronized(lock) { writeTracks(KEY_FAVORITES, value) }
        }

    var collections: List<MusicCollection>
        get() = synchronized(lock) { readCollections(KEY_COLLECTIONS) }
        set(value) {
            synchronized(lock) { writeCollections(KEY_COLLECTIONS, value) }
        }

    var history: List<Track>
        get() = synchronized(lock) { readTracks(KEY_HISTORY) }
        set(value) {
            synchronized(lock) { writeTracks(KEY_HISTORY, value.take(MAX_HISTORY)) }
        }

    var cloudSync: CloudSyncConfig
        get() = synchronized(lock) {
            val raw = prefs.getString(KEY_CLOUD_SYNC, null)
            if (raw == null) {
                CloudSyncConfig()
            } else {
                runCatching { CloudSyncConfig.fromJson(JSONObject(raw)) }.getOrDefault(CloudSyncConfig())
            }
        }
        set(value) {
            synchronized(lock) {
                prefs.edit().putString(KEY_CLOUD_SYNC, value.toJson().toString()).apply()
            }
        }

    // -----------------------------------------------------------------------
    // Favorites
    // -----------------------------------------------------------------------

    fun isFavorite(trackId: String): Boolean =
        favorites.any { it.id == trackId }

    /** Adds or removes [track] from favorites. Returns true when it is now liked. */
    fun toggleFavorite(track: Track): Boolean = synchronized(lock) {
        val current = readTracks(KEY_FAVORITES)
        val existing = current.any { it.id == track.id }
        val updated = if (existing) {
            current.filterNot { it.id == track.id }
        } else {
            listOf(track) + current
        }
        writeTracks(KEY_FAVORITES, updated)
        !existing
    }

    fun addFavorite(track: Track) {
        synchronized(lock) {
            val current = readTracks(KEY_FAVORITES)
            if (current.none { it.id == track.id }) {
                writeTracks(KEY_FAVORITES, listOf(track) + current)
            }
        }
    }

    fun removeFavorite(trackId: String) {
        synchronized(lock) {
            val current = readTracks(KEY_FAVORITES)
            val updated = current.filterNot { it.id == trackId }
            if (updated.size != current.size) writeTracks(KEY_FAVORITES, updated)
        }
    }

    // -----------------------------------------------------------------------
    // Collections
    // -----------------------------------------------------------------------

    fun createCollection(
        name: String,
        sourcePlatform: String = "",
        sourceUrl: String = "",
        tracks: List<Track> = emptyList(),
    ): MusicCollection {
        val collection = MusicCollection(
            id = "col_" + UUID.randomUUID().toString().replace("-", "").take(10),
            name = name.trim().ifBlank { "未命名收藏夹" },
            sourcePlatform = sourcePlatform.trim(),
            sourceUrl = sourceUrl.trim(),
            tracks = tracks,
        )
        synchronized(lock) {
            writeCollections(KEY_COLLECTIONS, listOf(collection) + readCollections(KEY_COLLECTIONS))
        }
        return collection
    }

    fun addCollection(collection: MusicCollection) {
        synchronized(lock) {
            val current = readCollections(KEY_COLLECTIONS)
            writeCollections(KEY_COLLECTIONS, listOf(collection) + current.filterNot { it.id == collection.id })
        }
    }

    fun renameCollection(collectionId: String, newName: String): Boolean = synchronized(lock) {
        val current = readCollections(KEY_COLLECTIONS)
        val trimmed = newName.trim()
        var changed = false
        val updated = current.map { col ->
            if (col.id == collectionId && trimmed.isNotEmpty()) {
                changed = true
                col.copy(name = trimmed)
            } else {
                col
            }
        }
        if (changed) writeCollections(KEY_COLLECTIONS, updated)
        changed
    }

    fun deleteCollection(collectionId: String): Boolean = synchronized(lock) {
        val current = readCollections(KEY_COLLECTIONS)
        val updated = current.filterNot { it.id == collectionId }
        if (updated.size != current.size) {
            writeCollections(KEY_COLLECTIONS, updated)
            true
        } else {
            false
        }
    }

    fun addTrackToCollection(collectionId: String, track: Track): Boolean = synchronized(lock) {
        val current = readCollections(KEY_COLLECTIONS)
        var changed = false
        val updated = current.map { col ->
            if (col.id == collectionId && col.tracks.none { it.id == track.id }) {
                changed = true
                col.copy(tracks = listOf(track) + col.tracks)
            } else {
                col
            }
        }
        if (changed) writeCollections(KEY_COLLECTIONS, updated)
        changed
    }

    fun removeTrackFromCollection(collectionId: String, trackId: String): Boolean = synchronized(lock) {
        val current = readCollections(KEY_COLLECTIONS)
        var changed = false
        val updated = current.map { col ->
            if (col.id == collectionId && col.tracks.any { it.id == trackId }) {
                changed = true
                col.copy(tracks = col.tracks.filterNot { it.id == trackId })
            } else {
                col
            }
        }
        if (changed) writeCollections(KEY_COLLECTIONS, updated)
        changed
    }

    // -----------------------------------------------------------------------
    // History (most recent first, capped at 100)
    // -----------------------------------------------------------------------

    fun addHistory(track: Track) {
        synchronized(lock) {
            val current = readTracks(KEY_HISTORY).filterNot { it.id == track.id }
            writeTracks(KEY_HISTORY, (listOf(track) + current).take(MAX_HISTORY))
        }
    }

    fun clearHistory() {
        synchronized(lock) { writeTracks(KEY_HISTORY, emptyList()) }
    }

    // -----------------------------------------------------------------------
    // Desktop-compatible cloud sync payload
    // -----------------------------------------------------------------------

    /**
     * Builds `{"version": 1, "exported_at": <seconds>, "favorites": [...], "collections": [...]}`
     * identical to the desktop client's export used by `backend/cloud_sync.py`.
     */
    fun exportSyncPayload(): JSONObject = synchronized(lock) {
        val favs = readTracks(KEY_FAVORITES)
        val cols = readCollections(KEY_COLLECTIONS)
        JSONObject()
            .put("version", SYNC_PAYLOAD_VERSION)
            .put("exported_at", System.currentTimeMillis() / 1000L)
            .put("favorites", tracksToJsonArray(favs))
            .put("collections", collectionsToJsonArray(cols))
    }

    /**
     * Imports a desktop/cloud sync payload.
     * With [overwrite] the local favorites and collections are replaced;
     * otherwise they are merged by id (collections also match by name), exactly
     * like the desktop `LocalStorage.import_sync_payload`.
     *
     * @return Pair(favoritesCount, collectionsCount) after import.
     */
    fun importSyncPayload(payload: JSONObject, overwrite: Boolean): Pair<Int, Int> = synchronized(lock) {
        val incomingFavs = parseTracksArray(payload.optJSONArray("favorites"))
        val incomingCols = parseCollectionsArray(payload.optJSONArray("collections"))

        if (overwrite) {
            writeTracks(KEY_FAVORITES, incomingFavs)
            writeCollections(KEY_COLLECTIONS, incomingCols)
            incomingFavs.size to incomingCols.size
        } else {
            // Merge favorites by id: keep existing, append unseen.
            val favs = readTracks(KEY_FAVORITES).toMutableList()
            val seenFavIds = favs.map { it.id }.toMutableSet()
            for (track in incomingFavs) {
                if (track.id in seenFavIds) continue
                favs.add(track)
                seenFavIds.add(track.id)
            }

            // Merge collections by id (falling back to name), merging tracks by id.
            val cols = readCollections(KEY_COLLECTIONS).toMutableList()
            for (incoming in incomingCols) {
                var targetIndex = -1
                if (incoming.id.isNotEmpty()) {
                    targetIndex = cols.indexOfFirst { it.id == incoming.id }
                }
                if (targetIndex < 0 && incoming.name.trim().isNotEmpty()) {
                    targetIndex = cols.indexOfFirst { it.name.trim() == incoming.name.trim() }
                }
                if (targetIndex < 0) {
                    cols.add(incoming)
                    continue
                }
                val target = cols[targetIndex]
                val mergedTracks = target.tracks.toMutableList()
                val seenTrackIds = mergedTracks.map { it.id }.toMutableSet()
                for (track in incoming.tracks) {
                    if (track.id in seenTrackIds) continue
                    mergedTracks.add(track)
                    seenTrackIds.add(track.id)
                }
                cols[targetIndex] = target.copy(tracks = mergedTracks)
            }

            writeTracks(KEY_FAVORITES, favs)
            writeCollections(KEY_COLLECTIONS, cols)
            favs.size to cols.size
        }
    }

    // -----------------------------------------------------------------------
    // Internal persistence helpers
    // -----------------------------------------------------------------------

    private fun readTracks(key: String): List<Track> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        return runCatching { parseTracksArray(JSONArray(raw)) }.getOrDefault(emptyList())
    }

    private fun writeTracks(key: String, tracks: List<Track>) {
        prefs.edit().putString(key, tracksToJsonArray(tracks).toString()).apply()
    }

    private fun readCollections(key: String): List<MusicCollection> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        return runCatching { parseCollectionsArray(JSONArray(raw)) }.getOrDefault(emptyList())
    }

    private fun writeCollections(key: String, collections: List<MusicCollection>) {
        prefs.edit().putString(key, collectionsToJsonArray(collections).toString()).apply()
    }

    private fun parseTracksArray(array: JSONArray?): List<Track> {
        if (array == null) return emptyList()
        val result = ArrayList<Track>(array.length())
        for (i in 0 until array.length()) {
            array.optJSONObject(i)?.let { result.add(Track.fromJson(it)) }
        }
        return result
    }

    private fun parseCollectionsArray(array: JSONArray?): List<MusicCollection> {
        if (array == null) return emptyList()
        val result = ArrayList<MusicCollection>(array.length())
        for (i in 0 until array.length()) {
            array.optJSONObject(i)?.let { result.add(MusicCollection.fromJson(it)) }
        }
        return result
    }

    private fun tracksToJsonArray(tracks: List<Track>): JSONArray =
        JSONArray().apply { tracks.forEach { put(it.toJson()) } }

    private fun collectionsToJsonArray(collections: List<MusicCollection>): JSONArray =
        JSONArray().apply { collections.forEach { put(it.toJson()) } }

    companion object {
        const val PREFS_NAME = "musicdl_studio_prefs"
        const val DEFAULT_SERVER_BASE_URL = "http://192.168.1.100:18765"
        const val MAX_HISTORY = 100
        const val SYNC_PAYLOAD_VERSION = 1

        private const val KEY_SOURCES = "enabled_sources"
        private const val KEY_DOWNLOADS = "downloads"
        private const val KEY_SKIN = "skin"
        private const val KEY_FAVORITES = "favorites"
        private const val KEY_COLLECTIONS = "collections"
        private const val KEY_HISTORY = "history"
        private const val KEY_CLOUD_SYNC = "cloud_sync"
    }
}
