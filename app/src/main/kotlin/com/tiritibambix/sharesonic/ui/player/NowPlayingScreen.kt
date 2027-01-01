package com.tiritibambix.sharesonic.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import coil.compose.AsyncImage
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.data.api.models.EntryDto
import com.tiritibambix.sharesonic.ui.autodj.AutoDjButton
import com.tiritibambix.sharesonic.ui.components.FrostedConfirmDialog
import com.tiritibambix.sharesonic.ui.components.FrostedPlaylistPicker
import com.tiritibambix.sharesonic.ui.components.FrostedShareExpiryDialog
import com.tiritibambix.sharesonic.ui.components.FrostedTextPromptDialog
import com.tiritibambix.sharesonic.ui.theme.textPrimary
import com.tiritibambix.sharesonic.ui.theme.textSecondary
import com.tiritibambix.sharesonic.utils.LocalIsTV
import com.tiritibambix.sharesonic.utils.TvCircleShape
import com.tiritibambix.sharesonic.utils.TvInitialFocus
import com.tiritibambix.sharesonic.utils.TvListFocus
import com.tiritibambix.sharesonic.utils.TvPillShape
import com.tiritibambix.sharesonic.utils.TvRefocusAfter
import com.tiritibambix.sharesonic.utils.TvRowShape
import com.tiritibambix.sharesonic.utils.TvSafeHorizontal
import com.tiritibambix.sharesonic.utils.TvSafeVertical
import com.tiritibambix.sharesonic.utils.rememberTvListFocus
import com.tiritibambix.sharesonic.utils.tvFocusRing
import com.tiritibambix.sharesonic.utils.tvFocusTrap
import com.tiritibambix.sharesonic.utils.tvPressKeys
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal const val PAGE_NOW_PLAYING = 0
internal const val PAGE_QUEUE = 1

/**
 * Which of the two player pages is showing — Now Playing or Queue.
 *
 * Phone: a real [PagerState], so the pages keep their swipe + drag feel.
 *
 * TV: a plain index, and [NowPlayingScreen] composes only that page — **no
 * pager at all**. A pager is a *snapping* scrollable, and D-pad focus fights
 * it: focusing a child makes Compose bring it into view (its reported bounds
 * include the focus ring's `graphicsLayer` scale), which nudges the pager off
 * its snap point; the snap animates back; that movement changes the focused
 * child's bounds, so another bring-into-view fires — the page shakes
 * left/right forever. Non-snapping lists settle instead, which is why only
 * the player jittered. With no scrollable on the page there is nothing left
 * to scroll, so the fight cannot happen.
 */
@Stable
class PlayerPages internal constructor(
    internal val pagerState: PagerState,
    private val isTV: Boolean,
    private val scope: CoroutineScope,
    private val tvPage: MutableIntState,
) {
    val current: Int get() = if (isTV) tvPage.intValue else pagerState.currentPage

    /** Go to [page], animated on phone. */
    fun go(page: Int) {
        if (isTV) tvPage.intValue = page
        else scope.launch { pagerState.animateScrollToPage(page) }
    }

    /** Go to [page] with no animation (used when the panel opens). */
    suspend fun snapTo(page: Int) {
        if (isTV) tvPage.intValue = page else pagerState.scrollToPage(page)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberPlayerPages(isTV: Boolean): PlayerPages {
    val pagerState = rememberPagerState(initialPage = PAGE_NOW_PLAYING) { 2 }
    val scope = rememberCoroutineScope()
    val tvPage = remember { mutableIntStateOf(PAGE_NOW_PLAYING) }
    return remember(pagerState, isTV, scope, tvPage) {
        PlayerPages(pagerState, isTV, scope, tvPage)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun NowPlayingScreen(
    viewModel: PlayerViewModel,
    onBack: () -> Unit,
    onShareCreated: (url: String) -> Unit,
    /** Open a folder in the browser (collapses the player first). */
    onOpenFolder: (path: String, name: String) -> Unit,
    // Hoisted to PlayerPanel so its single BackHandler can be page-aware
    // (Queue → Now Playing → collapse). See PlayerPanel.kt.
    pages: PlayerPages,
    /** TV: the play/pause button — PlayerPanel focuses it when the panel opens. */
    playFocus: FocusRequester,
    /** False while the panel is collapsed: this screen stays composed but can't be seen. */
    sheetVisible: Boolean,
    /** Long press on the Auto-DJ button. */
    onAutoDjSettings: () -> Unit,
) {
    val isTV = LocalIsTV.current
    val state by viewModel.state.collectAsState()
    val tvFocus = remember(playFocus) { NowPlayingTvFocus(playFocus) }
    var showShareQueueExpiryDialog by remember { mutableStateOf(false) }
    var showFileInfoDialog by remember { mutableStateOf(false) }
    var showMoreSheet by remember { mutableStateOf(false) }
    var showSleepSheet by remember { mutableStateOf(false) }
    var showLyricsSheet by remember { mutableStateOf(false) }
    // Current-song share + add-to-playlist overlays. Hoisted to this level (out
    // of NowPlayingPage) so the frosted-glass blur can be applied to the whole
    // Scaffold behind them, exactly like the track-info dialog.
    var showShareExpiryDialog by remember { mutableStateOf(false) }
    // Song whose "add to playlist" picker is open — set by the Now Playing button
    // (current song) OR by a queue row's swipe-right (that queued song). Null = closed.
    var playlistTargetSong by remember { mutableStateOf<EntryDto?>(null) }
    var showSaveQueueDialog by remember { mutableStateOf(false) }
    var showClearQueueDialog by remember { mutableStateOf(false) }
    val playlists by viewModel.playlists.collectAsState()
    // Full-screen zoomable cover viewer, opened by tapping the artwork on the
    // Now Playing page. Shares the same frosted-glass backdrop as the track-info
    // dialog (blur + black scrim), so the two overlays feel visually related.
    var showCoverZoom by remember { mutableStateOf(false) }

    // The next track may have no cover, or nothing may play any more: the overlay is gone
    // then, and would leave the page blurred for nothing, or pop up again later.
    LaunchedEffect(state.coverArtUrl == null) {
        if (state.coverArtUrl == null) showCoverZoom = false
    }
    LaunchedEffect(state.currentSong == null) {
        if (state.currentSong == null) {
            showFileInfoDialog = false
            showLyricsSheet = false
            showMoreSheet = false
            showShareExpiryDialog = false
        }
    }

    LaunchedEffect(state.shareUrl) {
        state.shareUrl?.let { url ->
            onShareCreated(url)
            viewModel.clearShare()
        }
    }

    // Frosted-glass effect: when the track-info modal is open, the whole Now
    // Playing surface (Scaffold + Now Playing page + queue) blurs behind it,
    // exactly like the folder-browser drawer scrim. The modal itself renders
    // OVER this blurred layer as a solid theme-coloured surface — so what looks
    // frosted is the *background*, not the modal.
    val contentBlur by androidx.compose.animation.core.animateDpAsState(
        targetValue = if (
            showFileInfoDialog || showCoverZoom || showShareExpiryDialog ||
            playlistTargetSong != null || showShareQueueExpiryDialog || showSaveQueueDialog ||
            showClearQueueDialog
        ) 18.dp else 0.dp,
        animationSpec = androidx.compose.animation.core.tween(200),
        label = "info-blur",
    )

    // Queue list state hoisted here so the top bar can react to it: on the queue
    // page, once the list scrolls under the (translucent) bar, the text bleeding
    // through hurts readability — so we fade the bar to a near-opaque surface
    // while scrolled, and keep it translucent on Now Playing (where the ambient
    // gradient is meant to bleed through) and at the top of an unscrolled queue.
    val queueListState = rememberLazyListState()
    val queueScrolled by remember {
        derivedStateOf {
            queueListState.firstVisibleItemIndex > 0 || queueListState.firstVisibleItemScrollOffset > 0
        }
    }
    val topBarAlpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (pages.current == PAGE_QUEUE && queueScrolled) 0.92f else 0.35f,
        animationSpec = androidx.compose.animation.core.tween(200),
        label = "topBarAlpha",
    )

    // ── TV focus ──────────────────────────────────────────────────────────────
    // Landing on the Now Playing page (tab, back arrow, Back key): focus
    // play/pause, since the queue-only controls that may have had focus are gone.
    // While the panel is collapsed this request is refused (PlayerPanel blocks
    // focus entry).
    LaunchedEffect(pages.current) {
        if (isTV && pages.current == PAGE_NOW_PLAYING) {
            // Retry for a few frames: the page is swapped in this same frame, so
            // the button may not be attached yet on the first attempt.
            repeat(5) {
                withFrameNanos { }
                if (runCatching { tvFocus.play.requestFocus() }.isSuccess) return@LaunchedEffect
            }
        }
    }
    // An overlay drawn in this window (share, playlist picker, save queue, track
    // info) took the focus: give it back to the control that opened it.
    TvRefocusAfter(
        isTV,
        showFileInfoDialog || showShareExpiryDialog || playlistTargetSong != null ||
            showShareQueueExpiryDialog || showSaveQueueDialog || showClearQueueDialog
    ) {
        val target = tvFocus.returnTo ?: tvFocus.play
        tvFocus.returnTo = null
        runCatching { target.requestFocus() }
    }
    // Top-bar queue actions, so they get the focus back too.
    val tvSaveQueueFocus = remember { FocusRequester() }
    val tvShareQueueFocus = remember { FocusRequester() }
    val tvClearQueueFocus = remember { FocusRequester() }

    Box(modifier = Modifier.fillMaxSize()) {
    Scaffold(
        modifier = Modifier.blur(contentBlur),
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                expandedHeight = 40.dp,
                // TV: keep the bar's controls clear of the overscan edges.
                modifier = if (isTV) Modifier.padding(
                    start = TvSafeHorizontal - 16.dp, end = TvSafeHorizontal - 16.dp, top = TvSafeVertical - 12.dp
                ) else Modifier,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = topBarAlpha),
                    scrolledContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = topBarAlpha),
                ),
                title = {
                    if (isTV) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(
                                onClick = { pages.go(PAGE_NOW_PLAYING) },
                                modifier = Modifier.tvFocusRing(true, TvPillShape)
                            ) {
                                Text(
                                    stringResource(R.string.player_now_playing),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (pages.current == PAGE_NOW_PLAYING)
                                        MaterialTheme.colorScheme.primary
                                    else
                                        MaterialTheme.colorScheme.textSecondary
                                )
                            }
                            TextButton(
                                onClick = { pages.go(PAGE_QUEUE) },
                                modifier = Modifier.tvFocusRing(true, TvPillShape)
                            ) {
                                Text(
                                    stringResource(R.string.player_queue_counter, state.queueIndex + 1, state.queue.size),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (pages.current == PAGE_QUEUE)
                                        MaterialTheme.colorScheme.primary
                                    else
                                        MaterialTheme.colorScheme.textSecondary
                                )
                            }
                        }
                    } else {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .clickable {
                                    pages.go(
                                        if (pages.current == PAGE_NOW_PLAYING) PAGE_QUEUE
                                        else PAGE_NOW_PLAYING
                                    )
                                }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        ) {
                            repeat(2) { i ->
                                Box(
                                    modifier = Modifier
                                        .size(if (pages.current == i) 7.dp else 5.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (pages.current == i)
                                                MaterialTheme.colorScheme.primary
                                            else
                                                MaterialTheme.colorScheme.textSecondary.copy(alpha = 0.4f)
                                        )
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (pages.current == PAGE_NOW_PLAYING)
                                    stringResource(R.string.player_now_playing)
                                else
                                    stringResource(R.string.player_queue_counter, state.queueIndex + 1, state.queue.size),
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(
                        // Hierarchical back: from the Queue page, step back to Now
                        // Playing first; from Now Playing, collapse the whole panel.
                        onClick = {
                            if (pages.current == PAGE_QUEUE) pages.go(PAGE_NOW_PLAYING)
                            else onBack()
                        },
                        modifier = Modifier.tvFocusRing(isTV, TvCircleShape).size(36.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back), modifier = Modifier.size(20.dp))
                    }
                },
                actions = {
                    AutoDjButton(
                        on = state.autoDjEnabled,
                        onToggle = viewModel::toggleAutoDj,
                        onSettings = onAutoDjSettings,
                        size = 36.dp,
                        iconSize = 20.dp,
                    )
                    when {
                        pages.current == PAGE_QUEUE && state.queue.isNotEmpty() -> {
                            // Empty the queue and stop playback (confirmed first:
                            // it's one tap away from the share and save buttons).
                            IconButton(
                                onClick = {
                                    tvFocus.returnTo = tvClearQueueFocus
                                    showClearQueueDialog = true
                                },
                                modifier = Modifier
                                    .then(if (isTV) Modifier.focusRequester(tvClearQueueFocus) else Modifier)
                                    .tvFocusRing(isTV, TvCircleShape)
                                    .size(36.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlaylistRemove,
                                    contentDescription = stringResource(R.string.queue_clear),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            // Save the whole queue as a new playlist (frosted name prompt)
                            IconButton(
                                onClick = {
                                    tvFocus.returnTo = tvSaveQueueFocus
                                    showSaveQueueDialog = true
                                },
                                modifier = Modifier
                                    .then(if (isTV) Modifier.focusRequester(tvSaveQueueFocus) else Modifier)
                                    .tvFocusRing(isTV, TvCircleShape)
                                    .size(36.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlaylistAdd,
                                    contentDescription = stringResource(R.string.player_save_queue_playlist),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            // TV: the spinner shows inside the button rather than
                            // replacing it, so a focused button doesn't vanish.
                            if (state.shareLoading && !isTV) {
                                Box(
                                    modifier = Modifier.size(36.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                    )
                                }
                            } else {
                                IconButton(
                                    onClick = {
                                        tvFocus.returnTo = tvShareQueueFocus
                                        if (!isTV || !state.shareLoading) showShareQueueExpiryDialog = true
                                    },
                                    modifier = Modifier
                                        .then(if (isTV) Modifier.focusRequester(tvShareQueueFocus) else Modifier)
                                        .tvFocusRing(isTV, TvCircleShape)
                                        .size(36.dp)
                                ) {
                                    if (isTV && state.shareLoading)
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    else
                                        Icon(
                                            imageVector = Icons.Default.Share,
                                            contentDescription = stringResource(R.string.player_share_queue),
                                            modifier = Modifier.size(20.dp),
                                        )
                                }
                            }
                        }
                        pages.current == PAGE_NOW_PLAYING && state.currentSong != null -> {
                            IconButton(
                                onClick = { showMoreSheet = true },
                                modifier = Modifier.tvFocusRing(isTV, TvCircleShape).size(36.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = stringResource(R.string.player_more),
                                    modifier = Modifier.size(20.dp),
                                    tint = if (state.sleepRemainingMs != null)
                                               MaterialTheme.colorScheme.primary
                                           else
                                               MaterialTheme.colorScheme.textSecondary.copy(alpha = 0.6f)
                                )
                            }
                        }
                    }
                }
            )
        }
    ) { padding ->
        val topPadding = padding.calculateTopPadding()
        if (state.currentSong == null) {
            Box(modifier = Modifier.padding(padding).fillMaxSize()) {
                Text(
                    stringResource(R.string.player_nothing_playing),
                    modifier = Modifier.align(Alignment.Center),
                    color = MaterialTheme.colorScheme.textSecondary
                )
            }
            return@Scaffold
        }

        // The two pages, as composables shared by both containers below.
        val nowPlayingPage: @Composable () -> Unit = {
            NowPlayingPage(
                state = state,
                viewModel = viewModel,
                onCoverTap = { showCoverZoom = true },
                onShare = { showShareExpiryDialog = true },
                onAddToPlaylist = { playlistTargetSong = state.currentSong; viewModel.loadPlaylists() },
                onMoreActions = { showMoreSheet = true },
                onAutoDjSettings = onAutoDjSettings,
                topPadding = topPadding,
                tvFocus = tvFocus,
                animate = sheetVisible,
            )
        }
        val queuePage: @Composable () -> Unit = {
            QueuePage(
                state, viewModel, isTV,
                listState = queueListState,
                onAddToPlaylist = { song -> playlistTargetSong = song; viewModel.loadPlaylists() },
                topPadding = topPadding,
                tvFocus = tvFocus,
            )
        }

        if (isTV) {
            // TV: no pager — just the current page. See [PlayerPages] for why: a
            // snapping pager and D-pad focus pull against each other forever.
            // Pages change through the top-bar tabs and Back.
            Box(modifier = Modifier.fillMaxSize()) {
                when (pages.current) {
                    PAGE_QUEUE -> queuePage()
                    else       -> nowPlayingPage()
                }
            }
        } else {
            HorizontalPager(
                state = pages.pagerState,
                modifier = Modifier.fillMaxSize()
            ) { page ->
                when (page) {
                    PAGE_QUEUE -> queuePage()
                    else       -> nowPlayingPage()
                }
            }
        }
    }

    // ── Track info overlay — sits over the blurred Scaffold as a solid, theme-
    // coloured card. The scrim below darkens the frosted layer just enough for
    // the modal to read as the focused surface. Tapping the scrim dismisses. ──
    if (showFileInfoDialog) {
        state.currentSong?.let { song ->
            val fresh by produceState<com.tiritibambix.sharesonic.data.api.models.VelvetInnerMetadata?>(
                initialValue = null, key1 = song.id
            ) {
                value = song.path?.let { viewModel.fetchTrackMetadata(it) }
            }
            val enriched = song.copy(
                bpm = fresh?.bpm ?: song.bpm,
                musicalKey = fresh?.musicalKey ?: song.musicalKey,
                genres = fresh?.genres ?: song.genres,
                year = fresh?.year ?: song.year,
                track = fresh?.track ?: song.track,
                rating = fresh?.rating ?: song.rating,
                artist = song.artist ?: fresh?.artist,
                album = song.album ?: fresh?.album
            )
            // TV: same treatment as FrostedOverlay — scrim and card are not
            // clickable (their content would be unreachable by D-pad), the card
            // traps focus and takes it on open.
            val tvInfoFocus = remember { FocusRequester() }
            // Back closes the overlay, not the whole player behind it.
            BackHandler { showFileInfoDialog = false }
            TvInitialFocus(isTV, tvInfoFocus)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.32f))
                    .then(
                        if (isTV) Modifier
                        else Modifier.clickable(
                            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                            indication = null,
                            onClick = { showFileInfoDialog = false }
                        )
                    ),
                contentAlignment = Alignment.Center,
            ) {
                // Consume clicks on the card so tapping the modal doesn't
                // bubble up to the scrim's dismiss handler.
                Box(
                    modifier = if (isTV) Modifier.tvFocusTrap(true, tvInfoFocus)
                    else Modifier.clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null,
                        onClick = { },
                    )
                ) {
                    TrackInfoDialog(
                        song = enriched,
                        bitrateKbps = state.audioBitrateKbps,
                        sampleRateHz = state.audioSampleRateHz,
                        channels = state.audioChannels,
                        onDismiss = { showFileInfoDialog = false }
                    )
                }
            }
        }
    }

    // ── Full-screen zoomable cover viewer — sits over the same blurred
    // Scaffold as the track-info card, with the same scrim, so the two
    // overlays feel like the same visual family. ──
    if (showCoverZoom && state.coverArtUrl != null) {
        CoverZoomOverlay(
            url = state.coverArtUrl!!,
            onDismiss = { showCoverZoom = false }
        )
    }

    // ── Current-song share — frosted-glass, matches the folder browser ──
    if (showShareExpiryDialog) {
        FrostedShareExpiryDialog(
            onConfirm = { expiryDays ->
                showShareExpiryDialog = false
                viewModel.shareCurrentSong(expiryDays)
            },
            onDismiss = { showShareExpiryDialog = false }
        )
    }

    // ── Share queue — frosted-glass ──
    if (showShareQueueExpiryDialog) {
        FrostedShareExpiryDialog(
            onConfirm = { expiryDays ->
                showShareQueueExpiryDialog = false
                viewModel.shareQueue(expiryDays)
            },
            onDismiss = { showShareQueueExpiryDialog = false }
        )
    }

    // ── Add a song to a playlist — frosted-glass, with inline create. Shared by
    // the Now Playing button (current song) and the queue swipe-right (any queued
    // song); the target is whatever set playlistTargetSong. ──
    playlistTargetSong?.let { target ->
        FrostedPlaylistPicker(
            title = stringResource(R.string.player_add_playlist_title),
            subtitle = target.displayName +
                (target.artist?.takeIf { it.isNotBlank() }?.let { "  ·  $it" } ?: ""),
            playlists = playlists,
            onPick = { name ->
                viewModel.addSongToPlaylist(target, name)
                playlistTargetSong = null
            },
            onCreate = { name ->
                viewModel.createPlaylistAndAddSong(target, name)
                playlistTargetSong = null
            },
            onDismiss = { playlistTargetSong = null }
        )
    }

    // ── Save queue as playlist — frosted-glass name prompt ──
    if (showSaveQueueDialog) {
        FrostedTextPromptDialog(
            title = stringResource(R.string.player_save_queue_playlist),
            subtitle = stringResource(R.string.player_save_queue_playlist_hint),
            label = stringResource(R.string.playlists_name_label),
            confirmLabel = stringResource(R.string.common_save),
            onConfirm = { name ->
                showSaveQueueDialog = false
                viewModel.saveQueueAsPlaylist(name)
            },
            onDismiss = { showSaveQueueDialog = false }
        )
    }

    // ── Clear queue — frosted-glass confirmation ──
    if (showClearQueueDialog) {
        FrostedConfirmDialog(
            title = stringResource(R.string.queue_clear),
            message = stringResource(R.string.queue_clear_message),
            confirmLabel = stringResource(R.string.queue_clear_action),
            destructive = true,
            onConfirm = {
                showClearQueueDialog = false
                viewModel.clearQueue()
                // Nothing is playing any more, so the panel is about to be
                // removed: collapse it first, or its progress would stay at 1
                // and the next song would open straight into the full player.
                onBack()
            },
            onDismiss = { showClearQueueDialog = false }
        )
    }
    } // outer Box wrapping the Scaffold + blur + overlay

    // ── More actions sheet (sleep timer + lyrics + track info) ──
    if (showMoreSheet) {
        MoreActionsSheet(
            sleepRemainingMs = state.sleepRemainingMs,
            onOpenSleepTimer = { showMoreSheet = false; showSleepSheet = true },
            onOpenLyrics = { showMoreSheet = false; showLyricsSheet = true },
            onOpenInfo = { showMoreSheet = false; showFileInfoDialog = true },
            // The track's parent directory = its album folder. Only for native
            // (filepath) tracks — a bare numeric id has no folder to open.
            onOpenFolder = state.currentSong
                ?.let { it.path ?: it.id }
                ?.takeIf { fp -> fp.contains('/') && !fp.all { c -> c.isDigit() } }
                ?.let { fp ->
                    {
                        showMoreSheet = false
                        val dir = fp.trimEnd('/').substringBeforeLast('/')
                        onOpenFolder("/" + dir.trimStart('/'), dir.substringAfterLast('/'))
                    }
                },
            onDismiss = { showMoreSheet = false }
        )
    }

    // ── Lyrics sheet ──
    if (showLyricsSheet) {
        state.currentSong?.let { song ->
            LyricsSheet(
                title = song.displayName,
                songId = song.id,
                fetch = { viewModel.fetchLyrics(song) },
                positionMs = viewModel::livePositionMs,
                onSeek = viewModel::seekTo,
                onDismiss = { showLyricsSheet = false }
            )
        }
    }

    // ── Sleep timer picker sheet ──
    if (showSleepSheet) {
        SleepTimerSheet(
            active = state.sleepRemainingMs != null,
            onPick = { minutes -> viewModel.setSleepTimer(minutes); showSleepSheet = false },
            onCancel = { viewModel.cancelSleepTimer(); showSleepSheet = false },
            onDismiss = { showSleepSheet = false }
        )
    }

}

// ── Page 0: Now Playing ───────────────────────────────────────────────────────

/**
 * TV focus targets of the Now Playing page. Play/pause takes focus when the
 * page opens; the others get it back once the overlay they opened closes
 * ([returnTo]), instead of focus being dropped.
 */
@Stable
private class NowPlayingTvFocus(val play: FocusRequester) {
    val more = FocusRequester()
    val share = FocusRequester()
    val playlist = FocusRequester()
    var returnTo: FocusRequester? = null
}

@Composable
private fun NowPlayingPage(
    state: PlayerState,
    viewModel: PlayerViewModel,
    onCoverTap: () -> Unit,
    onShare: () -> Unit,
    onAddToPlaylist: () -> Unit,
    /** TV only: opens the MoreActionsSheet from inside the page. */
    onMoreActions: () -> Unit = {},
    /** TV only: opens the Auto-DJ quick settings from inside the page. */
    onAutoDjSettings: () -> Unit = {},
    topPadding: androidx.compose.ui.unit.Dp = 0.dp,
    tvFocus: NowPlayingTvFocus,
    animate: Boolean,
) {
    val isTV = LocalIsTV.current
    val base = MaterialTheme.colorScheme.background
    // Album-art halo — OKLCH radial glow anchored top-centre, seeded from the
    // cover's vibrant swatch. The brush is built at draw time
    // (Modifier.drawWithCache) because Brush.radialGradient's center/radius are
    // in pixels — feeding fractional values or Offset.Unspecified puts the
    // seed in the top-left corner or dead-centre (invisible / wrong). Building
    // with `size` in hand lets us point the halo at (width/2, 0) with a radius
    // of 1.25 × the shortest side.
    val ambientSeed = rememberAmbientColor(state.coverArtUrl, vibrant = true)
    Box(modifier = Modifier.fillMaxSize()) {
        Crossfade(
            targetState = ambientSeed,
            animationSpec = tween(700),
            label = "ambient",
            modifier = Modifier.fillMaxSize()
        ) { seed ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val brush = seed?.let {
                            ambientBrush(
                                seed = it,
                                base = base,
                                vibrant = true,
                                center = Offset(size.width / 2f, 0f),
                                radius = size.minDimension * 1.25f,
                            )
                        } ?: SolidColor(base)
                        onDrawBehind { drawRect(brush = brush) }
                    }
            )
        }
        // Firefly-like particles drifting behind the content, tinted with the
        // same ambient seed. On grayscale artwork (seed = null) they fall back
        // to the current theme's primary so the field is never invisible.
        FloatingParticles(
            color = ambientSeed ?: MaterialTheme.colorScheme.primary,
            seedKey = state.currentSong?.id ?: "none",
            modifier = Modifier.fillMaxSize(),
            animate = animate,
        )
        if (isTV) {
            // TV: two columns. On a 960×540 dp screen the stacked phone layout
            // left the cover ~14 dp tall. Halo + fireflies stay full-bleed; the
            // content keeps to the overscan-safe area.
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = topPadding)
                    .padding(start = TvSafeHorizontal, end = TvSafeHorizontal, bottom = TvSafeVertical),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(40.dp)
            ) {
                NowPlayingCover(
                    state = state,
                    coverUrl = viewModel::coverUrl,
                    showNeighbours = false,
                    onCoverTap = onCoverTap,
                    onSkipNext = viewModel::skipNext,
                    onSkipPrev = viewModel::skipPrev,
                    modifier = Modifier.weight(0.42f).fillMaxHeight(),
                )
                Column(
                    modifier = Modifier.weight(0.58f).fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    NowPlayingTitle(state)
                    NowPlayingInfo(state, viewModel)
                    Spacer(Modifier.height(4.dp))
                    NowPlayingControls(state, viewModel, tvFocus)
                    NowPlayingSeekBar(state, viewModel)
                    Spacer(Modifier.height(12.dp))
                    NowPlayingTvButtons(state, viewModel, onMoreActions, onAutoDjSettings, tvFocus)
                    Spacer(Modifier.height(10.dp))
                    NowPlayingActions(state, viewModel, onShare, onAddToPlaylist, tvFocus)
                }
            }
        } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topPadding)
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
        // Cover art area — FLEXIBLE (weight 1f): it soaks up whatever vertical space
        // the fixed controls below don't use, so the whole page always fits on screen
        // and NEVER scrolls. The artwork is a centred square sized to fit; the ambient
        // glow (drawn by the parent Box above) fills the area behind it.
        NowPlayingCover(
            state = state,
            coverUrl = viewModel::coverUrl,
            showNeighbours = animate,
            onCoverTap = onCoverTap,
            onSkipNext = viewModel::skipNext,
            onSkipPrev = viewModel::skipPrev,
            modifier = Modifier.fillMaxWidth().weight(1f),
        )

        Spacer(Modifier.height(12.dp))

        NowPlayingTitle(state)
        NowPlayingInfo(state, viewModel)

        Spacer(Modifier.height(14.dp))

        NowPlayingControls(state, viewModel, tvFocus)

        Spacer(Modifier.height(14.dp))

        NowPlayingSeekBar(state, viewModel)

        Spacer(Modifier.height(12.dp))

        NowPlayingActions(state, viewModel, onShare, onAddToPlaylist, tvFocus)

        Spacer(Modifier.height(8.dp))
        }  // Column (page content)
        }
    }      // Box (ambient wrapper)
}

/** Title + subtitle — kept tight, they read as one block. */
@Composable
private fun NowPlayingTitle(state: PlayerState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = state.currentSong!!.displayName,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            val subtitle = buildString {
                state.currentSong!!.artist?.let { append(it) }
                if (!state.currentSong!!.artist.isNullOrBlank() &&
                    !state.currentSong!!.album.isNullOrBlank()
                ) append("  ·  ")
                state.currentSong!!.album?.let { append(it) }
            }
            // Always rendered, blank when the track has neither artist nor album:
            // dropping the line changed this block's height, and the cover above
            // (weight(1f)) immediately took up the slack, so a track with no tags
            // resized the artwork and moved everything below it.
            Text(
                text = subtitle.ifBlank { " " },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
}

/** Secondary info: format/bitrate, then star rating. */
@Composable
private fun NowPlayingInfo(state: PlayerState, viewModel: PlayerViewModel) {
        // Stacked rather than sharing a row: when both are present, the rating's
        // five stars + clear button were wide enough to squeeze the format/bitrate
        // label into an ellipsis. Stacking gives the label the full row width so
        // it's always completely readable, and centers the rating beneath it.
        val formatLabel = buildString {
            state.currentSong!!.suffix?.takeIf { it.isNotBlank() }?.let { append(it.uppercase()) }
            state.audioBitrateKbps?.let {
                if (isNotEmpty()) append("  ·  ")
                append("$it kbps")
            }
        }
        // Subsonic search-result songs carry a numeric ID with no native filepath,
        // so they can't be rated through the native rate-song endpoint.
        val ratableSong = !state.currentSong!!.id.all { it.isDigit() }
        Spacer(Modifier.height(10.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // The line is always there, blank when there's nothing to say yet.
            // The live bitrate only arrives once ExoPlayer has read the stream's
            // tracks, a moment after the track changes; letting the label come and
            // go with it took its line out of the layout and resized the cover.
            // The text itself still grows from "FLAC" to "FLAC · 1012 kbps" when
            // the bitrate lands — one re-centring of a single short label, with
            // nothing else moving.
            Text(
                text = formatLabel.ifBlank { " " },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.textSecondary.copy(alpha = 0.65f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            if (ratableSong) {
                RatingStars(
                    rating = (state.currentSong!!.rating ?: 0) / 2,
                    onRate = viewModel::rateCurrentSong
                )
            }
        }
}

/** Playback controls — generously spaced, the visual anchor of the page. */
@Composable
private fun NowPlayingControls(state: PlayerState, viewModel: PlayerViewModel, tvFocus: NowPlayingTvFocus) {
    val isTV = LocalIsTV.current
    // TV: prev / next stay enabled (and do nothing past the ends, dimmed) —
    // a button that disables itself while focused drops the D-pad focus.
    val canPrev = state.previousIndex != null
        Row(
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            PlayModeButton(
                icon = Icons.Default.Shuffle,
                label = stringResource(if (state.isShuffled) R.string.player_shuffle_on else R.string.player_shuffle_off),
                active = state.isShuffled,
                enabled = state.canShuffle,
                onClick = viewModel::toggleShuffle,
            )
            IconButton(
                onClick = { viewModel.skipPrev() },
                enabled = isTV || canPrev,
                modifier = Modifier.tvFocusRing(isTV, TvCircleShape)
            ) {
                Icon(Icons.Default.SkipPrevious, contentDescription = stringResource(R.string.player_previous),
                    modifier = Modifier
                        .size(36.dp)
                        .then(if (isTV && !canPrev) Modifier.graphicsLayer { alpha = 0.38f } else Modifier))
            }
            // Theme-accent halo behind the play/pause button — an explicit
            // drawBehind radial glow rather than Modifier.shadow, because a
            // Material shadow at any reasonable elevation reads as a subtle
            // drop and the coloured-shadow spotColor requires API 28+ anyway.
            // The button is 68 dp, the wrapper 128 dp — enough room for a
            // visible ring of primary alpha bleeding out past the button edge.
            val playGlow = MaterialTheme.colorScheme.primary
            Box(
                modifier = Modifier
                    // Narrower on a very small screen, so that the five buttons fit.
                    .weight(1f, fill = false)
                    .size(128.dp)
                    .drawBehind {
                        val r = size.minDimension / 2f
                        drawCircle(
                            brush = Brush.radialGradient(
                                colorStops = arrayOf(
                                    // Button occupies ~ r * 0.53. Peak alpha lands
                                    // just past the button edge so the halo reads
                                    // as light escaping around it.
                                    0.45f to playGlow.copy(alpha = 0.55f),
                                    0.72f to playGlow.copy(alpha = 0.22f),
                                    1.0f to Color.Transparent,
                                ),
                                center = center,
                                radius = r,
                            ),
                            radius = r,
                            center = center,
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                FilledIconButton(
                    onClick = { viewModel.playPause() },
                    modifier = Modifier
                        .then(if (isTV) Modifier.focusRequester(tvFocus.play) else Modifier)
                        .tvFocusRing(isTV, TvCircleShape, 1.1f)
                        .size(68.dp)
                ) {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(36.dp)
                    )
                }
            }
            IconButton(
                onClick = { if (!isTV || state.canSkipNext) viewModel.skipNext() },
                enabled = isTV || state.canSkipNext,
                modifier = Modifier.tvFocusRing(isTV, TvCircleShape)
            ) {
                Icon(Icons.Default.SkipNext, contentDescription = stringResource(R.string.player_next),
                    modifier = Modifier
                        .size(36.dp)
                        .then(if (isTV && !state.canSkipNext) Modifier.graphicsLayer { alpha = 0.38f } else Modifier))
            }
            PlayModeButton(
                icon = if (state.repeatMode == Player.REPEAT_MODE_ONE) Icons.Default.RepeatOne
                       else Icons.Default.Repeat,
                label = stringResource(
                    when (state.repeatMode) {
                        Player.REPEAT_MODE_ONE -> R.string.player_repeat_one
                        Player.REPEAT_MODE_ALL -> R.string.player_repeat_all
                        else -> R.string.player_repeat_off
                    }
                ),
                active = state.repeatMode != Player.REPEAT_MODE_OFF,
                onClick = viewModel::cycleRepeat,
            )
        }
}

/** Shuffle / repeat, at either end of the playback controls. Accent-coloured while on. */
@Composable
private fun PlayModeButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val isTV = LocalIsTV.current
    val tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.textSecondary
    IconButton(
        onClick = onClick,
        // TV: never disabled, like the other controls (the click does nothing then).
        enabled = isTV || enabled,
        modifier = Modifier.tvFocusRing(isTV, TvCircleShape).size(44.dp)
    ) {
        Icon(
            icon,
            contentDescription = label,
            modifier = Modifier.size(22.dp),
            tint = if (enabled) tint else tint.copy(alpha = 0.3f)
        )
    }
}

/** Seek bar — waveform, tap or drag to seek. */
@Composable
private fun NowPlayingSeekBar(state: PlayerState, viewModel: PlayerViewModel) {
    // NOT gated on the duration being known. ExoPlayer reports TIME_UNSET for the
    // first few hundred ms of every track, so a bar that unmounted in that window
    // took ~64 dp out of the page at every track change — and the cover area
    // above, which soaks up the slack with weight(1f), grew and then shrank back,
    // dragging the title, the controls and the action row with it. The bar now
    // always holds its space; only seeking waits for a real duration. (Keeping it
    // composed is also what the TV branch already needed, so the focus it may
    // hold isn't dropped between tracks.)
    //
    // While the stream's own duration is unknown the tag duration stands in, so
    // the total on the right is correct from the first frame whenever the server
    // sent one. Otherwise it shows a placeholder of roughly the same width rather
    // than a wrong "0:00" that would then jump.
    val tagDurationMs = (state.currentSong!!.duration ?: 0).toLong() * 1000L
    val totalMs = if (state.durationMs > 0L) state.durationMs else tagDurationMs
    // Keyed on the track: the bar no longer unmounts between tracks, so nothing
    // else would clear a scrub that the track change interrupted (a pointerInput
    // whose key changes mid-drag is cancelled without onDragCancel firing), and
    // the elapsed label would stay frozen at the dropped scrub position.
    var scrubFraction by remember(state.currentSong!!.id) { mutableStateOf<Float?>(null) }
    val fraction = if (totalMs > 0L)
        (state.currentPositionMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
    else 0f
    val shownMs = ((scrubFraction ?: fraction) * totalMs).toLong()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 28.dp)
    ) {
        val waveGlow = MaterialTheme.colorScheme.primary
        val song = state.currentSong!!
        val levels by produceState<FloatArray?>(initialValue = null, song.id) {
            value = null // not the previous track's shape
            value = viewModel.waveform(song)
        }
        // The server decodes a track the first time its shape is asked for: have the
        // next one ready.
        val next = state.nextIndex?.let(state.queue::getOrNull)
        LaunchedEffect(next?.id, levels != null) {
            if (next != null && levels != null) viewModel.waveform(next, prefetch = true)
        }
        val heights = rememberWaveformHeights(song.id, levels)
        Box(modifier = Modifier.fillMaxWidth().height(46.dp)) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .blur(8.dp)
            ) {
                val head = (scrubFraction ?: fraction).coerceIn(0f, 1f)
                if (head <= 0f) return@Canvas
                val n = heights.size
                val gap = 3f
                val barWidth = ((size.width - gap * (n - 1)) / n).coerceAtLeast(1f)
                val waveH = 38.dp.toPx()
                val centerY = size.height / 2f
                val playedBars = (head * n).toInt()
                val cr = CornerRadius(barWidth / 2f)
                for (i in 0 until playedBars.coerceAtMost(n)) {
                    val h = (heights[i] * waveH).coerceAtLeast(barWidth)
                    val x = i * (barWidth + gap)
                    drawRoundRect(
                        color = waveGlow.copy(alpha = 0.85f),
                        topLeft = Offset(x, centerY - h / 2),
                        size = Size(barWidth, h),
                        cornerRadius = cr,
                    )
                }
            }
            WaveformSeekBar(
                fraction = fraction,
                heights = heights,
                trackKey = song.id,
                onSeek = { f ->
                    if (state.durationMs > 0L) viewModel.seekTo((f * state.durationMs).toLong())
                },
                onScrub = { f -> scrubFraction = f },
                playedColor = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.textSecondary.copy(alpha = 0.25f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .align(Alignment.Center)
            )
        }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                formatMs(shownMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.textSecondary
            )
            Text(
                if (totalMs > 0L) formatMs(totalMs) else UNKNOWN_DURATION,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.textSecondary
            )
        }
    }
}

/**
 * TV: Auto-DJ toggle + More button — inside the page so they're reached with
 * the D-pad without going up to the TopAppBar.
 */
@Composable
private fun NowPlayingTvButtons(
    state: PlayerState,
    viewModel: PlayerViewModel,
    onMoreActions: () -> Unit,
    onAutoDjSettings: () -> Unit,
    tvFocus: NowPlayingTvFocus,
) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { viewModel.toggleAutoDj() },
                    modifier = Modifier
                        .weight(1f)
                        .tvPressKeys(true, viewModel::toggleAutoDj, onAutoDjSettings)
                        .tvFocusRing(true, TvPillShape)
                ) {
                    Icon(
                        Icons.Default.Headphones,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = if (state.autoDjEnabled) MaterialTheme.colorScheme.primary
                               else MaterialTheme.colorScheme.textSecondary
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(if (state.autoDjEnabled) R.string.player_autodj_on else R.string.player_autodj_off),
                        color = if (state.autoDjEnabled) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface
                    )
                }
                OutlinedButton(
                    onClick = { tvFocus.returnTo = tvFocus.more; onMoreActions() },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(tvFocus.more)
                        .tvFocusRing(true, TvPillShape)
                ) {
                    Icon(
                        Icons.Default.MoreVert,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        // Same cue as the top-bar ⋮: accent while a sleep timer is armed.
                        tint = if (state.sleepRemainingMs != null) MaterialTheme.colorScheme.primary
                               else LocalContentColor.current
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.player_more))
                }
            }
}

/** Actions: Share / Add to playlist, then errors and the swipe hint. */
@Composable
private fun NowPlayingActions(
    state: PlayerState,
    viewModel: PlayerViewModel,
    onShare: () -> Unit,
    onAddToPlaylist: () -> Unit,
    tvFocus: NowPlayingTvFocus,
) {
    val isTV = LocalIsTV.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // TV: the spinner shows inside the button instead of replacing it,
                // so a focused Share button doesn't vanish (and drop the focus).
                if (state.shareLoading && !isTV) {
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp))
                    }
                } else {
                    OutlinedButton(
                        onClick = if (isTV) ({
                            tvFocus.returnTo = tvFocus.share
                            if (!state.shareLoading) onShare()
                        }) else onShare,
                        modifier = Modifier
                            .weight(1f)
                            .then(if (isTV) Modifier.focusRequester(tvFocus.share) else Modifier)
                            .tvFocusRing(isTV, TvPillShape)
                    ) {
                        if (isTV && state.shareLoading)
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        else
                            Icon(Icons.Default.Share, contentDescription = null,
                                modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.player_share))
                    }
                }
                OutlinedButton(
                    onClick = if (isTV) ({
                        tvFocus.returnTo = tvFocus.playlist
                        onAddToPlaylist()
                    }) else onAddToPlaylist,
                    modifier = Modifier
                        .weight(1f)
                        .then(if (isTV) Modifier.focusRequester(tvFocus.playlist) else Modifier)
                        .tvFocusRing(isTV, TvPillShape)
                ) {
                    Icon(Icons.Default.QueueMusic, contentDescription = null,
                        modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.player_playlist))
                }
            }

            // Playback error (stream failed)
            state.playbackError?.let { err ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        "⚠ $err",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            viewModel.clearPlaybackError()
                            // TV: this button disappears — hand focus to play/pause.
                            if (isTV) runCatching { tvFocus.play.requestFocus() }
                        },
                        modifier = Modifier.tvFocusRing(isTV, TvPillShape)
                    ) {
                        Text(stringResource(R.string.common_dismiss), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            // Hint: swipe for queue (phone only — TV has no swipe, it uses the tabs).
            // The line is reserved whatever the queue holds, and only its text
            // comes and goes: with Auto-DJ on, a single-track queue grows to two
            // the moment the next pick is appended, and letting the hint appear
            // then stole ~14 dp from the cover mid-track.
            if (!isTV) {
                Text(
                    if (state.queue.size > 1) stringResource(R.string.player_swipe_hint) else " ",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.textSecondary.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center
                )
            }
        }
}

/**
 * 0–5 star rating row for the currently playing track. Tapping a star sets the
 * rating to that many stars; tapping the already-active star toggles it back to
 * "unrated" — [PlayerViewModel.rateCurrentSong] handles that toggle.
 *
 * Mirrors the Auto-DJ "Minimum rating" picker ([StarRatingPicker] in
 * AutoDjSettingsScreen): the toggle-the-active-star gesture alone wasn't
 * discoverable enough — once a rating was set, people couldn't find their way
 * back to "unrated" — so an explicit, always-visible clear button is included too.
 */
@Composable
private fun RatingStars(
    rating: Int,
    onRate: (Int) -> Unit
) {
    val isTV = LocalIsTV.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        (1..5).forEach { star ->
            IconButton(
                onClick = { onRate(star) },
                modifier = Modifier.tvFocusRing(isTV, TvCircleShape, 1.1f).size(34.dp)
            ) {
                Icon(
                    imageVector = if (star <= rating) Icons.Filled.Star else Icons.Filled.StarBorder,
                    contentDescription = stringResource(
                        if (star == 1) R.string.player_rating_star else R.string.player_rating_stars,
                        star
                    ),
                    tint = if (star <= rating) MaterialTheme.colorScheme.primary
                           else MaterialTheme.colorScheme.textSecondary.copy(alpha = 0.4f),
                    modifier = Modifier.size(22.dp)
                )
            }
        }
        // Explicit, always-visible way back to "unrated" — same affordance as the
        // Auto-DJ minimum-rating picker's clear button (see rationale above).
        // TV: stays enabled (a no-op when already unrated) — disabling the focused
        // button would drop the D-pad focus.
        IconButton(
            onClick = { if (rating != 0) onRate(0) },
            enabled = isTV || rating != 0,
            modifier = Modifier.tvFocusRing(isTV, TvCircleShape, 1.1f).size(30.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(R.string.player_clear_rating),
                tint = if (rating != 0) MaterialTheme.colorScheme.textSecondary
                       else MaterialTheme.colorScheme.textSecondary.copy(alpha = 0.25f),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

// ── Full-screen cover viewer ──────────────────────────────────────────────────

/**
 * Fullscreen zoomable album art. Pinch to zoom (1×–5×), pan to move; single tap
 * at rest dismisses, double-tap toggles between 1× and 2.5× centered on the tap
 * point. System Back closes the overlay without collapsing the [PlayerPanel]
 * (this BackHandler is composed on top of PlayerPanel's, so Compose dispatches
 * to this one while the overlay is visible).
 *
 * The `scale`/`offset` state is `remember`ed inside this composable, so it
 * leaves the composition on dismiss and comes back fresh on the next open.
 */
@Composable
private fun CoverZoomOverlay(url: String, onDismiss: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    // Clamp offset to the scaled overflow: at scale 1 the pan budget is 0, so
    // the image is pinned centered — a stray one-finger drag on `transformable`
    // becomes a visual no-op instead of flying the image off-screen.
    fun clampOffset(o: Offset, s: Float): Offset {
        val maxX = containerSize.width * (s - 1f) / 2f
        val maxY = containerSize.height * (s - 1f) / 2f
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }

    val transformState = rememberTransformableState { zoom, pan, _ ->
        val newScale = (scale * zoom).coerceIn(1f, 5f)
        offset = clampOffset(offset + pan, newScale)
        scale = newScale
    }

    BackHandler { onDismiss() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.32f))
            .onSizeChanged { containerSize = it }
            // Tap detector goes BEFORE .transformable so motionless taps aren't
            // eaten by the pinch/pan gesture recognizer. `onDoubleTap` costs a
            // ~300 ms delay on single-tap dismiss — acceptable, matches every
            // standard photo viewer.
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { if (scale <= 1.01f) onDismiss() },
                    onDoubleTap = { tap ->
                        if (scale > 1f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            val target = 2.5f
                            val center = Offset(
                                containerSize.width / 2f,
                                containerSize.height / 2f
                            )
                            offset = clampOffset((center - tap) * (target - 1f), target)
                            scale = target
                        }
                    }
                )
            }
            .transformable(transformState),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = url,
            contentDescription = stringResource(R.string.player_album_art),
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                }
        )
    }
}

// ── Page 1: Queue ─────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueuePage(
    state: PlayerState,
    viewModel: PlayerViewModel,
    isTV: Boolean,
    listState: androidx.compose.foundation.lazy.LazyListState = rememberLazyListState(),
    onAddToPlaylist: (EntryDto) -> Unit = {},
    topPadding: androidx.compose.ui.unit.Dp = 0.dp,
    /** TV: lets a row's add-to-playlist button get the focus back afterwards. */
    tvFocus: NowPlayingTvFocus? = null,
) {
    // TV: rows are keyed by position (no drag on TV, so the order is the queue
    // order), so a move / removal doesn't re-create them; each control registers
    // as "<control>_<position>" and focus is moved explicitly after an edit.
    val tvRows = rememberTvListFocus(isTV, "tvQueueFocus")
    if (isTV) {
        LaunchedEffect(state.queue, tvRows.pendingKey) {
            val key = tvRows.pendingKey ?: return@LaunchedEffect
            tvRows.focus(key, listState) { k ->
                k.substringAfterLast('_').toIntOrNull()?.takeIf { it in state.queue.indices } ?: -1
            }
            tvRows.pendingKey = null
        }
        // The "Undo" row disappears once used or expired: if it had the focus, give it to
        // the row now at that position (the restored track, or the one that followed it).
        var undoRow by remember { mutableStateOf<Int?>(null) }
        LaunchedEffect(state.removedTrack) {
            val row = undoRow
            undoRow = state.removedTrack?.index
            if (state.removedTrack == null && row != null && tvRows.last == TV_UNDO_KEY) {
                tvRows.pendingKey = "main_${row.coerceIn(0, state.queue.lastIndex.coerceAtLeast(0))}"
            }
        }
    }

    if (state.queue.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize()) {
            Text(
                stringResource(R.string.queue_empty),
                modifier = Modifier.align(Alignment.Center),
                color = MaterialTheme.colorScheme.textSecondary
            )
        }
        return
    }

    // Follow the playing track when it CHANGES — keyed on the song, not on
    // queueIndex, so reordering (which shifts queueIndex) doesn't yank the list.
    LaunchedEffect(state.currentSong?.id) {
        listState.animateScrollToItem(state.queueIndex.coerceAtLeast(0))
    }

    // ── Drag-to-reorder (phone) ────────────────────────────────────────────
    // While a drag runs, rows are shown in a local order (a permutation of the
    // queue's original indices) so each row keeps a stable key — its original
    // index — and the finger tracking survives every swap. The player is only
    // touched once, on drop, with a single moveMediaItem.
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    var dragOrder by remember { mutableStateOf<List<Int>?>(null) }
    var draggedKey by remember { mutableStateOf<Int?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val order = dragOrder ?: state.queue.indices.toList()
    fun endDrag(commit: Boolean) {
        val key = draggedKey
        val final = dragOrder
        draggedKey = null
        dragOffsetY = 0f
        if (commit && key != null && final != null) {
            val to = final.indexOf(key)
            if (to >= 0 && to != key) viewModel.moveQueueItem(key, to)
        }
        dragOrder = null
    }

    // ── Row identity (phone) ───────────────────────────────────────────────
    // A row's key has to follow its song, not its position. With a positional
    // key the slot a removed row leaves behind is reused by the track that
    // slides up into it — and a reused SwipeToDismissBox slot keeps its
    // remembered state, so that track rendered permanently swiped open with the
    // bin showing. Worse: once such a row became the playing track,
    // enableDismissFromEndToStart flipped to false, the EndToStart anchor its
    // state was resting on was removed, its offset went NaN, and the next
    // measure threw "The offset was read before being initialized".
    //
    // The song id alone isn't enough — the same track can sit in the queue twice
    // — so the key is the id plus which occurrence of it this row is. TV keeps
    // positional keys deliberately: its focus bookkeeping registers controls by
    // position (see tvRows above), and it carries no swipe state.
    val rowKeys = remember(state.queue) {
        val seen = HashMap<String, Int>()
        state.queue.map { song ->
            val n = seen.getOrElse(song.id) { 0 }
            seen[song.id] = n + 1
            "${song.id}#$n"
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(top = topPadding),
    ) {
        itemsIndexed(
            order,
            key = { _, orig -> if (isTV) orig else (rowKeys.getOrNull(orig) ?: "idx#$orig") },
        ) { index, orig ->
            val song = state.queue.getOrNull(orig) ?: return@itemsIndexed
            val isCurrent = orig == state.queueIndex
            val isDragged = draggedKey == orig

            Box(
                modifier = Modifier
                    .zIndex(if (isDragged) 1f else 0f)
                    .graphicsLayer { translationY = if (isDragged) dragOffsetY else 0f }
            ) {
            if (isTV) {
                // TV: no swipe/drag — ↑/↓ to reorder, PlaylistAdd for all rows,
                // ✕ for non-current rows.
                val last = state.queue.lastIndex
                // "Undo" sits where the removed track was, one press away from the row that
                // took its place. It is part of that row's item, so positions don't shift.
                val undo: @Composable () -> Unit = {
                    state.removedTrack?.let {
                        UndoRemoveBar(
                            it.song, viewModel::undoRemove,
                            buttonModifier = tvRows.itemModifier(TV_UNDO_KEY, orig),
                        )
                    }
                }
                val undoAt = state.removedTrack?.index
                Column {
                if (undoAt == orig) undo()
                QueueSongRow(
                    index, song, isCurrent,
                    onClick         = { viewModel.jumpTo(orig) },
                    onAddToPlaylist = {
                        tvFocus?.returnTo = tvRows.requester("add_$orig")
                        onAddToPlaylist(song)
                    },
                    // Focus stays at this position (the next song slides in),
                    // or moves up one if this was the last row.
                    onRemove        = if (isCurrent) null else ({
                        viewModel.removeFromQueue(orig)
                        tvRows.pendingKey = "main_${minOf(orig, last - 1).coerceAtLeast(0)}"
                    }),
                    // Focus follows the moved song; at the new edge the arrow it
                    // came from is disabled, so the other one.
                    onMoveUp        = if (orig == 0) null else ({
                        viewModel.moveQueueItem(orig, orig - 1)
                        val to = orig - 1
                        tvRows.pendingKey = if (to == 0) "down_0" else "up_$to"
                    }),
                    onMoveDown      = if (orig == last) null else ({
                        viewModel.moveQueueItem(orig, orig + 1)
                        val to = orig + 1
                        tvRows.pendingKey = if (to == last) "up_$to" else "down_$to"
                    }),
                    tvFocus = tvRows,
                )
                if (undoAt != null && undoAt > last && orig == last) undo()
                }
            } else {
                val index = orig
                val rowKey = rowKeys.getOrNull(orig) ?: "idx#$orig"
                // Phone: swipe right (StartToEnd) → add to playlist (every row,
                // including the current track); swipe left (EndToStart) → remove
                // from queue (disabled on the current track). StartToEnd bounces
                // back (returns false) — it's only a trigger, like the browser.
                //
                // Removing returns false too: when the same track is queued twice, the
                // other row takes over this slot (see rowKeys) and would inherit the
                // swiped-open position. Material can also ask twice for one swipe, so
                // only act while the queue is still the one on screen — otherwise the
                // second call removed the next track.
                //
                // rememberSwipeToDismissBoxState keeps its confirmValueChange for
                // the life of the slot (rememberSaveable, no keys), so a lambda
                // closing directly over `song`, `index` or `isCurrent` would go on
                // acting on whatever the row held when the slot was first
                // composed — removing the wrong track once the queue had shifted.
                // rememberUpdatedState keeps the captured values current.
                val rowSong by rememberUpdatedState(song)
                val rowIndex by rememberUpdatedState(index)
                val rowIsCurrent by rememberUpdatedState(isCurrent)
                val rowQueue by rememberUpdatedState(state.queue)
                val dismissState = rememberSwipeToDismissBoxState(
                    confirmValueChange = { value ->
                        when (value) {
                            SwipeToDismissBoxValue.StartToEnd -> { onAddToPlaylist(rowSong); false }
                            SwipeToDismissBoxValue.EndToStart -> {
                                if (!rowIsCurrent && viewModel.state.value.queue == rowQueue) {
                                    viewModel.removeFromQueue(rowIndex)
                                }
                                false
                            }
                            else -> false
                        }
                    }
                )
                SwipeToDismissBox(
                    state = dismissState,
                    enableDismissFromStartToEnd = true,
                    enableDismissFromEndToStart = !isCurrent,
                    backgroundContent = {
                        val isEndToStart = dismissState.targetValue == SwipeToDismissBoxValue.EndToStart
                        if (isEndToStart) {
                            // Left side reveal: remove from queue
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.errorContainer)
                                    .padding(end = 16.dp),
                                contentAlignment = Alignment.CenterEnd
                            ) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = stringResource(R.string.queue_remove),
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        } else {
                            // Right side reveal: add to playlist
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.primaryContainer)
                                    .padding(start = 16.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        Icons.Default.QueueMusic,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    Text(
                                        stringResource(R.string.browser_add_to_playlist),
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                            }
                        }
                    }
                ) {
                    // Opaque surface under the row so the swipe reveal never bleeds
                    // through at rest (the current row's own bg is semi-transparent).
                    Surface(color = MaterialTheme.colorScheme.surface) {
                        QueueSongRow(
                            index, song, isCurrent,
                            onClick = { viewModel.jumpTo(index) },
                            onRemove = null,
                            // Long-press the handle, then drag vertically.
                            dragHandleModifier = Modifier.pointerInput(orig, state.queue.size) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        dragOrder = state.queue.indices.toList()
                                        draggedKey = orig
                                        dragOffsetY = 0f
                                        haptic.performHapticFeedback(
                                            androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress
                                        )
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        dragOffsetY += dragAmount.y
                                        val info = listState.layoutInfo.visibleItemsInfo
                                        // Matched on the row key, which is the song's
                                        // identity on phone — not its queue position.
                                        val current = info.find { it.key == rowKey } ?: return@detectDragGesturesAfterLongPress
                                        val center = current.offset + current.size / 2f + dragOffsetY
                                        val target = info.find {
                                            it.key != rowKey && center.toInt() in it.offset..(it.offset + it.size)
                                        }
                                        val o = dragOrder
                                        if (target != null && o != null) {
                                            dragOrder = o.toMutableList().apply { add(target.index, removeAt(current.index)) }
                                            // Compensate the swap so the row keeps following the finger.
                                            dragOffsetY -= (target.offset - current.offset).toFloat()
                                        }
                                    },
                                    onDragEnd = { endDrag(commit = true) },
                                    onDragCancel = { endDrag(commit = false) }
                                )
                            }
                        )
                    }
                }
            }
            }
            HorizontalDivider(thickness = 0.5.dp)
        }
    }
    if (!isTV) {
        // Kept while the bar slides out, when there is no removed track any more.
        var shown by remember { mutableStateOf<EntryDto?>(null) }
        state.removedTrack?.let { shown = it.song }
        AnimatedVisibility(
            visible = state.removedTrack != null,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            shown?.let { UndoRemoveBar(it, viewModel::undoRemove, Modifier.navigationBarsPadding()) }
        }
    }
    }
}

/** TvListFocus key of the "Undo" button. */
private const val TV_UNDO_KEY = "undo"

/** "[song] — removed from the queue", with a button to put it back. */
@Composable
private fun UndoRemoveBar(
    song: EntryDto,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
    /** TV: focus registration. */
    buttonModifier: Modifier = Modifier,
) {
    val isTV = LocalIsTV.current
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)),
        shadowElevation = if (isTV) 0.dp else 6.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    song.displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(R.string.queue_removed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.textSecondary,
                )
            }
            TextButton(onClick = onUndo, modifier = buttonModifier.tvFocusRing(isTV, TvPillShape)) {
                Text(stringResource(R.string.common_undo))
            }
        }
    }
}

@Composable
private fun QueueSongRow(
    index: Int,
    song: com.tiritibambix.sharesonic.data.api.models.EntryDto,
    isCurrent: Boolean,
    onClick: () -> Unit,
    /** On TV, passed for all rows so a PlaylistAdd button is always visible. */
    onAddToPlaylist: (() -> Unit)? = null,
    /** On TV, passed for non-current rows so a ✕ button is always visible. */
    onRemove: (() -> Unit)?,
    /** TV reorder arrows (null = hidden / at the edge). */
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    /** Phone: gesture modifier for the drag handle; null hides the handle. */
    dragHandleModifier: Modifier? = null,
    /** TV only (non-null): focus registration for the row's controls. */
    tvFocus: TvListFocus? = null,
) {
    val isTV = tvFocus != null
    fun tvMod(control: String): Modifier =
        tvFocus?.itemModifier("${control}_$index", index) ?: Modifier
    // TV: the row itself isn't clickable — D-pad focus never enters a focused
    // node's children, so its buttons would be unreachable. The main area (number,
    // title, duration) jumps to the track; the buttons are its siblings.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (isTV) Modifier else Modifier.clickable(onClick = onClick))
            .background(
                if (isCurrent)
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                else
                    MaterialTheme.colorScheme.surface
            )
            .padding(horizontal = if (isTV) 8.dp else 16.dp, vertical = if (isTV) 4.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (isTV) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .then(tvMod("main"))
                    .tvFocusRing(true, TvRowShape, 1.02f)
                    .clip(TvRowShape)
                    .clickable(onClick = onClick)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                QueueRowContent(index, song, isCurrent)
            }
        } else {
            QueueRowContent(index, song, isCurrent)
        }

        // TV: reorder arrows (replace the phone's drag handle)
        if (onMoveUp != null || onMoveDown != null) {
            IconButton(
                onClick = { onMoveUp?.invoke() },
                enabled = onMoveUp != null,
                modifier = Modifier.then(tvMod("up")).tvFocusRing(isTV, TvCircleShape).size(36.dp)
            ) {
                Icon(
                    Icons.Default.KeyboardArrowUp,
                    contentDescription = stringResource(R.string.playlist_detail_move_up),
                    modifier = Modifier.size(20.dp)
                )
            }
            IconButton(
                onClick = { onMoveDown?.invoke() },
                enabled = onMoveDown != null,
                modifier = Modifier.then(tvMod("down")).tvFocusRing(isTV, TvCircleShape).size(36.dp)
            ) {
                Icon(
                    Icons.Default.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.playlist_detail_move_down),
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // Phone: drag handle — long-press then drag to reorder
        if (dragHandleModifier != null) {
            Icon(
                Icons.Default.DragHandle,
                contentDescription = stringResource(R.string.playlist_detail_drag_handle),
                tint = MaterialTheme.colorScheme.textSecondary,
                modifier = Modifier
                    .size(36.dp)
                    .then(dragHandleModifier)
                    .padding(6.dp)
            )
        }

        // TV: always-visible add-to-playlist button (replaces swipe-right gesture)
        if (onAddToPlaylist != null) {
            IconButton(
                onClick = onAddToPlaylist,
                modifier = Modifier.then(tvMod("add")).tvFocusRing(isTV, TvCircleShape).size(36.dp)
            ) {
                Icon(
                    Icons.Default.PlaylistAdd,
                    contentDescription = stringResource(R.string.browser_add_to_playlist),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // TV: always-visible remove button (replaces swipe-left gesture)
        if (onRemove != null) {
            IconButton(
                onClick = onRemove,
                modifier = Modifier.then(tvMod("del")).tvFocusRing(isTV, TvCircleShape).size(36.dp)
            ) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = stringResource(R.string.queue_remove),
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

/** Playing indicator / number, title + artist, duration: shared by phone and TV rows. */
@Composable
private fun RowScope.QueueRowContent(
    index: Int,
    song: com.tiritibambix.sharesonic.data.api.models.EntryDto,
    isCurrent: Boolean,
) {
        // Playing indicator or track number
        Box(modifier = Modifier.width(28.dp), contentAlignment = Alignment.Center) {
            if (isCurrent) {
                Icon(
                    Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            } else {
                Text(
                    "${index + 1}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.textSecondary
                )
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                song.displayName,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (isCurrent) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface
            )
            if (!song.artist.isNullOrBlank()) {
                Text(
                    song.artist!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            song.djPick?.let { DjReasonLine(it) }
        }

        song.duration?.let {
            Text(
                formatDuration(it),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.textSecondary
            )
        }
}

private fun formatDuration(seconds: Int): String {
    val m = seconds / 60
    val s = seconds % 60
    return "%d:%02d".format(m, s)
}

/**
 * Stand-in for a track total that neither the stream nor the tags have given us
 * yet. Roughly the width of a real "3:42", so the label doesn't jump sideways
 * when the real value lands — and, unlike "0:00", it isn't a wrong answer.
 */
private const val UNKNOWN_DURATION = "--:--"

private fun formatMs(ms: Long): String {
    val totalSeconds = ms / 1000
    val m = totalSeconds / 60
    val s = totalSeconds % 60
    return "%d:%02d".format(m, s)
}

// ── Mini player bar ───────────────────────────────────────────────────────────
// Persistent bar shown at the bottom of all screens while a song is playing.
// Tapping it navigates to the full NowPlaying screen.

@Composable
fun MiniPlayerBar(
    state: PlayerState,
    onPlayPause: () -> Unit,
    onSkipPrev: () -> Unit,
    onSkipNext: () -> Unit,
    onClick: () -> Unit,
    onToggleAutoDj: () -> Unit,
    onAutoDjSettings: () -> Unit,
    /** Cover of any queued song: the neighbours show while the bar is dragged sideways. */
    coverUrl: (EntryDto) -> String?,
) {
    val song = state.currentSong ?: return
    val isTV = LocalIsTV.current
    val offsetX = rememberTrackOffset(state)
    var trackWidthPx by remember { mutableIntStateOf(0) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant,
        shadowElevation = 8.dp,
        tonalElevation = 4.dp
    ) {
        Column {
            // Thin progress strip along the top edge. Always present, even while
            // the duration is still unknown: gating it on durationMs made the bar
            // 2 dp shorter between tracks, which nudged the whole mini player (and
            // the bottom padding every screen reserves for it) up and back down.
            LinearProgressIndicator(
                progress = {
                    if (state.durationMs > 0L)
                        (state.currentPositionMs.toFloat() / state.durationMs.toFloat())
                            .coerceIn(0f, 1f)
                    else 0f
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
            )

            // TV: the bar itself isn't clickable — D-pad focus never enters a
            // focused node's children, so its buttons would be unreachable. The
            // art + title area opens Now Playing; the buttons are its siblings.
            // Content keeps clear of the overscan edges.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    // The drag works from anywhere on the bar, buttons included; only the
                    // cover and the titles move.
                    .then(
                        if (isTV) Modifier
                        else Modifier
                            .trackSwipe(
                                state = state,
                                offsetX = offsetX,
                                widthPx = { trackWidthPx.toFloat() },
                                nextKnown = state.nextIndex != null,
                                enabled = true,
                                onSkipNext = onSkipNext,
                                onSkipPrev = onSkipPrev,
                            )
                            .clickable(onClick = onClick)
                    )
                    .padding(
                        start = if (isTV) TvSafeHorizontal - 8.dp else 8.dp,
                        end = if (isTV) TvSafeHorizontal - 8.dp else 4.dp
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isTV) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .tvFocusRing(true, TvRowShape, 1.02f)
                            .clip(TvRowShape)
                            .clickable(onClick = onClick)
                            .padding(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MiniBarTrack(song, state.coverArtUrl)
                    }
                } else {
                    val dragged by remember(offsetX) { derivedStateOf { offsetX.floatValue != 0f } }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clipToBounds()
                            .onSizeChanged { trackWidthPx = it.width }
                    ) {
                        for (place in if (dragged) -1..1 else 0..0) {
                            val track = when (place) {
                                -1 -> state.previousIndex?.let(state.queue::getOrNull)
                                1 -> state.nextIndex?.let(state.queue::getOrNull)
                                else -> song
                            }
                            key(place) {
                                if (track != null) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .graphicsLayer { translationX = place * trackWidthPx + offsetX.floatValue },
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        MiniBarTrack(track, if (place == 0) state.coverArtUrl else coverUrl(track))
                                    }
                                }
                            }
                        }
                    }
                }

                // Controls
                // TV: prev / next stay enabled (dimmed, no-op past the ends) — a
                // button that disables itself while focused drops the D-pad focus.
                IconButton(
                    onClick = onSkipPrev,
                    enabled = isTV || state.previousIndex != null,
                    modifier = Modifier.tvFocusRing(isTV, TvCircleShape)
                ) {
                    Icon(
                        Icons.Default.SkipPrevious,
                        contentDescription = stringResource(R.string.player_previous),
                        tint = if (state.previousIndex != null)
                            MaterialTheme.colorScheme.textSecondary
                        else
                            MaterialTheme.colorScheme.textSecondary.copy(alpha = 0.38f)
                    )
                }
                FilledIconButton(
                    onClick = onPlayPause,
                    modifier = Modifier.tvFocusRing(isTV, TvCircleShape, 1.1f).size(40.dp)
                ) {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Default.Pause
                                      else Icons.Default.PlayArrow,
                        contentDescription = stringResource(if (state.isPlaying) R.string.player_pause else R.string.player_play)
                    )
                }
                IconButton(
                    onClick = { if (!isTV || state.canSkipNext) onSkipNext() },
                    enabled = isTV || state.canSkipNext,
                    modifier = Modifier.tvFocusRing(isTV, TvCircleShape)
                ) {
                    Icon(
                        Icons.Default.SkipNext,
                        contentDescription = stringResource(R.string.player_next),
                        tint = if (state.canSkipNext)
                            MaterialTheme.colorScheme.textSecondary
                        else
                            MaterialTheme.colorScheme.textSecondary.copy(alpha = 0.38f)
                    )
                }
                AutoDjButton(
                    on = state.autoDjEnabled,
                    onToggle = onToggleAutoDj,
                    onSettings = onAutoDjSettings,
                    size = 48.dp,
                    iconSize = 24.dp,
                )
            }
            // Reserve space for system navigation bar below the content row
            Spacer(modifier = Modifier.navigationBarsPadding())
        }
    }
}

/** Art thumbnail + title / artist of the mini bar. */
@Composable
private fun RowScope.MiniBarTrack(song: EntryDto, coverUrl: String?) {
                // Album art thumbnail
                if (coverUrl != null) {
                    AsyncImage(
                        model = rememberCoverRequest(coverUrl),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(4.dp))
                            // Same tile as the full-screen cover: the thumbnail
                            // holds its tone while the next bitmap is fetched.
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                    )
                } else {
                    NoArtworkThumb(
                        seedKey = song.id,
                        modifier = Modifier.size(46.dp),
                        shape = RoundedCornerShape(4.dp),
                    )
                }

                // Track info
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 10.dp)
                ) {
                    Text(
                        text = song.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    // Always rendered, blank when the track has no artist tag: a
                    // row that loses its second line re-centres the title inside
                    // the bar's fixed 64 dp, so the title visibly hopped whenever
                    // playback moved between a tagged and an untagged track.
                    Text(
                        text = song.artist?.takeIf { it.isNotBlank() } ?: " ",
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.textSecondary
                    )
                }
}
