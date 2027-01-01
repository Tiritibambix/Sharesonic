package com.tiritibambix.sharesonic.ui.search

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddToQueue
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tiritibambix.sharesonic.playback.PlayContext
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.data.api.models.EntryDto
import com.tiritibambix.sharesonic.data.settings.ServerSettings
import com.tiritibambix.sharesonic.ui.common.withFoundCover
import com.tiritibambix.sharesonic.ui.components.FrostedPlaylistPicker
import com.tiritibambix.sharesonic.ui.components.FrostedSongContextMenu
import com.tiritibambix.sharesonic.ui.player.PlayerViewModel
import com.tiritibambix.sharesonic.ui.theme.textSecondary
import com.tiritibambix.sharesonic.utils.LocalIsTV
import com.tiritibambix.sharesonic.utils.TvCircleShape
import com.tiritibambix.sharesonic.utils.TvListFocusEffect
import com.tiritibambix.sharesonic.utils.TvPillShape
import com.tiritibambix.sharesonic.utils.TvRefocusAfter
import com.tiritibambix.sharesonic.utils.rememberTvListFocus
import com.tiritibambix.sharesonic.utils.tvFocusRing

/**
 * A list of songs that is not a folder: an artist's songs, an automatic playlist. Play all /
 * Shuffle, and on each song the same swipes and menu as in the search results.
 *
 * [songs] is null while loading. [source] is what is reported to Velvet when the whole list
 * is played (a [PlayContext] value). [actions] come first in the top bar.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun SongListScreen(
    title: String,
    songs: List<EntryDto>?,
    emptyText: String,
    settings: ServerSettings,
    playerViewModel: PlayerViewModel,
    onBack: () -> Unit,
    onOpenNowPlaying: () -> Unit,
    error: String? = null,
    onRetry: () -> Unit = {},
    source: String = PlayContext.MANUAL,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val list = songs.orEmpty()
    val playerState by playerViewModel.state.collectAsState()
    val isTV = LocalIsTV.current
    val miniPlayerVisible = playerState.currentSong != null

    // Same context-menu + playlist-picker pattern as SearchScreen — reuses
    // PlayerViewModel's cached playlists and add methods.
    var contextEntry by remember { mutableStateOf<EntryDto?>(null) }
    var playlistTarget by remember { mutableStateOf<EntryDto?>(null) }
    val playlists by playerViewModel.playlists.collectAsState()
    LaunchedEffect(playlistTarget) {
        if (playlistTarget != null) playerViewModel.loadPlaylists()
    }
    val fabBottomPadding by animateDpAsState(
        targetValue = if (miniPlayerVisible) 68.dp else 0.dp,
        label = "fabBottomPadding"
    )
    val listBottomPadding by animateDpAsState(
        targetValue = if (miniPlayerVisible) 156.dp else 80.dp,
        label = "listBottomPadding"
    )

    // TV: focus the first track on entry, and the same track again once its
    // context menu / picker closes.
    val listState = rememberLazyListState()
    val listFocus = rememberTvListFocus(isTV)
    TvListFocusEffect(listFocus, listState, keys = list.indices.map { "song_$it" })
    TvRefocusAfter(isTV, contextEntry != null || playlistTarget != null) {
        listFocus.pendingKey = listFocus.last
    }

    Scaffold(
        topBar = {
            TopAppBar(
                expandedHeight = 40.dp,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                    scrolledContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                ),
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.tvFocusRing(isTV, TvCircleShape).size(36.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back), modifier = Modifier.size(20.dp))
                    }
                },
                actions = {
                    actions()
                    // TV: FABs aren't reliably D-pad reachable — expose Play All /
                    // Shuffle in the TopAppBar so the remote can trigger them.
                    if (isTV && list.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                playerViewModel.playQueue(list, source)
                                onOpenNowPlaying()
                            },
                            modifier = Modifier.tvFocusRing(true, TvCircleShape).size(36.dp)
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.playlist_detail_play_all), modifier = Modifier.size(20.dp))
                        }
                        IconButton(
                            onClick = {
                                playerViewModel.playShuffled(list)
                                onOpenNowPlaying()
                            },
                            modifier = Modifier.tvFocusRing(true, TvCircleShape).size(36.dp)
                        ) {
                            Icon(Icons.Default.Shuffle, contentDescription = stringResource(R.string.playlist_detail_shuffle), modifier = Modifier.size(20.dp))
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            if (!isTV && list.isNotEmpty()) {
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    FloatingActionButton(
                        onClick = {
                            playerViewModel.playShuffled(list)
                            onOpenNowPlaying()
                        },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ) {
                        Icon(Icons.Default.Shuffle, contentDescription = stringResource(R.string.playlist_detail_shuffle))
                    }
                    FloatingActionButton(
                        onClick = {
                            playerViewModel.playQueue(list, source)
                            onOpenNowPlaying()
                        },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.playlist_detail_play_all))
                    }
                    Spacer(modifier = Modifier.height(fabBottomPadding))
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize()) {
            if (songs == null && error == null) {
                CircularProgressIndicator(Modifier.align(Alignment.Center))
            } else if (songs == null) {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(error.orEmpty(), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                    OutlinedButton(onClick = onRetry, modifier = Modifier.tvFocusRing(isTV, TvPillShape)) {
                        Text(stringResource(R.string.common_retry))
                    }
                }
            } else if (list.isEmpty()) {
                Text(
                    emptyText,
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.textSecondary
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = listBottomPadding)
                ) {
                    itemsIndexed(list, key = { idx, _ -> "song_$idx" }) { idx, entry ->
                        val song = withFoundCover(entry, playerViewModel.covers)
                        // The swipe keeps the lambda it was created with.
                        val swiped by rememberUpdatedState(song)
                        val play = {
                            playerViewModel.playSong(song)
                            onOpenNowPlaying()
                        }
                        if (isTV) {
                            Surface(color = MaterialTheme.colorScheme.surface) {
                                EntryRow(
                                    entry = song,
                                    coverArtUrl = song.coverArt?.let { nativeCoverArtUrl(settings, it) },
                                    isAlbum = false,
                                    onClick = play,
                                    onLongClick = { contextEntry = song },
                                    onShowMenu = { contextEntry = song },
                                    tvFocusModifier = listFocus.itemModifier("song_$idx")
                                )
                            }
                        } else {
                            val dismissState = rememberSwipeToDismissBoxState(
                                confirmValueChange = { value ->
                                    when (value) {
                                        SwipeToDismissBoxValue.StartToEnd -> { contextEntry = swiped }
                                        SwipeToDismissBoxValue.EndToStart -> playerViewModel.addToQueue(swiped)
                                        else -> {}
                                    }
                                    false
                                }
                            )
                            SwipeToDismissBox(
                                state = dismissState,
                                enableDismissFromStartToEnd = true,
                                enableDismissFromEndToStart = true,
                                backgroundContent = {
                                    val isEndToStart = dismissState.targetValue ==
                                        SwipeToDismissBoxValue.EndToStart
                                    if (isEndToStart) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(MaterialTheme.colorScheme.tertiaryContainer)
                                                .padding(end = 16.dp),
                                            contentAlignment = Alignment.CenterEnd
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Text(
                                                    stringResource(R.string.browser_add_to_queue),
                                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                                    style = MaterialTheme.typography.labelLarge
                                                )
                                                Icon(
                                                    Icons.Default.AddToQueue,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onTertiaryContainer
                                                )
                                            }
                                        }
                                    } else {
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
                                Surface(color = MaterialTheme.colorScheme.surface) {
                                    EntryRow(
                                        entry = song,
                                        coverArtUrl = song.coverArt?.let { nativeCoverArtUrl(settings, it) },
                                        isAlbum = false,
                                        onClick = play,
                                        onLongClick = { contextEntry = song },
                                        onShowMenu = null
                                    )
                                }
                            }
                        }
                        HorizontalDivider(thickness = 0.5.dp)
                    }
                }
            }
        }
    }

    // ── Song context menu (long-press on phone, "⋮" on TV) ─────────────────
    contextEntry?.let { entry ->
        FrostedSongContextMenu(
            song = entry,
            onPlay = {
                playerViewModel.playSong(entry)
                onOpenNowPlaying()
            },
            onPlayNext = { playerViewModel.playNext(entry) },
            onAddToQueue = { playerViewModel.addToQueue(entry) },
            onAddToPlaylist = { playlistTarget = entry },
            onDismiss = { contextEntry = null }
        )
    }

    // ── Playlist picker — same as SearchScreen / Now Playing / FolderBrowser ─
    playlistTarget?.let { target ->
        FrostedPlaylistPicker(
            title = stringResource(R.string.player_add_playlist_title),
            subtitle = target.displayName +
                (target.artist?.takeIf { it.isNotBlank() }?.let { "  ·  $it" } ?: ""),
            playlists = playlists,
            onPick = { name ->
                playerViewModel.addSongToPlaylist(target, name)
                playlistTarget = null
            },
            onCreate = { name ->
                playerViewModel.createPlaylistAndAddSong(target, name)
                playlistTarget = null
            },
            onDismiss = { playlistTarget = null }
        )
    }
}
