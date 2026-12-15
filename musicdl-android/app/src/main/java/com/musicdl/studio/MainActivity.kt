package com.musicdl.studio

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.PlaylistAddCircle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.musicdl.studio.data.AppSkin
import com.musicdl.studio.data.LocalStore
import com.musicdl.studio.data.MusicApi
import com.musicdl.studio.data.StandaloneMusicEngine
import com.musicdl.studio.data.Track
import com.musicdl.studio.player.MusicPlayerController
import com.musicdl.studio.ui.components.CollectionPickerDialog
import com.musicdl.studio.ui.components.MiniPlayerBar
import com.musicdl.studio.ui.components.SkinDropdownButton
import com.musicdl.studio.ui.screens.CloudAndSettingsScreen
import com.musicdl.studio.ui.screens.FullPlayerLyricSheet
import com.musicdl.studio.ui.screens.LibraryScreen
import com.musicdl.studio.ui.screens.PlaylistImportScreen
import com.musicdl.studio.ui.screens.SearchScreen
import com.musicdl.studio.ui.theme.LocalMusicColors
import com.musicdl.studio.ui.theme.MusicDLTheme
import com.musicdl.studio.ui.theme.SkinAmbientBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private lateinit var store: LocalStore
    private lateinit var playerController: MusicPlayerController
    private val engine = StandaloneMusicEngine()
    private val cloudApi = MusicApi()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, R.anim.window_enter, R.anim.window_exit)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, R.anim.window_pop_enter, R.anim.window_pop_exit)
        }
        store = LocalStore(this)
        playerController = MusicPlayerController(this, engine)

        setContent {
            MusicDLAndroidApp(
                appContext = applicationContext,
                store = store,
                engine = engine,
                cloudApi = cloudApi,
                player = playerController,
            )
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) {
            playerController.release()
        }
    }
}

private data class NavTab(val label: String, val icon: ImageVector)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MusicDLAndroidApp(
    appContext: android.content.Context,
    store: LocalStore,
    engine: StandaloneMusicEngine,
    cloudApi: MusicApi,
    player: MusicPlayerController,
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var skin by remember { mutableStateOf(store.skin) }
    var enabledSources by remember { mutableStateOf(store.enabledSources) }
    var activeTab by remember { mutableIntStateOf(0) }

    // Library states
    var favorites by remember { mutableStateOf(store.favorites) }
    var collections by remember { mutableStateOf(store.collections) }
    var downloads by remember { mutableStateOf(store.downloads) }
    var history by remember { mutableStateOf(store.history) }
    var cloudConfig by remember { mutableStateOf(store.cloudSync) }
    val favoriteIds = remember(favorites) { favorites.map { it.id }.toSet() }

    // Search states
    var searchQuery by remember { mutableStateOf("") }
    var isSearching by remember { mutableStateOf(false) }
    var searchStatus by remember { mutableStateOf("") }
    val searchTracks = remember { mutableStateListOf<Track>() }
    var selectedSource by remember { mutableStateOf("ALL") }
    var searchJob by remember { mutableStateOf<Job?>(null) }

    // Playlist import states
    var isParsingPlaylist by remember { mutableStateOf(false) }
    var parsedSource by remember { mutableStateOf("") }
    var parsedSuggestedName by remember { mutableStateOf("") }
    var parsedTracks by remember { mutableStateOf<List<Track>>(emptyList()) }

    // Cloud sync states
    var isSyncing by remember { mutableStateOf(false) }

    // Overlays
    var showFullPlayer by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var collectTargetTrack by remember { mutableStateOf<Track?>(null) }

    // Player flows (positionMs & durationMs are collected only inside progress bar sub-composables)
    val currentTrack by player.currentTrack.collectAsState()
    val isPlaying by player.isPlaying.collectAsState()
    val isBuffering by player.isBuffering.collectAsState()
    val queue by player.queue.collectAsState()
    val queueIndex by player.queueIndex.collectAsState()
    val playMode by player.playMode.collectAsState()
    val parsedLyrics by player.parsedLyrics.collectAsState()
    val activeLyricIndex by player.activeLyricIndex.collectAsState()
    val playerError by player.errorMessage.collectAsState()

    fun showToast(msg: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(playerError) {
        if (!playerError.isNullOrBlank()) {
            showToast(playerError!!)
            player.clearError()
        }
    }

    fun resolveCover(track: Track): String = track.coverUrl.ifBlank { engine.upgradeCoverUrl(track.rawCoverUrl) }

    fun playFromList(list: List<Track>, index: Int) {
        if (list.isEmpty()) return
        val safeIdx = index.coerceIn(0, list.lastIndex)
        player.playFromList(list, safeIdx)
        store.addHistory(list[safeIdx])
        history = store.history
    }

    fun toggleLike(track: Track) {
        val liked = store.toggleFavorite(track)
        favorites = store.favorites
        showToast(if (liked) "已喜欢《${track.songName}》" else "已取消喜欢")
    }

    fun startSearch(q: String) {
        val trimmed = q.trim()
        if (trimmed.isEmpty()) return
        searchJob?.cancel()
        isSearching = true
        searchStatus = "正在并发检索多平台音源..."
        searchTracks.clear()
        selectedSource = "ALL"

        searchJob = scope.launch {
            try {
                engine.searchStream(
                    query = trimmed,
                    sources = enabledSources,
                    onBatch = { sourceLabel, batch ->
                        scope.launch(Dispatchers.Main) {
                            if (batch.isNotEmpty()) {
                                searchTracks.addAll(batch)
                                val sorted = searchTracks.sortedByDescending { engine.trackQualityScore(it) }
                                searchTracks.clear()
                                searchTracks.addAll(sorted)
                                searchStatus = "已找到 ${searchTracks.size} 首 · 最新：$sourceLabel"
                            }
                        }
                    },
                    onDone = { total, elapsedMs ->
                        scope.launch(Dispatchers.Main) {
                            isSearching = false
                            searchStatus = "共找到 $total 首 · ${"%.2f".format(elapsedMs / 1000f)}s"
                        }
                    },
                )
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    isSearching = false
                    searchStatus = ""
                    showToast("搜索失败：${e.message ?: "请检查网络连接"}")
                }
            }
        }
    }

    var lastBackPressMs by remember { mutableStateOf(0L) }
    val activity = LocalView.current.context as? ComponentActivity

    // Layered system back gesture / back key handling
    BackHandler(enabled = true) {
        when {
            collectTargetTrack != null -> collectTargetTrack = null
            showQueueSheet -> showQueueSheet = false
            showFullPlayer -> showFullPlayer = false
            activeTab == 0 && (searchTracks.isNotEmpty() || isSearching) -> {
                searchJob?.cancel()
                isSearching = false
                searchTracks.clear()
                searchStatus = ""
                searchQuery = ""
                selectedSource = "ALL"
            }
            activeTab != 0 -> activeTab = 0
            isPlaying -> {
                showToast("已切至后台继续播放")
                activity?.moveTaskToBack(true)
            }
            else -> {
                val now = System.currentTimeMillis()
                if (now - lastBackPressMs < 2000L) {
                    activity?.finish()
                } else {
                    lastBackPressMs = now
                    showToast("再按一次返回退出应用")
                }
            }
        }
    }

    val navTabs = listOf(
        NavTab("发现", Icons.Rounded.Search),
        NavTab("导入", Icons.Rounded.PlaylistAddCircle),
        NavTab("资料库", Icons.Rounded.LibraryMusic),
        NavTab("云同步", Icons.Rounded.CloudSync),
    )

    MusicDLTheme(skin = skin) {
        val colors = LocalMusicColors.current
        val view = LocalView.current

        SideEffect {
            val window = (view.context as? ComponentActivity)?.window
            if (window != null) {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    window.isNavigationBarContrastEnforced = false
                }
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = colors.isLight
                controller.isAppearanceLightNavigationBars = colors.isLight
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            SkinAmbientBackdrop(skin = skin)

            Scaffold(
                containerColor = Color.Transparent,
                snackbarHost = {
                    SnackbarHost(hostState = snackbarHostState) { data ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = colors.panelBg,
                                border = BorderStroke(1.dp, colors.hairline),
                                shadowElevation = 10.dp,
                            ) {
                                Text(
                                    text = data.visuals.message,
                                    color = colors.text1,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                },
                topBar = {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Image(
                                painter = painterResource(id = R.mipmap.ic_launcher),
                                contentDescription = "MusicDL Studio",
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(RoundedCornerShape(8.dp)),
                            )
                            Text(
                                text = "MusicDL",
                                color = colors.text1,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.3).sp,
                            )
                        }
                        SkinDropdownButton(
                            currentSkin = skin,
                            onSelectSkin = { nextSkin ->
                                skin = nextSkin
                                store.skin = nextSkin
                                showToast("已切换为${nextSkin.fullLabel}")
                            },
                        )
                    }
                },
                bottomBar = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        val liveLyric = if (activeLyricIndex in parsedLyrics.indices) {
                            parsedLyrics[activeLyricIndex].text
                        } else {
                            ""
                        }
                        AnimatedVisibility(
                            visible = currentTrack != null,
                            enter = slideInVertically(
                                initialOffsetY = { it },
                                animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                            ) + fadeIn(tween(220)),
                            exit = slideOutVertically(
                                targetOffsetY = { it },
                                animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMedium),
                            ) + fadeOut(tween(180)),
                        ) {
                            MiniPlayerBar(
                                track = currentTrack,
                                coverUrl = currentTrack?.let { resolveCover(it) }.orEmpty(),
                                isPlaying = isPlaying,
                                isBuffering = isBuffering,
                                currentLyric = liveLyric,
                                positionMsFlow = player.positionMs,
                                durationMsFlow = player.durationMs,
                                onOpenFullPlayer = { showFullPlayer = true },
                                onTogglePlay = { player.togglePlayPause() },
                                onNext = { player.playNext(false) },
                                onOpenQueue = { showQueueSheet = true },
                            )
                        }

                        // Minimal Frosted Bottom Navigation Bar extending cleanly under system nav bar
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = colors.panelBg,
                            border = BorderStroke(0.8.dp, colors.hairline),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .navigationBarsPadding()
                                    .padding(vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                            ) {
                                navTabs.forEachIndexed { idx, tab ->
                                    val selected = idx == activeTab
                                    val tabScale by animateFloatAsState(
                                        targetValue = if (selected) 1.08f else 1.0f,
                                        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
                                        label = "navTabScale",
                                    )
                                    Column(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { activeTab = idx }
                                            .padding(horizontal = 18.dp, vertical = 4.dp)
                                            .graphicsLayer {
                                                scaleX = tabScale
                                                scaleY = tabScale
                                            },
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Icon(
                                            imageVector = tab.icon,
                                            contentDescription = tab.label,
                                            tint = if (selected) colors.accent else colors.text3,
                                            modifier = Modifier.size(22.dp),
                                        )
                                        Text(
                                            text = tab.label,
                                            color = if (selected) colors.accent else colors.text3,
                                            fontSize = 10.5.sp,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        )
                                    }
                                }
                            }
                        }
                    }
                },
            ) { innerPadding ->
                var appEntered by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) { appEntered = true }
                val entryAlpha by animateFloatAsState(
                    targetValue = if (appEntered) 1f else 0f,
                    animationSpec = tween(260),
                    label = "appEntryAlpha",
                )
                val entryScale by animateFloatAsState(
                    targetValue = if (appEntered) 1f else 0.975f,
                    animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
                    label = "appEntryScale",
                )

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = innerPadding.calculateTopPadding())
                        .graphicsLayer {
                            alpha = entryAlpha
                            scaleX = entryScale
                            scaleY = entryScale
                        },
                ) {
                    AnimatedContent(
                        targetState = activeTab,
                        transitionSpec = {
                            val dir = if (targetState > initialState) 1 else -1
                            (slideInHorizontally(
                                initialOffsetX = { (it * 0.14f * dir).toInt() },
                                animationSpec = spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow),
                            ) + fadeIn(tween(220))) togetherWith (slideOutHorizontally(
                                targetOffsetX = { (-it * 0.10f * dir).toInt() },
                                animationSpec = spring(dampingRatio = 0.92f, stiffness = Spring.StiffnessMedium),
                            ) + fadeOut(tween(160)))
                        },
                        label = "mainTabTransition",
                    ) { tabIdx ->
                        when (tabIdx) {
                        0 -> SearchScreen(
                            query = searchQuery,
                            onQueryChange = { searchQuery = it },
                            onSearch = ::startSearch,
                            isSearching = isSearching,
                            statusText = searchStatus,
                            tracks = searchTracks,
                            selectedSource = selectedSource,
                            onSelectSource = { selectedSource = it },
                            currentTrackId = currentTrack?.id,
                            favoriteIds = favoriteIds,
                            resolveCover = ::resolveCover,
                            onPlayList = ::playFromList,
                            onToggleLike = ::toggleLike,
                            onAddToCollection = { collectTargetTrack = it },
                            onAddToQueue = {
                                player.addToQueue(it)
                                showToast("已加入播放队列")
                            },
                        )

                        1 -> PlaylistImportScreen(
                            isLoading = isParsingPlaylist,
                            parsedSource = parsedSource,
                            suggestedName = parsedSuggestedName,
                            tracks = parsedTracks,
                            currentTrackId = currentTrack?.id,
                            favoriteIds = favoriteIds,
                            resolveCover = ::resolveCover,
                            onParse = { url, platform ->
                                isParsingPlaylist = true
                                scope.launch {
                                    val res = engine.parsePlaylist(url, platform)
                                    isParsingPlaylist = false
                                    res.onSuccess { (src, name, list) ->
                                        parsedSource = src
                                        parsedSuggestedName = name
                                        parsedTracks = list
                                        showToast("解析成功，共 ${list.size} 首")
                                    }.onFailure { err ->
                                        showToast("解析失败：${err.message}")
                                    }
                                }
                            },
                            onSaveAsCollection = { name, src, url, list ->
                                store.createCollection(name, src, url, list)
                                collections = store.collections
                                showToast("已保存收藏夹「$name」")
                            },
                            onPlayList = ::playFromList,
                            onToggleLike = ::toggleLike,
                            onAddToCollection = { collectTargetTrack = it },
                            onAddToQueue = {
                                player.addToQueue(it)
                                showToast("已加入播放队列")
                            },
                        )

                        2 -> LibraryScreen(
                            favorites = favorites,
                            collections = collections,
                            downloads = downloads,
                            history = history,
                            currentTrackId = currentTrack?.id,
                            favoriteIds = favoriteIds,
                            resolveCover = ::resolveCover,
                            onCreateCollection = { name ->
                                store.createCollection(name)
                                collections = store.collections
                                showToast("已创建收藏夹「$name」")
                            },
                            onRenameCollection = { id, newName ->
                                store.renameCollection(id, newName)
                                collections = store.collections
                                showToast("已重命名")
                            },
                            onDeleteCollection = { id ->
                                store.deleteCollection(id)
                                collections = store.collections
                                showToast("已删除收藏夹")
                            },
                            onRemoveFromCollection = { colId, trackId ->
                                store.removeTrackFromCollection(colId, trackId)
                                collections = store.collections
                                showToast("已移出收藏夹")
                            },
                            onRemoveDownload = { trackId ->
                                store.removeDownload(trackId)
                                downloads = store.downloads
                                showToast("已删除本地文件")
                            },
                            onClearHistory = {
                                store.clearHistory()
                                history = emptyList()
                                showToast("已清空最近播放")
                            },
                            onPlayList = ::playFromList,
                            onToggleLike = ::toggleLike,
                            onAddToCollection = { collectTargetTrack = it },
                            onAddToQueue = {
                                player.addToQueue(it)
                                showToast("已加入播放队列")
                            },
                        )

                        else -> CloudAndSettingsScreen(
                            enabledSources = enabledSources,
                            cloudConfig = cloudConfig,
                            favoritesCount = favorites.size,
                            collectionsCount = collections.size,
                            isSyncing = isSyncing,
                            onToggleSource = { srcId ->
                                val next = if (srcId in enabledSources) {
                                    if (enabledSources.size <= 1) {
                                        showToast("请至少保留一个音源")
                                        enabledSources
                                    } else {
                                        enabledSources - srcId
                                    }
                                } else {
                                    enabledSources + srcId
                                }
                                enabledSources = next
                                store.enabledSources = next
                            },
                            onSaveCloudConfig = { sUrl, token ->
                                cloudConfig = cloudConfig.copy(appsScriptUrl = sUrl, secretToken = token)
                                store.cloudSync = cloudConfig
                                showToast("已保存 Google Drive 配置")
                            },
                            onUploadDrive = {
                                isSyncing = true
                                scope.launch {
                                    val res = cloudApi.uploadToGoogleDrive(cloudConfig, store.exportSyncPayload())
                                    isSyncing = false
                                    res.onSuccess { summary ->
                                        cloudConfig = cloudConfig.copy(
                                            lastSyncAt = System.currentTimeMillis() / 1000L,
                                            lastSyncSummary = summary,
                                        )
                                        store.cloudSync = cloudConfig
                                        showToast("已上传到 Google Drive ($summary)")
                                    }.onFailure { err ->
                                        showToast("上传失败：${err.message}")
                                    }
                                }
                            },
                            onPullDrive = { overwrite ->
                                isSyncing = true
                                scope.launch {
                                    val res = cloudApi.pullFromGoogleDrive(cloudConfig)
                                    isSyncing = false
                                    res.onSuccess { payload ->
                                        val (favCnt, colCnt) = store.importSyncPayload(payload, overwrite)
                                        favorites = store.favorites
                                        collections = store.collections
                                        val modeText = if (overwrite) "覆盖" else "合并"
                                        val summary = "$modeText $favCnt 首喜欢 · $colCnt 个收藏夹"
                                        cloudConfig = cloudConfig.copy(
                                            lastSyncAt = System.currentTimeMillis() / 1000L,
                                            lastSyncSummary = summary,
                                        )
                                        store.cloudSync = cloudConfig
                                        showToast("云端同步完成：$summary")
                                    }.onFailure { err ->
                                        showToast("拉取失败：${err.message}")
                                    }
                                }
                            },
                            onToast = ::showToast,
                        )
                        }
                    }
                }
            }

            // Full Immersive Apple-Music Style Player & Scrolling Lyrics Overlay
            FullPlayerLyricSheet(
                visible = showFullPlayer,
                skin = skin,
                track = currentTrack,
                coverUrl = currentTrack?.let { resolveCover(it) }.orEmpty(),
                isPlaying = isPlaying,
                positionMsFlow = player.positionMs,
                durationMsFlow = player.durationMs,
                playMode = playMode,
                isLiked = currentTrack?.id?.let { it in favoriteIds } == true,
                lyrics = parsedLyrics,
                activeLyricIndex = activeLyricIndex,
                onDismiss = { showFullPlayer = false },
                onTogglePlay = { player.togglePlayPause() },
                onPrev = { player.playPrev() },
                onNext = { player.playNext(false) },
                onSeekTo = { player.seekTo(it) },
                onCycleMode = {
                    player.cyclePlayMode()
                    showToast("播放模式：${player.playMode.value.label}")
                },
                onToggleLike = { currentTrack?.let(::toggleLike) },
                onAddToCollection = { currentTrack?.let { collectTargetTrack = it } },
                onDownload = {
                    currentTrack?.let { t ->
                        showToast("正在下载《${t.songName}》...")
                        scope.launch {
                            val res = engine.downloadTrack(appContext, t)
                            res.onSuccess { saved ->
                                store.addDownload(saved)
                                downloads = store.downloads
                                showToast("已下载《${saved.songName}》到本地")
                            }.onFailure { err ->
                                showToast("下载失败：${err.message}")
                            }
                        }
                    }
                },
                onOpenQueue = { showQueueSheet = true },
            )

            // Queue Bottom Sheet
            if (showQueueSheet) {
                ModalBottomSheet(
                    onDismissRequest = { showQueueSheet = false },
                    containerColor = colors.panelBg,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp)
                            .padding(bottom = 24.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "播放队列 (${queue.size})",
                                color = colors.text1,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            TextButton(onClick = { player.clearQueue() }) {
                                Text("清空", color = colors.text3, fontSize = 12.5.sp)
                            }
                        }
                        if (queue.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("播放队列为空", color = colors.text3, fontSize = 13.5.sp)
                            }
                        } else {
                            LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                                itemsIndexed(queue, key = { idx, t -> "${t.id}_q_$idx" }) { idx, item ->
                                    val active = idx == queueIndex
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (active) colors.accentSoft else Color.Transparent)
                                            .clickable {
                                                player.playFromList(queue, idx)
                                            }
                                            .padding(horizontal = 10.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = item.songName,
                                                color = if (active) colors.accent else colors.text1,
                                                fontSize = 14.sp,
                                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = item.singers,
                                                color = colors.text3,
                                                fontSize = 12.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        IconButton(
                                            onClick = { player.removeFromQueue(idx) },
                                            modifier = Modifier.size(30.dp),
                                        ) {
                                            Icon(Icons.Rounded.Close, "移除", tint = colors.text3, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Collection Picker Dialog
            collectTargetTrack?.let { target ->
                CollectionPickerDialog(
                    track = target,
                    collections = collections,
                    onDismiss = { collectTargetTrack = null },
                    onPick = { colId ->
                        store.addTrackToCollection(colId, target)
                        collections = store.collections
                        collectTargetTrack = null
                        showToast("已添加到收藏夹")
                    },
                    onCreateNew = { newName ->
                        store.createCollection(newName, tracks = listOf(target))
                        collections = store.collections
                        collectTargetTrack = null
                        showToast("已创建收藏夹「$newName」并添加")
                    },
                )
            }
        }
    }
}
