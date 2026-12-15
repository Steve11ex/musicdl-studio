package com.musicdl.studio.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.musicdl.studio.data.AppSkin
import com.musicdl.studio.data.LyricLine
import com.musicdl.studio.data.PlayMode
import com.musicdl.studio.data.Track
import com.musicdl.studio.ui.theme.LocalMusicColors
import com.musicdl.studio.ui.theme.SkinAmbientBackdrop
import kotlin.math.abs

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val m = totalSec / 60L
    val s = totalSec % 60L
    return "%02d:%02d".format(m, s)
}

@Composable
private fun FullPlayerSeekBar(
    positionMsFlow: StateFlow<Long>,
    durationMsFlow: StateFlow<Long>,
    onSeekTo: (Long) -> Unit,
) {
    val colors = LocalMusicColors.current
    val positionMs by positionMsFlow.collectAsState()
    val durationMs by durationMsFlow.collectAsState()
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val liveFraction = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    val sliderVal = if (dragging) dragFraction else liveFraction

    Slider(
        value = sliderVal,
        onValueChange = {
            dragging = true
            dragFraction = it
        },
        onValueChangeFinished = {
            dragging = false
            if (durationMs > 0L) onSeekTo((dragFraction * durationMs).toLong())
        },
        colors = SliderDefaults.colors(
            thumbColor = colors.text1,
            activeTrackColor = colors.accent,
            inactiveTrackColor = colors.surface3,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = formatMs(if (dragging) (dragFraction * durationMs).toLong() else positionMs),
            color = colors.text3,
            fontSize = 11.5.sp,
        )
        Text(
            text = formatMs(durationMs),
            color = colors.text3,
            fontSize = 11.5.sp,
        )
    }
}

@Composable
fun FullPlayerLyricSheet(
    visible: Boolean,
    skin: AppSkin,
    track: Track?,
    coverUrl: String,
    isPlaying: Boolean,
    positionMsFlow: StateFlow<Long>,
    durationMsFlow: StateFlow<Long>,
    playMode: PlayMode,
    isLiked: Boolean,
    lyrics: List<LyricLine>,
    activeLyricIndex: Int,
    onDismiss: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onCycleMode: () -> Unit,
    onToggleLike: () -> Unit,
    onAddToCollection: () -> Unit,
    onDownload: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    val colors = LocalMusicColors.current
    var lyricFocusMode by remember { mutableStateOf(false) }

    BackHandler(enabled = visible) {
        if (lyricFocusMode) {
            lyricFocusMode = false
        } else {
            onDismiss()
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(
            initialOffsetY = { it / 2 },
            animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
        ) + fadeIn(),
        exit = slideOutVertically(
            targetOffsetY = { it / 2 },
            animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMedium),
        ) + fadeOut(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
        ) {
            SkinAmbientBackdrop(skin = skin)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.bg.copy(alpha = 0.72f)),
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 10.dp),
            ) {
                // Top bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        onClick = onDismiss,
                        shape = CircleShape,
                        color = colors.surface2,
                        border = BorderStroke(1.dp, colors.hairline),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "收起",
                            tint = colors.text1,
                            modifier = Modifier.padding(8.dp).size(22.dp),
                        )
                    }

                    Text(
                        text = track?.let { "${it.sourceLabel.ifBlank { it.source }} · ${it.ext.uppercase()}" } ?: "MusicDL Studio",
                        color = colors.text3,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                    )

                    // Right spacer to keep top source label perfectly centered
                    Spacer(Modifier.size(38.dp))
                }

                Spacer(Modifier.height(14.dp))

                // Artwork <-> Full Lyrics Area with silky spring scale + crossfade morph
                AnimatedContent(
                    targetState = lyricFocusMode,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    transitionSpec = {
                        (fadeIn(tween(260)) + scaleIn(
                            initialScale = if (targetState) 0.94f else 1.04f,
                            animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow),
                        )) togetherWith (fadeOut(tween(190)) + scaleOut(
                            targetScale = if (targetState) 1.04f else 0.94f,
                            animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMedium),
                        ))
                    },
                    label = "coverLyricSwitch",
                ) { inLyricsMode ->
                    if (!inLyricsMode) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            // Balanced Apple Music style: breathing rounded square cover + synced lyric preview
                            val coverScale by animateFloatAsState(
                                targetValue = if (isPlaying) 1f else 0.91f,
                                animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessLow),
                                label = "coverScale",
                            )

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1.05f),
                                contentAlignment = Alignment.Center,
                            ) {
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth(0.76f)
                                        .aspectRatio(1f)
                                        .scale(coverScale),
                                    shape = RoundedCornerShape(24.dp),
                                    color = colors.panelBg,
                                    border = BorderStroke(1.dp, colors.hairline),
                                    shadowElevation = 18.dp,
                                    onClick = { lyricFocusMode = true },
                                ) {
                                    Box(
                                        modifier = Modifier.fillMaxSize(),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.MusicNote,
                                            contentDescription = null,
                                            tint = colors.text3,
                                            modifier = Modifier.size(72.dp),
                                        )
                                        if (coverUrl.isNotBlank()) {
                                            AsyncImage(
                                                model = coverUrl,
                                                contentDescription = track?.songName,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                    }
                                }
                            }

                            Spacer(Modifier.height(12.dp))

                            // Compact live synced lyrics right below cover (tap anywhere to enter full lyrics)
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(104.dp),
                            ) {
                                SyncedLyricList(
                                    lyrics = lyrics,
                                    activeIndex = activeLyricIndex,
                                    compact = true,
                                    onSeekTo = { lyricFocusMode = true },
                                    onTapEmpty = { lyricFocusMode = true },
                                )
                            }
                        }
                    } else {
                        // Full Immersive Scrolling Lyrics (tap lyric text to seek, tap blank area to return to album cover)
                        Box(modifier = Modifier.fillMaxSize()) {
                            SyncedLyricList(
                                lyrics = lyrics,
                                activeIndex = activeLyricIndex,
                                compact = false,
                                onSeekTo = onSeekTo,
                                onTapEmpty = { lyricFocusMode = false },
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Song Title & Quick Actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track?.songName ?: "未在播放",
                            color = colors.text1,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = track?.singers ?: "-",
                            color = colors.text2,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val likeScale by animateFloatAsState(
                        targetValue = if (isLiked) 1.16f else 1.0f,
                        animationSpec = spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium),
                        label = "likeScale",
                    )
                    IconButton(onClick = onToggleLike) {
                        Icon(
                            imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = "喜欢",
                            tint = if (isLiked) colors.accent else colors.text2,
                            modifier = Modifier.scale(likeScale),
                        )
                    }
                    IconButton(onClick = onAddToCollection) {
                        Icon(
                            imageVector = Icons.Rounded.CreateNewFolder,
                            contentDescription = "收藏夹",
                            tint = colors.text2,
                        )
                    }
                    IconButton(onClick = onDownload) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = "下载到本地",
                            tint = colors.text2,
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                // Seek Slider (isolated recomposition scope so 240ms ticks only update the bar)
                FullPlayerSeekBar(
                    positionMsFlow = positionMsFlow,
                    durationMsFlow = durationMsFlow,
                    onSeekTo = onSeekTo,
                )

                Spacer(Modifier.height(10.dp))

                // Transport Controls
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onCycleMode) {
                        val icon = when (playMode) {
                            PlayMode.LOOP -> Icons.Rounded.Repeat
                            PlayMode.SINGLE -> Icons.Rounded.RepeatOne
                            PlayMode.SHUFFLE -> Icons.Rounded.Shuffle
                        }
                        Icon(
                            imageVector = icon,
                            contentDescription = playMode.label,
                            tint = if (playMode == PlayMode.LOOP) colors.text2 else colors.accent,
                            modifier = Modifier.size(22.dp),
                        )
                    }

                    IconButton(onClick = onPrev, modifier = Modifier.size(48.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.SkipPrevious,
                            contentDescription = "上一首",
                            tint = colors.text1,
                            modifier = Modifier.size(34.dp),
                        )
                    }

                    val playBtnScale by animateFloatAsState(
                        targetValue = if (isPlaying) 1.05f else 0.98f,
                        animationSpec = spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium),
                        label = "playBtnScale",
                    )
                    Surface(
                        onClick = onTogglePlay,
                        shape = CircleShape,
                        color = colors.playButtonBg,
                        shadowElevation = 10.dp,
                        modifier = Modifier
                            .size(64.dp)
                            .scale(playBtnScale),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = "播放/暂停",
                                tint = colors.playButtonIcon,
                                modifier = Modifier.size(34.dp),
                            )
                        }
                    }

                    IconButton(onClick = onNext, modifier = Modifier.size(48.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.SkipNext,
                            contentDescription = "下一首",
                            tint = colors.text1,
                            modifier = Modifier.size(34.dp),
                        )
                    }

                    IconButton(onClick = onOpenQueue) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
                            contentDescription = "播放队列",
                            tint = colors.text2,
                            modifier = Modifier.size(23.dp),
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun SyncedLyricList(
    lyrics: List<LyricLine>,
    activeIndex: Int,
    compact: Boolean,
    onSeekTo: (Long) -> Unit,
    onTapEmpty: () -> Unit,
) {
    val colors = LocalMusicColors.current
    val listState = rememberLazyListState()
    val emptyInteraction = remember { MutableInteractionSource() }

    if (lyrics.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(interactionSource = emptyInteraction, indication = null, onClick = onTapEmpty),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (compact) "点击封面查看歌词" else "当前歌曲暂无同步歌词（点击空白返回封面）",
                color = colors.text3,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
            )
        }
        return
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .clickable(interactionSource = emptyInteraction, indication = null, onClick = onTapEmpty),
    ) {
        val verticalPad = if (compact) {
            34.dp
        } else {
            (maxHeight / 2 - 22.dp).coerceAtLeast(24.dp)
        }

        LaunchedEffect(activeIndex, lyrics.size, compact) {
            if (activeIndex in lyrics.indices) {
                listState.animateScrollToItem(index = activeIndex, scrollOffset = 0)
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .clickable(interactionSource = emptyInteraction, indication = null, onClick = onTapEmpty),
            contentPadding = PaddingValues(
                top = verticalPad,
                bottom = verticalPad,
                start = 12.dp,
                end = 12.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            itemsIndexed(lyrics) { idx, line ->
                val distance = if (activeIndex < 0) 2 else abs(idx - activeIndex)
                val isActive = idx == activeIndex
                val targetAlpha = when {
                    isActive -> 1f
                    distance == 1 -> 0.56f
                    distance == 2 -> 0.34f
                    else -> 0.22f
                }
                val animAlpha by animateFloatAsState(targetValue = targetAlpha, label = "lAlpha")
                val targetScale = if (isActive) 1.05f else 0.96f
                val animScale by animateFloatAsState(
                    targetValue = targetScale,
                    animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
                    label = "lScale",
                )

                // Full-width row catches taps on left/right blank margins -> returns to album cover;
                // only tapping directly on the lyric text itself triggers seek.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(interactionSource = emptyInteraction, indication = null, onClick = onTapEmpty),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = line.text,
                        color = if (isActive) colors.text1 else colors.text2,
                        fontSize = when {
                            compact && isActive -> 15.5.sp
                            compact -> 13.5.sp
                            isActive -> 22.sp
                            else -> 18.sp
                        },
                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                        lineHeight = if (compact) 21.sp else 30.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .wrapContentWidth()
                            .scale(animScale)
                            .alpha(animAlpha)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onSeekTo(line.timeMs) }
                            .padding(horizontal = 10.dp, vertical = 3.dp),
                    )
                }
            }
        }
    }
}
