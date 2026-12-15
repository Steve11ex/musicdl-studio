package com.musicdl.studio.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.musicdl.studio.data.LyricLine
import com.musicdl.studio.data.PlayMode
import com.musicdl.studio.data.StandaloneMusicEngine
import com.musicdl.studio.data.Track
import com.musicdl.studio.data.parseLrc
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.Random

/**
 * Standalone Media3 ExoPlayer controller that resolves playable streams,
 * LRC lyrics, and HD artwork directly on-device via [StandaloneMusicEngine].
 */
class MusicPlayerController(
    context: Context,
    private val engine: StandaloneMusicEngine = StandaloneMusicEngine(),
) {

    val player: ExoPlayer = ExoPlayer.Builder(context.applicationContext)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(),
            true,
        )
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val random = Random()
    private var released = false
    private var resolveJob: Job? = null
    private var lyricJob: Job? = null
    private val pollJob: Job

    private val _currentTrack = MutableStateFlow<Track?>(null)
    val currentTrack: StateFlow<Track?> = _currentTrack.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _isBuffering = MutableStateFlow(false)
    val isBuffering: StateFlow<Boolean> = _isBuffering.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _queue = MutableStateFlow<List<Track>>(emptyList())
    val queue: StateFlow<List<Track>> = _queue.asStateFlow()

    private val _queueIndex = MutableStateFlow(-1)
    val queueIndex: StateFlow<Int> = _queueIndex.asStateFlow()

    private val _playMode = MutableStateFlow(PlayMode.LOOP)
    val playMode: StateFlow<PlayMode> = _playMode.asStateFlow()

    private val _parsedLyrics = MutableStateFlow<List<LyricLine>>(emptyList())
    val parsedLyrics: StateFlow<List<LyricLine>> = _parsedLyrics.asStateFlow()

    private val _activeLyricIndex = MutableStateFlow(-1)
    val activeLyricIndex: StateFlow<Int> = _activeLyricIndex.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    fun clearError() {
        _errorMessage.value = null
    }

    private val playerListener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = syncPlayingState()
        override fun onIsPlayingChanged(isPlaying: Boolean) = syncPlayingState()

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> _isBuffering.value = true
                Player.STATE_READY -> {
                    _isBuffering.value = false
                    val d = player.duration
                    if (d != C.TIME_UNSET && d > 0L) _durationMs.value = d
                }
                Player.STATE_ENDED -> {
                    _isBuffering.value = false
                    if (!released) playNext(auto = true)
                }
                Player.STATE_IDLE -> _isBuffering.value = false
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            _isBuffering.value = false
            _isPlaying.value = false
            _errorMessage.value = error.message?.takeIf { it.isNotBlank() } ?: "音频播放失败，请尝试切换下一首"
        }
    }

    init {
        player.addListener(playerListener)
        pollJob = scope.launch {
            while (isActive && !released) {
                if (!player.isPlaying) {
                    // Suspend cleanly while paused instead of waking up every 240ms
                    _isPlaying.first { it }
                    continue
                }
                val pos = player.currentPosition.coerceAtLeast(0L)
                _positionMs.value = pos
                val d = player.duration
                if (d != C.TIME_UNSET && d > 0L && d != _durationMs.value) {
                    _durationMs.value = d
                }
                updateActiveLyric(pos)
                delay(240L)
            }
        }
    }

    private fun syncPlayingState() {
        _isPlaying.value = player.isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_READY)
    }

    fun playFromList(tracks: List<Track>, startIndex: Int) {
        if (released || tracks.isEmpty()) return
        val safeIdx = startIndex.coerceIn(0, tracks.lastIndex)
        _queue.value = tracks.toList()
        _queueIndex.value = safeIdx
        loadAndPlay(tracks[safeIdx], safeIdx)
    }

    fun addToQueue(track: Track) {
        val list = _queue.value
        if (list.none { it.id == track.id }) {
            _queue.value = list + track
        }
    }

    fun removeFromQueue(index: Int) {
        val list = _queue.value.toMutableList()
        if (index !in list.indices) return
        list.removeAt(index)
        _queue.value = list
        val cur = _queueIndex.value
        when {
            list.isEmpty() -> {
                _queueIndex.value = -1
                player.stop()
                _currentTrack.value = null
            }
            index < cur -> _queueIndex.value = cur - 1
            index == cur -> {
                val nextIdx = cur.coerceAtMost(list.lastIndex)
                _queueIndex.value = nextIdx
                loadAndPlay(list[nextIdx], nextIdx)
            }
        }
    }

    fun clearQueue() {
        resolveJob?.cancel()
        lyricJob?.cancel()
        _queue.value = emptyList()
        _queueIndex.value = -1
        player.stop()
        _currentTrack.value = null
        _parsedLyrics.value = emptyList()
        _activeLyricIndex.value = -1
        _positionMs.value = 0L
        _durationMs.value = 0L
        _isPlaying.value = false
        _isBuffering.value = false
    }

    fun togglePlayPause() {
        if (released) return
        if (_currentTrack.value == null) {
            val q = _queue.value
            if (q.isNotEmpty()) playFromList(q, 0)
            return
        }
        if (player.isPlaying) {
            player.pause()
        } else {
            player.play()
        }
        syncPlayingState()
    }

    fun playNext(auto: Boolean = false) {
        val q = _queue.value
        if (released || q.isEmpty()) return
        if (auto && _playMode.value == PlayMode.SINGLE) {
            player.seekTo(0L)
            player.play()
            return
        }
        val cur = _queueIndex.value
        val nextIdx = if (_playMode.value == PlayMode.SHUFFLE && q.size > 1) {
            var candidate = cur
            while (candidate == cur) candidate = random.nextInt(q.size)
            candidate
        } else {
            (cur + 1) % q.size
        }
        _queueIndex.value = nextIdx
        loadAndPlay(q[nextIdx], nextIdx)
    }

    fun playPrev() {
        val q = _queue.value
        if (released || q.isEmpty()) return
        val cur = _queueIndex.value.coerceAtLeast(0)
        val prevIdx = (cur - 1 + q.size) % q.size
        _queueIndex.value = prevIdx
        loadAndPlay(q[prevIdx], prevIdx)
    }

    fun seekTo(ms: Long) {
        if (released) return
        val dur = _durationMs.value
        val maxSafe = if (dur > 2500L) dur - 1500L else dur.coerceAtLeast(0L)
        val safe = if (maxSafe > 0L) ms.coerceIn(0L, maxSafe) else ms.coerceAtLeast(0L)
        player.seekTo(safe)
        _positionMs.value = safe
        updateActiveLyric(safe)
    }

    fun cyclePlayMode() {
        _playMode.value = _playMode.value.next()
    }

    private fun loadAndPlay(track: Track, qIdx: Int) {
        resolveJob?.cancel()
        lyricJob?.cancel()
        player.stop()
        _currentTrack.value = track
        _positionMs.value = 0L
        _durationMs.value = (track.durationS * 1000L).coerceAtLeast(0L)
        _parsedLyrics.value = parseLrc(track.lyric)
        _activeLyricIndex.value = -1
        _isBuffering.value = true
        _errorMessage.value = null

        resolveJob = scope.launch {
            val res = engine.resolvePlayableTrack(track)
            if (released) return@launch
            res.onSuccess { resolved ->
                _currentTrack.value = resolved
                _parsedLyrics.value = parseLrc(resolved.lyric)
                // Update queue item with resolved metadata
                val curQueue = _queue.value.toMutableList()
                if (qIdx in curQueue.indices && curQueue[qIdx].id == resolved.id) {
                    curQueue[qIdx] = resolved
                    _queue.value = curQueue
                }

                val mediaUri = if (resolved.localPath.isNotBlank() && File(resolved.localPath).exists()) {
                    Uri.fromFile(File(resolved.localPath))
                } else {
                    Uri.parse(resolved.audioUrl)
                }

                val item = MediaItem.Builder()
                    .setUri(mediaUri)
                    .setMediaId(resolved.id)
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(resolved.songName)
                            .setArtist(resolved.singers)
                            .setAlbumTitle(resolved.album)
                            .build(),
                    )
                    .build()
                player.setMediaItem(item)
                player.prepare()
                player.playWhenReady = true

                // Non-blocking cross-source fallback lyric hydration so playback starts immediately
                if (!engine.hasSyncedLrc(resolved.lyric)) {
                    lyricJob = scope.launch {
                        val durS = ((_durationMs.value / 1000L).toInt()).takeIf { it > 0 } ?: resolved.durationS
                        val aligned = engine.fetchAlignedFallbackLyricAsync(resolved, durS)
                        if (!released && aligned.isNotBlank() && _currentTrack.value?.id == resolved.id) {
                            val updated = (_currentTrack.value ?: resolved).copy(lyric = aligned, hasLyric = true)
                            _currentTrack.value = updated
                            _parsedLyrics.value = parseLrc(aligned)
                            updateActiveLyric(_positionMs.value)
                        }
                    }
                }
            }.onFailure { err ->
                _isBuffering.value = false
                _isPlaying.value = false
                _errorMessage.value = err.message ?: "无法获取播放链接"
            }
        }
    }

    private fun updateActiveLyric(posMs: Long) {
        val lines = _parsedLyrics.value
        if (lines.isEmpty()) {
            if (_activeLyricIndex.value != -1) _activeLyricIndex.value = -1
            return
        }
        val target = posMs + 150L
        var lo = 0
        var hi = lines.lastIndex
        var active = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timeMs <= target) {
                active = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        if (active != _activeLyricIndex.value) {
            _activeLyricIndex.value = active
        }
    }

    fun release() {
        released = true
        resolveJob?.cancel()
        lyricJob?.cancel()
        pollJob.cancel()
        scope.cancel()
        player.removeListener(playerListener)
        player.release()
    }
}
