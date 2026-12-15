package com.musicdl.studio.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicdl.studio.data.CloudSyncConfig
import com.musicdl.studio.data.MusicApi
import com.musicdl.studio.data.MusicCollection
import com.musicdl.studio.data.StandaloneMusicEngine
import com.musicdl.studio.data.Track
import com.musicdl.studio.ui.components.TrackRowItem
import com.musicdl.studio.ui.theme.LocalMusicColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SearchScreen(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: (String) -> Unit,
    isSearching: Boolean,
    statusText: String,
    tracks: List<Track>,
    selectedSource: String,
    onSelectSource: (String) -> Unit,
    currentTrackId: String?,
    favoriteIds: Set<String>,
    resolveCover: (Track) -> String,
    onPlayList: (List<Track>, Int) -> Unit,
    onToggleLike: (Track) -> Unit,
    onAddToCollection: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
) {
    val colors = LocalMusicColors.current
    val filtered = remember(tracks, selectedSource) {
        if (selectedSource == "ALL") tracks
        else tracks.filter { (it.sourceLabel.ifBlank { it.source }) == selectedSource }
    }
    val sourceCounts = remember(tracks) {
        tracks.groupingBy { it.sourceLabel.ifBlank { it.source } }.eachCount()
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        // Minimalist Search Input (single crisp hairline border)
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = colors.surface2,
            border = BorderStroke(1.dp, colors.hairline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = { Text("搜索歌曲、歌手或专辑...", color = colors.text3, fontSize = 14.sp) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = colors.text3) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = colors.text1,
                    unfocusedTextColor = colors.text1,
                    cursorColor = colors.accent,
                    focusedBorderColor = Color.Transparent,
                    unfocusedBorderColor = Color.Transparent,
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch(query) }),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(Modifier.height(14.dp))

        if (tracks.isEmpty() && !isSearching) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "MULTI-SOURCE LOSSLESS AUDIO",
                    color = colors.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.6.sp,
                )
                Text(
                    text = "纯净聆听，聚合全网声浪",
                    color = colors.text1,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "支持网易云、QQ音乐、酷我、咪咕等主流平台流式检索，搭配 1200px 超清封面、景深滚动歌词与 Google Drive 跨端云同步。",
                    color = colors.text2,
                    fontSize = 13.5.sp,
                    lineHeight = 21.sp,
                )
                Spacer(Modifier.height(6.dp))
                val suggestions = listOf("周杰伦 晴天", "陈奕迅 富士山下", "林俊杰 修炼爱情", "邓紫棋 泡沫", "告五人 披星戴月的想你")
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    suggestions.forEach { s ->
                        Surface(
                            onClick = {
                                onQueryChange(s)
                                onSearch(s)
                            },
                            shape = RoundedCornerShape(999.dp),
                            color = colors.surface2,
                            border = BorderStroke(1.dp, colors.hairline),
                        ) {
                            Text(
                                text = s,
                                color = colors.text2,
                                fontSize = 12.5.sp,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
            }
        } else {
            if (isSearching) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(bottom = 10.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.accent)
                    Text(statusText.ifBlank { "正在极速检索多平台音源..." }, color = colors.text2, fontSize = 12.5.sp)
                }
            } else if (statusText.isNotBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(statusText, color = colors.text3, fontSize = 12.sp)
                    if (filtered.isNotEmpty()) {
                        Surface(
                            onClick = { onPlayList(filtered, 0) },
                            shape = RoundedCornerShape(999.dp),
                            color = colors.accentSoft,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(Icons.Rounded.PlayArrow, null, tint = colors.accent, modifier = Modifier.size(14.dp))
                                Text("播放全部", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            if (sourceCounts.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChipPill("全部 ${tracks.size}", selectedSource == "ALL") { onSelectSource("ALL") }
                    sourceCounts.forEach { (src, cnt) ->
                        FilterChipPill("$src $cnt", selectedSource == src) { onSelectSource(src) }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 150.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                itemsIndexed(filtered, key = { idx, t -> "${t.id}_$idx" }) { idx, track ->
                    TrackRowItem(
                        index = idx,
                        track = track,
                        coverUrl = resolveCover(track),
                        isPlaying = track.id == currentTrackId,
                        isLiked = track.id in favoriteIds,
                        onPlay = { onPlayList(filtered, idx) },
                        onToggleLike = { onToggleLike(track) },
                        onAddToCollection = { onAddToCollection(track) },
                        onAddToQueue = { onAddToQueue(track) },
                    )
                }
            }
        }
    }
}

@Composable
private fun FilterChipPill(label: String, active: Boolean, onClick: () -> Unit) {
    val colors = LocalMusicColors.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (active) colors.accentSoft else colors.surface1,
        border = BorderStroke(1.dp, if (active) colors.accent.copy(alpha = 0.5f) else colors.hairline),
    ) {
        Text(
            text = label,
            color = if (active) colors.accent else colors.text2,
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
        )
    }
}

@Composable
fun PlaylistImportScreen(
    isLoading: Boolean,
    parsedSource: String,
    suggestedName: String,
    tracks: List<Track>,
    currentTrackId: String?,
    favoriteIds: Set<String>,
    resolveCover: (Track) -> String,
    onParse: (url: String, platform: String?) -> Unit,
    onSaveAsCollection: (name: String, source: String, url: String, tracks: List<Track>) -> Unit,
    onPlayList: (List<Track>, Int) -> Unit,
    onToggleLike: (Track) -> Unit,
    onAddToCollection: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
) {
    val colors = LocalMusicColors.current
    val platforms = listOf(
        "" to "自动识别",
        StandaloneMusicEngine.SOURCE_NETEASE to "网易云",
        StandaloneMusicEngine.SOURCE_QQ to "QQ音乐",
        StandaloneMusicEngine.SOURCE_MIGU to "咪咕",
    )
    var selectedPlatform by remember { mutableStateOf("") }
    var inputUrl by remember { mutableStateOf("") }
    var showSaveDialog by remember { mutableStateOf(false) }
    var saveName by remember(suggestedName) { mutableStateOf(suggestedName.ifBlank { "导入歌单" }) }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text("导入主流平台歌单", color = colors.text1, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text("粘贴网易云、QQ音乐、酷我等公开歌单链接或歌单 ID", color = colors.text3, fontSize = 12.5.sp)
        Spacer(Modifier.height(14.dp))

        Surface(
            shape = RoundedCornerShape(16.dp),
            color = colors.surface1,
            border = BorderStroke(1.dp, colors.hairline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    platforms.forEach { (id, label) ->
                        FilterChipPill(label, selectedPlatform == id) { selectedPlatform = id }
                    }
                }
                OutlinedTextField(
                    value = inputUrl,
                    onValueChange = { inputUrl = it },
                    placeholder = { Text("粘贴歌单链接或纯数字 ID...", color = colors.text3, fontSize = 13.5.sp) },
                    leadingIcon = { Icon(Icons.Rounded.Link, null, tint = colors.text3) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = { if (inputUrl.isNotBlank()) onParse(inputUrl, selectedPlatform.ifBlank { null }) },
                    enabled = !isLoading && inputUrl.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.playButtonBg, contentColor = colors.playButtonIcon),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.playButtonIcon)
                        Spacer(Modifier.width(8.dp))
                        Text("正在解析...")
                    } else {
                        Text("解析歌单", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        if (tracks.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("已解析 ${tracks.size} 首 · $parsedSource", color = colors.text2, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { showSaveDialog = true }, shape = RoundedCornerShape(999.dp)) {
                        Text("存为收藏夹", fontSize = 12.sp, color = colors.text1)
                    }
                    Button(
                        onClick = { onPlayList(tracks, 0) },
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                    ) {
                        Text("播放全部", fontSize = 12.sp, color = Color.White)
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 150.dp),
            ) {
                itemsIndexed(tracks, key = { idx, t -> "${t.id}_$idx" }) { idx, track ->
                    TrackRowItem(
                        index = idx,
                        track = track,
                        coverUrl = resolveCover(track),
                        isPlaying = track.id == currentTrackId,
                        isLiked = track.id in favoriteIds,
                        onPlay = { onPlayList(tracks, idx) },
                        onToggleLike = { onToggleLike(track) },
                        onAddToCollection = { onAddToCollection(track) },
                        onAddToQueue = { onAddToQueue(track) },
                    )
                }
            }
        }
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            containerColor = colors.panelBg,
            title = { Text("存为本地收藏夹", color = colors.text1, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                OutlinedTextField(
                    value = saveName,
                    onValueChange = { saveName = it },
                    singleLine = true,
                    placeholder = { Text("收藏夹名称") },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showSaveDialog = false
                    onSaveAsCollection(saveName.trim().ifBlank { "导入歌单" }, parsedSource, inputUrl.trim(), tracks)
                }) {
                    Text("保存 (${tracks.size} 首)", color = colors.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) { Text("取消", color = colors.text3) }
            },
        )
    }
}

@Composable
fun LibraryScreen(
    favorites: List<Track>,
    collections: List<MusicCollection>,
    downloads: List<Track>,
    history: List<Track>,
    currentTrackId: String?,
    favoriteIds: Set<String>,
    resolveCover: (Track) -> String,
    onCreateCollection: (String) -> Unit,
    onRenameCollection: (String, String) -> Unit,
    onDeleteCollection: (String) -> Unit,
    onRemoveFromCollection: (String, String) -> Unit,
    onRemoveDownload: (String) -> Unit,
    onClearHistory: () -> Unit,
    onPlayList: (List<Track>, Int) -> Unit,
    onToggleLike: (Track) -> Unit,
    onAddToCollection: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
) {
    val colors = LocalMusicColors.current
    var activeTab by remember { mutableStateOf(0) } // 0=我喜欢, 1=收藏夹, 2=本地下载, 3=最近播放
    var openCollectionId by remember { mutableStateOf<String?>(null) }
    var showNewColDialog by remember { mutableStateOf(false) }
    var newColName by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<MusicCollection?>(null) }
    var renameInput by remember { mutableStateOf("") }

    val openedCol = collections.firstOrNull { it.id == openCollectionId }

    BackHandler(enabled = openedCol != null) {
        openCollectionId = null
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        if (openedCol != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { openCollectionId = null }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回", tint = colors.text1)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(openedCol.name, color = colors.text1, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = buildString {
                            append("${openedCol.tracks.size} 首歌曲")
                            if (openedCol.sourcePlatform.isNotBlank()) append(" · 导入自 ${openedCol.sourcePlatform}")
                        },
                        color = colors.text3,
                        fontSize = 12.sp,
                    )
                }
                IconButton(onClick = {
                    renameTarget = openedCol
                    renameInput = openedCol.name
                }) {
                    Icon(Icons.Rounded.Edit, "重命名", tint = colors.text2, modifier = Modifier.size(19.dp))
                }
                IconButton(onClick = {
                    openCollectionId = null
                    onDeleteCollection(openedCol.id)
                }) {
                    Icon(Icons.Rounded.DeleteOutline, "删除", tint = colors.text2, modifier = Modifier.size(20.dp))
                }
            }
            if (openedCol.tracks.isNotEmpty()) {
                Button(
                    onClick = { onPlayList(openedCol.tracks, 0) },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.playButtonBg, contentColor = colors.playButtonIcon),
                    modifier = Modifier.padding(vertical = 8.dp),
                ) {
                    Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("播放全部", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 150.dp),
            ) {
                itemsIndexed(openedCol.tracks, key = { idx, t -> "${t.id}_$idx" }) { idx, track ->
                    TrackRowItem(
                        index = idx,
                        track = track,
                        coverUrl = resolveCover(track),
                        isPlaying = track.id == currentTrackId,
                        isLiked = track.id in favoriteIds,
                        onPlay = { onPlayList(openedCol.tracks, idx) },
                        onToggleLike = { onToggleLike(track) },
                        onAddToCollection = { onAddToCollection(track) },
                        onAddToQueue = { onAddToQueue(track) },
                        trailingRemove = { onRemoveFromCollection(openedCol.id, track.id) },
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("我的资料库", color = colors.text1, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Surface(
                    onClick = {
                        newColName = ""
                        showNewColDialog = true
                    },
                    shape = RoundedCornerShape(999.dp),
                    color = colors.surface2,
                    border = BorderStroke(1.dp, colors.hairline),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Rounded.Add, null, tint = colors.accent, modifier = Modifier.size(15.dp))
                        Text("新建收藏夹", color = colors.text1, fontSize = 12.sp)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChipPill("我喜欢 (${favorites.size})", activeTab == 0) { activeTab = 0 }
                FilterChipPill("收藏夹 (${collections.size})", activeTab == 1) { activeTab = 1 }
                FilterChipPill("本地下载 (${downloads.size})", activeTab == 2) { activeTab = 2 }
                FilterChipPill("最近播放", activeTab == 3) { activeTab = 3 }
            }
            Spacer(Modifier.height(12.dp))

            when (activeTab) {
                0 -> {
                    if (favorites.isEmpty()) {
                        EmptyHint("还没有喜欢的歌曲，点击歌曲右侧心形图标即可收藏")
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 150.dp)) {
                            itemsIndexed(favorites, key = { idx, t -> "${t.id}_$idx" }) { idx, track ->
                                TrackRowItem(
                                    index = idx,
                                    track = track,
                                    coverUrl = resolveCover(track),
                                    isPlaying = track.id == currentTrackId,
                                    isLiked = true,
                                    onPlay = { onPlayList(favorites, idx) },
                                    onToggleLike = { onToggleLike(track) },
                                    onAddToCollection = { onAddToCollection(track) },
                                    onAddToQueue = { onAddToQueue(track) },
                                )
                            }
                        }
                    }
                }

                1 -> {
                    if (collections.isEmpty()) {
                        EmptyHint("暂无收藏夹，点击右上角「新建收藏夹」或去「导入」导入网易云/QQ歌单")
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 150.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            itemsIndexed(collections, key = { _, c -> c.id }) { _, col ->
                                Surface(
                                    onClick = { openCollectionId = col.id },
                                    shape = RoundedCornerShape(14.dp),
                                    color = colors.surface1,
                                    border = BorderStroke(1.dp, colors.hairline),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(44.dp)
                                                .clip(RoundedCornerShape(11.dp))
                                                .background(colors.accentSoft),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(Icons.Rounded.Folder, null, tint = colors.accent, modifier = Modifier.size(22.dp))
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(col.name, color = colors.text1, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                            Text(
                                                text = "${col.tracks.size} 首歌曲" + if (col.sourcePlatform.isNotBlank()) " · ${col.sourcePlatform}" else "",
                                                color = colors.text3,
                                                fontSize = 12.sp,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                2 -> {
                    if (downloads.isEmpty()) {
                        EmptyHint("暂无本地下载歌曲，播放页点击下载图标即可离线保存")
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 150.dp)) {
                            itemsIndexed(downloads, key = { idx, t -> "${t.id}_dl_$idx" }) { idx, track ->
                                TrackRowItem(
                                    index = idx,
                                    track = track,
                                    coverUrl = resolveCover(track),
                                    isPlaying = track.id == currentTrackId,
                                    isLiked = track.id in favoriteIds,
                                    onPlay = { onPlayList(downloads, idx) },
                                    onToggleLike = { onToggleLike(track) },
                                    onAddToCollection = { onAddToCollection(track) },
                                    onAddToQueue = { onAddToQueue(track) },
                                    trailingRemove = { onRemoveDownload(track.id) },
                                )
                            }
                        }
                    }
                }

                else -> {
                    if (history.isEmpty()) {
                        EmptyHint("暂无最近播放记录")
                    } else {
                        Row(modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = onClearHistory) { Text("清空记录", color = colors.text3, fontSize = 12.sp) }
                        }
                        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 150.dp)) {
                            itemsIndexed(history, key = { idx, t -> "${t.id}_$idx" }) { idx, track ->
                                TrackRowItem(
                                    index = idx,
                                    track = track,
                                    coverUrl = resolveCover(track),
                                    isPlaying = track.id == currentTrackId,
                                    isLiked = track.id in favoriteIds,
                                    onPlay = { onPlayList(history, idx) },
                                    onToggleLike = { onToggleLike(track) },
                                    onAddToCollection = { onAddToCollection(track) },
                                    onAddToQueue = { onAddToQueue(track) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNewColDialog) {
        AlertDialog(
            onDismissRequest = { showNewColDialog = false },
            containerColor = colors.panelBg,
            title = { Text("新建收藏夹", color = colors.text1, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                OutlinedTextField(
                    value = newColName,
                    onValueChange = { newColName = it },
                    singleLine = true,
                    placeholder = { Text("例如：通勤歌单") },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (newColName.isNotBlank()) {
                        onCreateCollection(newColName.trim())
                        showNewColDialog = false
                    }
                }) { Text("创建", color = colors.accent, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showNewColDialog = false }) { Text("取消", color = colors.text3) }
            },
        )
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = colors.panelBg,
            title = { Text("重命名收藏夹", color = colors.text1, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (renameInput.isNotBlank()) onRenameCollection(target.id, renameInput.trim())
                    renameTarget = null
                }) { Text("确认", color = colors.accent, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("取消", color = colors.text3) }
            },
        )
    }
}

@Composable
fun CloudAndSettingsScreen(
    enabledSources: List<String>,
    cloudConfig: CloudSyncConfig,
    favoritesCount: Int,
    collectionsCount: Int,
    isSyncing: Boolean,
    onToggleSource: (String) -> Unit,
    onSaveCloudConfig: (String, String) -> Unit,
    onUploadDrive: () -> Unit,
    onPullDrive: (overwrite: Boolean) -> Unit,
    onToast: (String) -> Unit,
) {
    val colors = LocalMusicColors.current
    val context = LocalContext.current
    var scriptUrlInput by remember(cloudConfig.appsScriptUrl) { mutableStateOf(cloudConfig.appsScriptUrl) }
    var tokenInput by remember(cloudConfig.secretToken) { mutableStateOf(cloudConfig.secretToken) }

    val lastSyncLabel = remember(cloudConfig.lastSyncAt, cloudConfig.lastSyncSummary) {
        if (cloudConfig.lastSyncAt <= 0L) "尚未同步"
        else {
            val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(cloudConfig.lastSyncAt * 1000L))
            "$fmt · ${cloudConfig.lastSyncSummary}"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 160.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("云同步与音源设置", color = colors.text1, fontSize = 22.sp, fontWeight = FontWeight.Bold)

        // Google Drive Cloud Sync Card
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = colors.surface1,
            border = BorderStroke(1.dp, colors.hairline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.CloudDone, null, tint = colors.accent, modifier = Modifier.size(20.dp))
                    Text("Google Drive 云同步", color = colors.text1, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
                Text(
                    text = "本地 $favoritesCount 首喜欢 · $collectionsCount 个收藏夹 · $lastSyncLabel",
                    color = colors.text3,
                    fontSize = 12.sp,
                )
                OutlinedTextField(
                    value = scriptUrlInput,
                    onValueChange = { scriptUrlInput = it },
                    label = { Text("Apps Script Web App URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = tokenInput,
                    onValueChange = { tokenInput = it },
                    label = { Text("安全口令 Token (可选)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onSaveCloudConfig(scriptUrlInput.trim(), tokenInput.trim()) },
                        shape = RoundedCornerShape(10.dp),
                    ) { Text("保存配置", color = colors.text1, fontSize = 12.5.sp) }
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("DriveSyncScript", MusicApi.APPS_SCRIPT_TEMPLATE))
                            onToast("已复制 Google Drive 同步脚本")
                        },
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(Icons.Rounded.ContentCopy, null, tint = colors.text2, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("复制脚本", color = colors.text1, fontSize = 12.5.sp)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onUploadDrive,
                        enabled = !isSyncing,
                        colors = ButtonDefaults.buttonColors(containerColor = colors.playButtonBg, contentColor = colors.playButtonIcon),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.CloudUpload, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("上传到 Drive", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = { onPullDrive(false) },
                        enabled = !isSyncing,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.CloudDownload, null, tint = colors.accent, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("合并恢复", color = colors.text1, fontSize = 12.5.sp)
                    }
                }
                TextButton(onClick = { onPullDrive(true) }, enabled = !isSyncing) {
                    Text("用云端数据覆盖本地收藏夹", color = colors.text3, fontSize = 12.sp)
                }
            }
        }

        // Standalone Built-in Music Sources Selector
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = colors.surface1,
            border = BorderStroke(1.dp, colors.hairline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("内置独立音源平台", color = colors.text1, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "手机端独立直连全网音源（无需连接电脑），点击切换参与聚合搜索的平台：",
                    color = colors.text3,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StandaloneMusicEngine.ALL_SOURCES.forEach { src ->
                        val active = src.id in enabledSources
                        FilterChipPill(
                            label = if (active) "✓ ${src.label}" else src.label,
                            active = active,
                            onClick = { onToggleSource(src.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyHint(text: String) {
    val colors = LocalMusicColors.current
    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 56.dp), contentAlignment = Alignment.Center) {
        Text(text, color = colors.text3, fontSize = 13.5.sp)
    }
}
