// SPDX-License-Identifier: GPL-3.0-only
package com.hongguo.tv

import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.hongguo.account.AccountSessionStatus
import com.hongguo.account.AccountViewModel
import com.hongguo.android.*
import com.hongguo.android.danmaku.DanmakuOverlay
import com.hongguo.android.danmaku.DanmakuPrefs
import com.hongguo.api.service.Stream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val homeChannels = listOf(
    HomeFeed.GUESS to "推荐",
    HomeFeed.RECOMMEND to "热度",
    HomeFeed.LIVE_ACTION to "真人剧",
    HomeFeed.COMIC to "漫剧",
)

private class TvPreview {
    var player by mutableStateOf<ExoPlayer?>(null)
    var detail by mutableStateOf<DramaDetail?>(null)
    var rendered by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var ended by mutableStateOf(false)
    var playing by mutableStateOf(false)
    var durationMs by mutableStateOf(0L)
    var muted by mutableStateOf(true)
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun tvPreview(
    card: DramaCard?,
    model: HongguoViewModel,
    retry: Int,
    quality: String = "",
    speed: Float = 1f,
    startMuted: Boolean = true,
    debounceMs: Long = 450L,
    useHomePreload: Boolean = false,
): TvPreview {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateFlow.collectAsState()
    val active = card != null && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val preview = remember(card?.id, active, retry, quality) { TvPreview() }
    LaunchedEffect(preview) {
        if (card == null || !active) return@LaunchedEffect
        // Debounce slightly longer so fast D-pad browsing along the poster rail stays buttery smooth.
        delay(debounceMs)
        var video: PreparedVideo? = null
        var pinnedPath: String? = null
        var source: VideoSourceHandle? = null
        var player: ExoPlayer? = null
        var watchTime: WatchTimeBinding? = null
        try {
            val prepared = (if (useHomePreload) model.takeHomePlaybackPreview(card, quality) else null)
                ?: model.preparePreviewEpisode(card, resume = null, quality = quality)
            val (detail, media) = prepared
            video = media
            if (media.session == null && media.path.isNotBlank()) {
                Stream.pin(media.path)
                pinnedPath = media.path
            }
            val handle = videoSourceHandleFor(media)
            source = handle
            val control = DefaultLoadControl.Builder().setBufferDurationsMs(3_000, 15_000, 500, 1_000)
                .setTargetBufferBytes(6 * 1024 * 1024).setPrioritizeTimeOverSizeThresholds(true).build()
            val created = createVideoPlayer(context, control)
            player = created
            watchTime = WatchTimeBinding(model.watchTimeTracker, created, lifecycle, Lifecycle.State.RESUMED)
            val failure = CompletableDeferred<Unit>()
            preview.muted = startMuted
            created.volume = if (startMuted) 0f else 1f
            created.addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() { preview.rendered = true }
                override fun onIsPlayingChanged(isPlaying: Boolean) { preview.playing = isPlaying }
                override fun onPlaybackStateChanged(state: Int) {
                    preview.ended = state == Player.STATE_ENDED
                    preview.playing = created.isPlaying
                    if (state == Player.STATE_READY) {
                        val duration = created.duration
                        if (duration > 0) preview.durationMs = duration
                    }
                }
                override fun onPlayerError(error: PlaybackException) { failure.complete(Unit) }
            })
            created.setMediaSource(handle.mediaSource)
            preview.detail = detail
            preview.player = created
            created.prepare()
            created.play()
            failure.await()
            preview.failed = true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            preview.failed = true
        } finally {
            watchTime?.close()
            preview.rendered = false
            preview.playing = false
            preview.ended = false
            preview.durationMs = 0L
            preview.player = null
            runCatching { source?.cancelActiveReads() }
            player?.release()
            video?.session?.close()
            pinnedPath?.let { Stream.unpin(it) }
        }
    }
    LaunchedEffect(preview.player, speed) {
        preview.player?.setPlaybackSpeed(speed.coerceIn(PlaybackSpeedRange))
    }
    LaunchedEffect(preview.player, startMuted) {
        preview.muted = startMuted
        preview.player?.volume = if (startMuted) 0f else 1f
    }
    return preview
}

// Only public title/summary text is available in a card. Keep the original order for an equal match.
private fun terms(card: DramaCard): Set<String> =
    (card.title + " " + card.summary.take(180)).split(Regex("[^\\p{L}\\p{N}]+"))
        .flatMap { word -> if (word.length > 1) word.windowed(2) else emptyList() }.toSet()

@Composable
internal fun TvHome(
    state: HongguoUiState,
    model: HongguoViewModel,
    entryFocus: FocusRequester,
    @Suppress("UNUSED_PARAMETER") focusRail: (() -> Unit)? = null,
) {
    val application = LocalContext.current.applicationContext as HongguoApplication
    val account by application.accountRepository.state.collectAsStateWithLifecycle()
    val owner = account.profile?.id?.takeIf { account.sessionStatus == AccountSessionStatus.LOGGED_IN }.orEmpty()
    HomeChannelContent(state, owner) { HomeChannel(state, model, entryFocus) }
}

@Composable
private fun HomeChannel(state: HongguoUiState, model: HongguoViewModel, entryFocus: FocusRequester) {
    val feed = state.home
    var index by rememberSaveable { mutableIntStateOf(0) }
    var cursor by rememberSaveable { mutableStateOf("") }
    var continueMode by rememberSaveable { mutableStateOf(false) }
    var hidden by rememberSaveable(stateSaver = listSaver(save = { it }, restore = { it })) {
        mutableStateOf(emptyList<String>())
    }
    var preferred by rememberSaveable { mutableStateOf("") }
    var homeChooser by remember { mutableStateOf(false) }
    var homePanel by remember { mutableStateOf("") }
    var clockText by remember { mutableStateOf("") }
    val selectedTabFocus = remember { FocusRequester() }
    val qualityFocus = remember { FocusRequester() }
    var homeEntryFocusHandled by remember { mutableStateOf(false) }
    val account: AccountViewModel = viewModel()
    val dramaFocus = remember { DramaFocusTracker() }
    val playMode = state.homeMode == HomeMode.PLAY && !continueMode

    val visible = remember(feed.items, hidden) { feed.items.filterNot { it.id in hidden } }
    val ordered = remember(visible, preferred) {
        val source = visible.indexOfFirst { it.id == preferred }
        if (source < 0) visible else {
            val favorites = terms(visible[source])
            val tail = visible.drop(source + 1)
            val score = tail.associate { card -> card.id to terms(card).count { it in favorites } }
            visible.take(source + 1) + tail.sortedByDescending { score.getValue(it.id) }
        }
    }
    val current = ordered.indexOfFirst { it.id == cursor }.takeIf { it >= 0 }
        ?: index.coerceIn(0, ordered.lastIndex.coerceAtLeast(0))
    val card = ordered.getOrNull(current)

    var retry by remember(card?.id) { mutableIntStateOf(0) }
    val preview = tvPreview(
        card = card.takeIf { state.selectedCard == null && !state.playerOpen },
        model = model,
        retry = retry,
        quality = if (playMode) state.playbackQuality else "",
        speed = if (playMode) state.playbackSpeed else 1f,
        startMuted = !playMode,
        debounceMs = if (playMode) 0L else 450L,
        useHomePreload = playMode,
    )
    val railFocused by rememberUpdatedState(LocalRailFocused.current)
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val railListState = rememberLazyListState()

    LaunchedEffect(card != null, windowFocused, playMode, railFocused) {
        if (card == null || !windowFocused || railFocused || homeEntryFocusHandled) return@LaunchedEffect
        withFrameNanos { }
        if (runCatching { entryFocus.requestFocus() }.getOrDefault(false)) homeEntryFocusHandled = true
    }
    LaunchedEffect(current, ordered.size, feed.hasMore, feed.error) {
        if (current >= ordered.size - 4 && feed.hasMore && feed.error == null) model.loadMoreHome()
    }
    LaunchedEffect(state.history.isEmpty()) {
        if (state.history.isEmpty()) continueMode = false
    }
    LaunchedEffect(card?.id) {
        if (homeChooser) homeChooser = false
    }
    LaunchedEffect(Unit) {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) {
            clockText = fmt.format(Date())
            delay(15_000L)
        }
    }
    val upcomingCards = remember(ordered, current, playMode) {
        if (playMode && current in ordered.indices) ordered.drop(current + 1).take(2) else emptyList()
    }
    val playbackStarted = preview.rendered || preview.playing
    LaunchedEffect(playMode, playbackStarted, card?.id, upcomingCards.map { it.id }, state.playbackQuality) {
        if (!playMode) {
            model.clearHomePlaybackPreloads()
            return@LaunchedEffect
        }
        if (card == null || !playbackStarted) return@LaunchedEffect
        model.cacheHomePlayback(upcomingCards, card.id, state.playbackQuality)
    }
    DisposableEffect(Unit) {
        onDispose { model.clearHomePlaybackPreloads() }
    }

    fun selectCardAt(target: Int): Boolean {
        if (target !in ordered.indices) return false
        index = target
        cursor = ordered[target].id
        return true
    }

    fun stepCard(delta: Int): Boolean {
        val moved = selectCardAt(current + delta)
        if (!moved && delta > 0 && feed.hasMore && feed.error == null) model.loadMoreHome()
        return moved
    }

    fun shuffleFeed() {
        continueMode = false
        index = 0
        cursor = ""
        model.refreshHome()
    }

    fun togglePreviewPlayback() {
        if (preview.failed) {
            retry++
            return
        }
        val player = preview.player ?: return
        if (preview.ended) {
            player.seekTo(0)
            player.play()
        } else if (player.isPlaying) {
            player.pause()
        } else {
            player.play()
        }
    }

    LaunchedEffect(playMode, preview.ended, card?.id, ordered.size) {
        if (playMode && preview.ended && card != null) {
            stepCard(1)
        }
    }

    fun playCard(targetCard: DramaCard) {
        if (targetCard.id == card?.id) {
            val list = preview.detail?.episodes.orEmpty()
            val ep = if (preview.ended && list.size > 1) list[1] else list.firstOrNull()
            if (ep != null && preview.rendered) {
                model.playFromPreview(
                    targetCard, ep,
                    if (preview.ended) 0 else preview.player?.currentPosition?.coerceAtLeast(0) ?: 0,
                )
                return
            }
        }
        model.playDrama(targetCard)
    }

    DramaBackToTabHandler(dramaFocus) { runCatching { selectedTabFocus.requestFocus() } }
    CompositionLocalProvider(LocalDramaFocusTracker provides dramaFocus) {
    Box(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .focusGroup()
                .testTag("tv_home"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Top Channel Strip + Continue Watching + Refresh
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                homeChannels.forEachIndexed { idx, (channel, title) ->
                    val selected = !continueMode && channel == state.homeFeed
                    val target = if (card == null && state.homeFeed == channel) Modifier.focusRequester(entryFocus) else Modifier
                    TvChip(
                        label = title,
                        selected = selected,
                        onClick = {
                            continueMode = false
                            model.selectHomeFeed(channel)
                        },
                        modifier = target.then(if (selected) Modifier.focusRequester(selectedTabFocus) else Modifier),
                    )
                }
                if (state.history.isNotEmpty()) {
                    TvChip(
                        label = "继续观看",
                        selected = continueMode,
                        badge = "${state.history.size}",
                        onClick = { continueMode = !continueMode },
                        modifier = Modifier
                            .then(if (continueMode) Modifier.focusRequester(selectedTabFocus) else Modifier)
                            .testTag("tv_feed_continue"),
                    )
                }
                Spacer(Modifier.weight(1f))
                TvButton(
                    label = if (state.homeMode == HomeMode.PLAY) "切换浏览" else "切换播放",
                    onClick = {
                        model.setHomeMode(
                            if (state.homeMode == HomeMode.PLAY) HomeMode.BROWSE else HomeMode.PLAY,
                        )
                    },
                    modifier = Modifier.testTag("tv_feed_mode_toggle"),
                    icon = AppIcons.SwapHoriz,
                    compact = true,
                )
                TvButton(
                    label = "换一批",
                    onClick = { shuffleFeed() },
                    enabled = !feed.loading,
                    icon = AppIcons.Refresh,
                    compact = true,
                )
            }

            if (playMode && card != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("tv_home_play_mode"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(top = 4.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxHeight()
                                .aspectRatio(16f / 9f)
                                .clipToBounds()
                                .testTag("tv_home_player_area"),
                        ) {
                            val previewDetail = preview.detail
                            val previewPlayer = preview.player
                            val band = maxHeight * DanmakuPrefs.coverageFraction(state.danmaku.coverage)
                            val previewEpisode = previewDetail?.episodes?.firstOrNull()
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black),
                            ) {
                                PreviewStage(
                                    card = card,
                                    preview = preview,
                                    modifier = Modifier.fillMaxSize(),
                                    fitVideo = true,
                                    framed = false,
                                    showBadge = false,
                                    showBottomScrim = false,
                                    showCoverWhenLoading = false,
                                )
                                if (state.danmaku.enabled && preview.rendered && preview.durationMs > 0 &&
                                    previewPlayer != null && previewDetail != null && previewEpisode != null
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(band)
                                            .clipToBounds(),
                                    ) {
                                        DanmakuOverlay(
                                            previewDetail.id,
                                            previewEpisode.id,
                                            preview.durationMs,
                                            previewPlayer,
                                            state.danmaku,
                                            bandHeightPx = with(LocalDensity.current) { band.toPx() },
                                            clipToBand = true,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                }
                                // Clicking the picture is equivalent to pressing 观看正片.
                                Box(
                                    Modifier
                                        .fillMaxSize()
                                        .pointerInput(card.id) {
                                            detectTapGestures { playCard(card) }
                                        }
                                        .testTag("tv_home_player_surface"),
                                )
                            }
                        }
                        BoxWithConstraints(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .padding(start = 12.dp)
                                .testTag("tv_home_player_info"),
                        ) {
                            val previewDetail = preview.detail
                            val title = card.title.trim()
                            val totalEpisodes = previewDetail?.episodes?.size?.takeIf { it > 0 } ?: card.episodeCount
                            val maxTitleChars = (((maxHeight - 54.dp).value) / 22f).toInt().coerceIn(1, 60)
                            val displayTitle = if (title.length <= maxTitleChars) {
                                title
                            } else {
                                title.take((maxTitleChars - 1).coerceAtLeast(1)) + "…"
                            }
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Top,
                                ) {
                                    displayTitle.forEach { ch ->
                                        Text(
                                            text = ch.toString(),
                                            color = Color.White,
                                            fontSize = 20.sp,
                                            lineHeight = 22.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                                Column(
                                    modifier = Modifier.padding(bottom = 2.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    if (totalEpisodes > 0) {
                                        Text(
                                            text = "全 $totalEpisodes 集",
                                            color = TvPalette.Muted,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                    Text(
                                        text = clockText,
                                        color = Color.White.copy(alpha = 0.85f),
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                            .testTag("tv_home_play_controls"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val playLabel = when {
                                preview.failed -> "重试"
                                preview.player == null -> "加载中"
                                preview.ended -> "播放"
                                preview.playing -> "暂停"
                                else -> "播放"
                            }
                            val playIcon = when {
                                preview.failed -> AppIcons.Refresh
                                preview.playing && !preview.ended -> AppIcons.Pause
                                else -> AppIcons.PlayFilled
                            }
                            TvButton(
                                label = playLabel,
                                onClick = { togglePreviewPlayback() },
                                modifier = Modifier.testTag("tv_home_play_toggle"),
                                enabled = preview.failed || preview.player != null,
                                icon = playIcon,
                                compact = true,
                                dense = true,
                            )
                            TvButton(
                                label = "换一批",
                                onClick = { shuffleFeed() },
                                modifier = Modifier.testTag("tv_home_shuffle"),
                                enabled = !feed.loading,
                                icon = AppIcons.Refresh,
                                compact = true,
                                dense = true,
                            )
                            TvButton(
                                label = "上一部",
                                onClick = { stepCard(-1) },
                                modifier = Modifier.testTag("tv_home_previous"),
                                enabled = current > 0,
                                icon = AppIcons.ChevronLeft,
                                compact = true,
                                dense = true,
                            )
                            TvButton(
                                label = "观看正片",
                                onClick = { playCard(card) },
                                modifier = Modifier.testTag("tv_home_play"),
                                primary = true,
                                icon = AppIcons.PlayFilled,
                                compact = true,
                                dense = true,
                            )
                            TvButton(
                                label = "下一部",
                                onClick = { stepCard(1) },
                                modifier = Modifier
                                    .focusRequester(entryFocus)
                                    .testTag("tv_home_next"),
                                enabled = current < ordered.lastIndex,
                                trailingIcon = AppIcons.ChevronRight,
                                compact = true,
                                dense = true,
                            )
                            TvButton(
                                label = "详情",
                                onClick = { model.openDrama(card) },
                                modifier = Modifier.testTag("tv_home_detail"),
                                icon = AppIcons.Info,
                                compact = true,
                                dense = true,
                            )
                            TvButton(
                                label = "选集",
                                onClick = {
                                    if (preview.detail != null) homeChooser = true else playCard(card)
                                },
                                modifier = Modifier.testTag("tv_home_episodes"),
                                icon = AppIcons.FormatListBulleted,
                                compact = true,
                                dense = true,
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TvButton(
                                label = speedLabel(state.playbackSpeed),
                                onClick = { homePanel = "倍速" },
                                modifier = Modifier.testTag("tv_home_speed"),
                                compact = true,
                                dense = true,
                            )
                            TvButton(
                                label = qualityLabel(state.playbackQuality),
                                onClick = { homePanel = "画质" },
                                modifier = Modifier.testTag("tv_home_quality"),
                                compact = true,
                                dense = true,
                            )
                            TvButton(
                                label = "弹幕",
                                onClick = { homePanel = "弹幕" },
                                modifier = Modifier.testTag("tv_home_danmaku"),
                                selected = state.danmaku.enabled,
                                icon = AppIcons.Subtitles,
                                compact = true,
                                dense = true,
                            )
                            val favorited = state.chaseFavorites.any { it.entry.card.id == card.id }
                            TvButton(
                                label = if (favorited) "已收藏" else "收藏",
                                onClick = { model.toggleFavorite(card) },
                                modifier = Modifier.testTag("tv_home_favorite"),
                                selected = favorited,
                                icon = if (favorited) AppIcons.StarFilled else AppIcons.Star,
                                compact = true,
                                dense = true,
                            )
                        }
                    }
                }
            } else if (card == null) {
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (feed.loading || !feed.loaded) {
                        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp, color = TvPalette.Peach)
                    }
                    Text(
                        when {
                            feed.loading || !feed.loaded -> "正在加载精选剧集…"
                            feed.error != null -> feed.error
                            else -> "这批推荐已看完"
                        },
                        color = TvPalette.Muted,
                        fontSize = 16.sp,
                    )
                    if (!feed.loading) {
                        TvButton(
                            label = "重新加载",
                            onClick = { index = 0; cursor = ""; hidden = emptyList(); model.refreshHome() },
                            primary = true,
                            icon = AppIcons.Refresh,
                        )
                    }
                }
            } else {
                // Spotlight Hero Stage: Left portrait first-episode live preview + Right metadata & actions
                Row(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(26.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PreviewStage(
                        card = card,
                        preview = preview,
                        modifier = Modifier
                            .fillMaxHeight()
                            .aspectRatio(0.72f),
                    )

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val channelName = homeChannels.firstOrNull { it.first == state.homeFeed }?.second ?: "精选"
                        val meta = buildList {
                            add(channelName)
                            if (card.episodeCount > 0) add("全 ${card.episodeCount} 集")
                            if (ordered.isNotEmpty()) add("第 ${current + 1} / ${ordered.size} 部")
                        }.joinToString(" · ")
                        Text(meta, fontSize = 14.sp, lineHeight = 18.sp, color = TvPalette.Peach, fontWeight = FontWeight.SemiBold)

                        Text(
                            text = card.title,
                            color = Color.White,
                            fontSize = 26.sp,
                            lineHeight = 31.sp,
                            fontWeight = FontWeight.Bold,
                            minLines = 1,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )

                        Text(
                            text = card.summary,
                            fontSize = 14.sp,
                            lineHeight = 19.sp,
                            minLines = 4,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                            color = Color(0xFFD5CDD0),
                        )

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TvButton(
                                label = "观看正片",
                                onClick = { playCard(card) },
                                modifier = Modifier.testTag("tv_feed_play"),
                                primary = true,
                                icon = AppIcons.PlayFilled,
                            )
                            TvButton(
                                label = "剧集详情",
                                onClick = { model.openDrama(card) },
                                modifier = Modifier.testTag("tv_feed_detail"),
                                icon = AppIcons.Info,
                            )
                            if (preview.failed) {
                                TvButton("重试试看", { retry++ }, icon = AppIcons.Refresh, compact = true)
                            } else if (preview.player != null) {
                                val player = preview.player
                                TvButton(
                                    label = if (preview.muted) "开启声音" else "静音",
                                    onClick = {
                                        preview.muted = !preview.muted
                                        player?.volume = if (preview.muted) 0f else 1f
                                    },
                                    icon = if (preview.muted) AppIcons.VolumeOff else AppIcons.VolumeUp,
                                    compact = true,
                                )
                            }
                            if (state.homeFeed == HomeFeed.GUESS) {
                                TvButton(
                                    label = if (preferred == card.id) "已偏好" else "多看这类",
                                    onClick = {
                                        cursor = card.id
                                        preferred = if (preferred == card.id) "" else card.id
                                    },
                                    selected = preferred == card.id,
                                    icon = if (preferred == card.id) AppIcons.StarFilled else AppIcons.Star,
                                    compact = true,
                                )
                                TvButton(
                                    label = "不感兴趣",
                                    onClick = {
                                        if (preferred == card.id) preferred = ""
                                        cursor = (ordered.getOrNull(current + 1) ?: ordered.getOrNull(current - 1))?.id.orEmpty()
                                        hidden = (hidden + card.id).takeLast(540)
                                        index = current.coerceAtMost((ordered.size - 2).coerceAtLeast(0))
                                    },
                                    compact = true,
                                )
                            }
                        }
                    }
                }

                // Bottom Horizontal Poster Rail (Browse smoothly with Left/Right; OK plays directly!)
                // Keep top spacing compact; only the gap below the title row is enlarged, and the
                // whole rail is visually shifted down via offset so the hero buttons keep their height.
                Column(
                    modifier = Modifier.offset(y = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = if (continueMode) "继续观看" else "精选剧集",
                            color = Color.White,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = if (continueMode) "按确认键续播上次进度" else "←/→ 横向选片并自动试看 · OK 立即播放 · ↑ 舞台操作 · 菜单键 侧栏",
                            color = TvPalette.Muted,
                            fontSize = 12.5.sp,
                            maxLines = 1,
                        )
                    }

                    if (continueMode) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                            modifier = Modifier.fillMaxWidth().height(226.dp),
                        ) {
                            itemsIndexed(state.history.take(12), key = { _, e -> e.card.id }) { idx, entry ->
                                val progressFraction = when {
                                    entry.seriesCompleted -> 1f
                                    entry.card.episodeCount > 0 && entry.episodeIndex > 0 ->
                                        (entry.episodeIndex / entry.card.episodeCount.toFloat()).coerceIn(0.06f, 1f)
                                    else -> 0.15f
                                }
                                val sub = entry.completedCaption ?: if (entry.episodeIndex > 0) {
                                    "第 ${entry.episodeIndex} 集 · ${libraryPositionLabel(entry.positionMs)}"
                                } else {
                                    null
                                }
                                TvPosterCard(
                                    card = entry.card,
                                    onClick = { model.openLibrary(entry) },
                                    modifier = Modifier.width(106.dp),
                                    subtitle = sub,
                                    progress = progressFraction,
                                    compactText = true,
                                )
                            }
                        }
                    } else {
                        LazyRow(
                            state = railListState,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                            modifier = Modifier.fillMaxWidth().height(226.dp),
                        ) {
                            itemsIndexed(ordered, key = { _, item -> item.id }) { idx, item ->
                                val isCurrent = idx == current
                                TvPosterCard(
                                    card = item,
                                    onClick = { playCard(item) },
                                    modifier = Modifier
                                        .width(106.dp)
                                        .then(if (isCurrent) Modifier.focusRequester(entryFocus) else Modifier),
                                    activeSpotlight = isCurrent,
                                    compactText = true,
                                    onFocused = {
                                        if (idx != current) {
                                            index = idx
                                            cursor = item.id
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    }

    if (homeChooser && card != null && preview.detail != null) {
        val chooserDetail = preview.detail!!
        TvEpisodeChooser(
            state = state.copy(detail = chooserDetail, episodePosition = 0, selectedCard = card),
            account = account,
            dismiss = { homeChooser = false },
            select = { index ->
                homeChooser = false
                chooserDetail.episodes.getOrNull(index)?.let { episode ->
                    model.playFromPreview(card, episode, 0L, chooserDetail)
                }
            },
            playSeason = { _, _ ->
                homeChooser = false
                model.playDrama(card)
            },
        )
    }

    if (homePanel == "倍速") {
        TvSpeedDialog(state.playbackSpeed, model::setPlaybackSpeed) { homePanel = "" }
    }
    if (homePanel == "画质") {
        TvSideSheet(
            title = "画质选择",
            onDismiss = { homePanel = "" },
            subtitle = "切换后立即重新试看当前剧集",
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(2.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                tvQualities.forEach { quality ->
                    val currentQuality = state.playbackQuality == quality
                    TvSettingRow(
                        title = qualityLabel(quality),
                        value = if (currentQuality) "当前" else "切换",
                        activeValue = currentQuality,
                        onClick = {
                            model.setDefaultPlaybackQuality(quality)
                            homePanel = ""
                        },
                        modifier = if (currentQuality) Modifier.focusRequester(qualityFocus) else Modifier,
                    )
                }
            }
            LaunchedEffect(Unit) {
                repeat(8) {
                    withFrameNanos { }
                    if (runCatching { qualityFocus.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
                }
            }
        }
    }
    if (homePanel == "弹幕") {
        TvSideSheet(
            title = "弹幕设置",
            onDismiss = { homePanel = "" },
            subtitle = "方向键即时调整，首页试看同步生效",
        ) {
            TvDanmakuSettingsPanel(state.danmaku, model::setDanmaku)
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun PreviewStage(
    card: DramaCard,
    preview: TvPreview,
    modifier: Modifier,
    fitVideo: Boolean = false,
    framed: Boolean = true,
    showBadge: Boolean = true,
    showBottomScrim: Boolean = true,
    showCoverWhenLoading: Boolean = true,
) {
    val shape = RoundedCornerShape(14.dp)
    val stageModifier = if (framed) {
        modifier
            .clip(shape)
            .background(Color(0xFF0E0D10))
            .border(1.dp, Color(0x24FFFFFF), shape)
    } else {
        modifier.background(Color.Black)
    }
    Box(
        stageModifier,
        contentAlignment = Alignment.Center,
    ) {
        if (!preview.rendered && showCoverWhenLoading) {
            AsyncImage(
                model = card.cover,
                contentDescription = card.title,
                modifier = Modifier.fillMaxSize(),
                contentScale = if (fitVideo) ContentScale.Fit else ContentScale.Crop,
            )
        }
        val mediaPlayer = preview.player
        if (mediaPlayer != null) {
            AndroidView(
                factory = { context ->
                    PlayerView(context).apply {
                        useController = false
                        resizeMode = if (fitVideo) AspectRatioFrameLayout.RESIZE_MODE_FIT else AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                        isFocusable = false
                        isClickable = false
                    }
                },
                update = { view ->
                    view.resizeMode = if (fitVideo) AspectRatioFrameLayout.RESIZE_MODE_FIT else AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    view.alpha = if (preview.rendered) 1f else 0f
                    view.player = mediaPlayer
                },
                onRelease = { it.player = null },
                modifier = Modifier.fillMaxSize().testTag("tv_feed_video"),
            )
        }
        if (showBottomScrim) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(48.dp)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f)))),
            )
        }
        if (showBadge) {
            val badgeText = when {
                preview.failed -> "试看暂不可用"
                preview.rendered -> "${if (preview.muted) "静音" else "有声"}·第1集"
                else -> "准备试看…"
            }
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .widthIn(max = 156.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xC0121016))
                    .border(1.dp, TvPalette.Line, RoundedCornerShape(999.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (preview.failed) TvPalette.Dim else if (preview.rendered) Color(0xFFFF5A42) else TvPalette.Peach),
                )
                Text(
                    badgeText,
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
