package com.tiritibambix.sharesonic.ui.home

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import coil.compose.AsyncImage
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.data.RecentAlbum
import com.tiritibambix.sharesonic.data.api.models.EntryDto
import com.tiritibambix.sharesonic.playback.PlayContext
import com.tiritibambix.sharesonic.ui.browser.BrowserState
import com.tiritibambix.sharesonic.ui.browser.FolderBrowserViewModel
import com.tiritibambix.sharesonic.ui.browser.ShareState
import com.tiritibambix.sharesonic.ui.common.thumbnailUrl
import com.tiritibambix.sharesonic.ui.components.AppDrawer
import com.tiritibambix.sharesonic.ui.components.DrawerActions
import com.tiritibambix.sharesonic.ui.components.DrawerMenuButton
import com.tiritibambix.sharesonic.ui.components.FrostedFolderContextMenu
import com.tiritibambix.sharesonic.ui.components.FrostedPlaylistPicker
import com.tiritibambix.sharesonic.ui.components.FrostedShareExpiryDialog
import com.tiritibambix.sharesonic.ui.components.FrostedSongContextMenu
import com.tiritibambix.sharesonic.ui.components.rememberAppDrawerState
import com.tiritibambix.sharesonic.ui.navigation.Screen
import com.tiritibambix.sharesonic.ui.player.NoArtworkThumb
import com.tiritibambix.sharesonic.ui.player.PlayerState
import com.tiritibambix.sharesonic.ui.player.PlayerViewModel
import com.tiritibambix.sharesonic.ui.player.rememberAmbientColor
import com.tiritibambix.sharesonic.ui.theme.borderSoft
import com.tiritibambix.sharesonic.ui.theme.textSecondary
import com.tiritibambix.sharesonic.utils.LocalIsTV
import com.tiritibambix.sharesonic.utils.TvCircleShape
import com.tiritibambix.sharesonic.utils.TvListFocus
import com.tiritibambix.sharesonic.utils.TvPillShape
import com.tiritibambix.sharesonic.utils.TvRefocusAfter
import com.tiritibambix.sharesonic.utils.TvRowShape
import com.tiritibambix.sharesonic.utils.rememberTvListFocus
import com.tiritibambix.sharesonic.utils.tvFocusRing
import com.tiritibambix.sharesonic.utils.tvPressKeys
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.time.LocalTime

private val ScreenPadding = 16.dp
private val TileWidth = 140.dp
private val TileShape = RoundedCornerShape(12.dp)

/** The part of the player this screen shows: not its position, which changes twice a second. */
private data class HomePlayer(val song: EntryDto?, val autoDj: Boolean)

private fun PlayerState.forHome() = HomePlayer(currentSong, autoDjEnabled)

/**
 * The opening screen: the folders in a row, then Velvet's Home (Auto-DJ, recently added,
 * continue listening, the same day a week / month / year ago, nostalgia, favourites), with
 * mixes and never-played songs in between.
 *
 * Tapping a song plays it, like everywhere else in the app. The shelves scroll sideways, so
 * the queue / playlist swipes of the song lists are in the long-press menu here.
 *
 * @param foldersViewModel the root folder browser: library roots, and the folder actions.
 * @param onOpenLibrary opens the library root in the folder browser.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    foldersViewModel: FolderBrowserViewModel,
    playerViewModel: PlayerViewModel,
    lifecycle: Lifecycle,
    drawerActions: DrawerActions,
    onOpenFolder: (path: String, name: String) -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenMix: (HomeMix) -> Unit,
    onOpenNowPlaying: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onShareCreated: (url: String) -> Unit,
) {
    val isTV = LocalIsTV.current
    val home by viewModel.state.collectAsState()
    val session by viewModel.session.collectAsState()
    val roots by foldersViewModel.state.collectAsState()
    val shareState by foldersViewModel.shareState.collectAsState()
    val playlists by foldersViewModel.playlists.collectAsState()
    val similarArtists by playerViewModel.similarArtists.collectAsState()
    val initialPlayer = remember(playerViewModel) { playerViewModel.state.value.forHome() }
    val player by remember(playerViewModel) {
        playerViewModel.state.map { it.forHome() }.distinctUntilChanged()
    }.collectAsState(initial = initialPlayer)

    // Up to date each time the screen shows: back from a folder, or from another app.
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshIfStale()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(roots) {
        (roots as? BrowserState.Ready)?.let { viewModel.setRoots(it.entries) }
    }

    // ── Actions ───────────────────────────────────────────────────────────────

    var songMenu by remember { mutableStateOf<EntryDto?>(null) }
    var folderMenu by remember { mutableStateOf<EntryDto?>(null) }
    var songToAdd by remember { mutableStateOf<EntryDto?>(null) }
    var shareTarget by remember { mutableStateOf<EntryDto?>(null) }
    /** A folder is being collected (play all / shuffle). */
    var collecting by remember { mutableStateOf(false) }
    // (title string res, message) of a failed play all / shuffle.
    var actionError by remember { mutableStateOf<Pair<Int, String>?>(null) }

    val foundArt by playerViewModel.covers.found.collectAsState()
    fun artOf(song: EntryDto): String? = song.coverArt ?: foundArt[song.id]
    fun albumArtOf(album: RecentAlbum): String? = album.coverArt ?: foundArt[album.sampleSong]
    fun coverUrl(artFile: String?): String? = artFile?.let { session?.thumbnailUrl(it) }

    fun play(song: EntryDto) {
        playerViewModel.playSong(song.copy(coverArt = artOf(song)))
        onOpenNowPlaying()
    }

    fun shuffle(path: String) {
        if (collecting) return
        collecting = true
        foldersViewModel.shuffleCurrent(
            path = path,
            onReady = { songs ->
                collecting = false
                playerViewModel.playShuffled(songs)
                onOpenNowPlaying()
            },
            onError = { err ->
                collecting = false
                actionError = R.string.browser_shuffle to err
            }
        )
    }

    fun playAll(path: String) {
        if (collecting) return
        collecting = true
        foldersViewModel.playAllFolder(
            path = path,
            onReady = { songs ->
                collecting = false
                playerViewModel.playQueue(songs)
                onOpenNowPlaying()
            },
            onError = { err ->
                collecting = false
                actionError = R.string.browser_play_all to err
            }
        )
    }

    LaunchedEffect(songToAdd) { if (songToAdd != null) foldersViewModel.loadPlaylists() }
    LaunchedEffect(shareState) {
        (shareState as? ShareState.Done)?.let {
            onShareCreated(it.url)
            foldersViewModel.clearShareState()
        }
    }

    // ── TV focus ──────────────────────────────────────────────────────────────
    // On entry: the tile that was opened when coming back, else the first folder.

    val focus = rememberTvListFocus(isTV)
    val firstFolderKey = home.folders?.firstOrNull()?.let { focusKey(SHELF_FOLDERS, it.id) }
    LaunchedEffect(isTV, firstFolderKey != null) {
        if (!isTV || firstFolderKey == null) return@LaunchedEffect
        for (key in listOfNotNull(focus.last, firstFolderKey).distinct()) {
            repeat(10) {
                withFrameNanos { }
                if (runCatching { focus.requester(key).requestFocus() }.isSuccess) return@LaunchedEffect
            }
        }
    }
    val modalOpen = songMenu != null || folderMenu != null || songToAdd != null || shareTarget != null
    TvRefocusAfter(isTV, modalOpen) {
        focus.last?.let { runCatching { focus.requester(it).requestFocus() } }
    }

    // ── Screen ────────────────────────────────────────────────────────────────

    val drawer = rememberAppDrawerState()
    val contentBlur by animateDpAsState(
        targetValue = when {
            modalOpen -> 18.dp
            drawer.isOpen -> 14.dp
            else -> 0.dp
        },
        label = "contentBlur"
    )
    // Keep the last shelf clear of the mini player.
    val bottomPadding by animateDpAsState(
        targetValue = if (player.song != null) 90.dp else 24.dp,
        label = "listBottomPadding"
    )

    AppDrawer(state = drawer, actions = drawerActions) {
        Scaffold(
            modifier = Modifier.blur(contentBlur),
            topBar = {
                TopAppBar(
                    expandedHeight = 40.dp,
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                        scrolledContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                    ),
                    title = {
                        Text(
                            stringResource(R.string.app_name),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleSmall
                        )
                    },
                    navigationIcon = { DrawerMenuButton(drawer) },
                    actions = {
                        val button = Modifier.tvFocusRing(isTV, TvCircleShape).size(36.dp)
                        // Shuffle the whole library.
                        IconButton(onClick = { shuffle(Screen.Browser.ROOT) }, modifier = button) {
                            if (collecting)
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            else
                                Icon(Icons.Default.Shuffle, contentDescription = stringResource(R.string.browser_shuffle), modifier = Modifier.size(20.dp))
                        }
                        IconButton(onClick = onOpenSearch, modifier = button) {
                            Icon(Icons.Default.Search, contentDescription = stringResource(R.string.browser_search), modifier = Modifier.size(20.dp))
                        }
                        IconButton(onClick = onOpenPlaylists, modifier = button) {
                            Icon(Icons.Default.QueueMusic, contentDescription = stringResource(R.string.browser_playlists), modifier = Modifier.size(20.dp))
                        }
                    }
                )
            }
        ) { padding ->
            PullToRefresh(
                refreshing = home.refreshing,
                onRefresh = { foldersViewModel.refresh(); viewModel.pullRefresh() },
                modifier = Modifier.padding(padding).fillMaxSize(),
            ) {
                LazyColumn(
                    state = rememberLazyListState(),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 8.dp, bottom = bottomPadding),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    item(key = SHELF_FOLDERS) {
                        FolderShelf(
                            folders = home.folders,
                            // Once known, the folders stay when reloading them fails.
                            error = (roots as? BrowserState.Error)?.message?.takeIf { home.folders == null },
                            focus = focus,
                            onOpenAll = {
                                val parent = home.foldersParent
                                if (parent == null) onOpenLibrary() else onOpenFolder(parent.id, parent.displayName)
                            },
                            onOpen = { onOpenFolder(it.id, it.displayName) },
                            onMenu = { folderMenu = it },
                            onRetry = { foldersViewModel.refresh(); viewModel.refresh() },
                        )
                    }

                    item(key = "greeting") { Greeting(home) }

                    // Follows the playing song, else what was played last.
                    val seed = player.song ?: home.continueListening.firstOrNull()
                    if (seed != null) {
                        item(key = "vibe") {
                            val covers = (listOf(artOf(seed)) +
                                home.continueListening.map { artOf(it) } +
                                home.recentAlbums.map { albumArtOf(it) })
                                .filterNotNull().distinct().take(FAN_X.size)
                            val names = listOfNotNull(seed.artist?.takeIf { it.isNotBlank() }) +
                                (if (player.song != null && player.autoDj) similarArtists else emptyList())
                            VibeCard(
                                title = seed.displayName,
                                artists = names.distinctBy { it.lowercase() }.take(3),
                                coverUrls = covers.mapNotNull { coverUrl(it) },
                                autoDjOn = player.autoDj,
                                onStart = { playerViewModel.startAutoDjFrom(seed.copy(coverArt = artOf(seed))) },
                            )
                        }
                    }

                    if (home.recentAlbums.isNotEmpty()) {
                        item(key = SHELF_ADDED) {
                            Shelf(
                                title = stringResource(R.string.home_recently_added),
                                badge = stringResource(R.string.home_badge_new),
                            ) {
                                items(home.recentAlbums, key = { it.path }) { album ->
                                    if (album.coverArt == null) {
                                        LaunchedEffect(album.sampleSong) { playerViewModel.covers.findSong(album.sampleSong) }
                                    }
                                    CoverTile(
                                        title = album.name,
                                        subtitle = if (album.variousArtists) stringResource(R.string.home_various_artists)
                                            else album.artist,
                                        coverUrl = coverUrl(albumArtOf(album)),
                                        seedKey = album.path,
                                        count = album.newSongs.takeIf { it > 1 },
                                        focusModifier = focus.itemModifier(focusKey(SHELF_ADDED, album.path)),
                                        onClick = { onOpenFolder(album.path, album.name) },
                                        onLongClick = {
                                            folderMenu = EntryDto(id = album.path, title = album.name, isDir = true, path = album.path)
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // One shelf of songs; nothing when it is empty.
                    fun songShelf(key: String, titleRes: Int, songs: List<EntryDto>) {
                        if (songs.isEmpty()) return
                        item(key = key) {
                            Shelf(title = stringResource(titleRes)) {
                                items(songs, key = { it.id }) { song ->
                                    if (song.coverArt == null) {
                                        LaunchedEffect(song.id) { playerViewModel.covers.findSong(song.id) }
                                    }
                                    CoverTile(
                                        title = song.displayName,
                                        subtitle = song.artist,
                                        coverUrl = coverUrl(artOf(song)),
                                        seedKey = song.id,
                                        focusModifier = focus.itemModifier(focusKey(key, song.id)),
                                        onClick = { play(song) },
                                        onLongClick = { songMenu = song },
                                    )
                                }
                            }
                        }
                    }

                    songShelf("continue", R.string.home_continue, home.continueListening)
                    if (home.mixes.isNotEmpty()) {
                        item(key = SHELF_MIXES) {
                            Shelf(title = stringResource(R.string.home_mixes)) {
                                // No key: the mixes come in one by one, and a row with keys stays on
                                // the card it shows, leaving one added before it out of sight.
                                items(home.mixes) { mix ->
                                    val front = mix.songs.firstOrNull { it.coverArt != null } ?: mix.songs.first()
                                    if (front.coverArt == null) {
                                        LaunchedEffect(front.id) { playerViewModel.covers.findSong(front.id) }
                                    }
                                    MixTile(
                                        mix = mix,
                                        coverUrl = coverUrl(artOf(front)),
                                        focusModifier = focus.itemModifier(focusKey(SHELF_MIXES, mix.key)),
                                        onOpen = { onOpenMix(mix) },
                                        onPlay = {
                                            playerViewModel.playQueue(mix.songs, PlayContext.PLAYLIST)
                                            onOpenNowPlaying()
                                        },
                                    )
                                }
                            }
                        }
                    }
                    home.days.forEach { day ->
                        dayTitle(day.key)?.let { songShelf(day.key, it, day.songs) }
                    }
                    songShelf("gems", R.string.home_gems, home.gems)
                    songShelf("nostalgia", R.string.home_nostalgia, home.nostalgia)
                    songShelf("favourites", R.string.home_favourites, home.favourites)
                    songShelf("mostPlayed", R.string.home_most_played, home.mostPlayed)

                    if (home.loading) {
                        item(key = "loading") {
                            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                            }
                        }
                    }
                }

                if (shareState is ShareState.Loading) {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
            }
        }
    }

    // ── Menus and dialogs, over the blurred screen ────────────────────────────

    songMenu?.let { song ->
        FrostedSongContextMenu(
            song = song,
            onPlay = { play(song) },
            onPlayNext = { playerViewModel.playNext(song.copy(coverArt = artOf(song))) },
            onAddToQueue = { playerViewModel.addToQueue(song.copy(coverArt = artOf(song))) },
            onAddToPlaylist = { songToAdd = song },
            onDismiss = { songMenu = null },
        )
    }
    folderMenu?.let { folder ->
        FrostedFolderContextMenu(
            folder = folder,
            onPlayAll = { playAll(folder.id) },
            onShuffle = { shuffle(folder.id) },
            onShare = { shareTarget = folder },
            onDismiss = { folderMenu = null },
        )
    }
    songToAdd?.let { song ->
        FrostedPlaylistPicker(
            title = stringResource(R.string.browser_pick_playlist),
            subtitle = song.displayName + (song.artist?.takeIf { it.isNotBlank() }?.let { "  ·  $it" } ?: ""),
            playlists = playlists,
            onPick = { name ->
                foldersViewModel.addToPlaylist(song.id, name)
                songToAdd = null
            },
            onCreate = { name ->
                foldersViewModel.createPlaylistAndAdd(name, song.id)
                songToAdd = null
            },
            onDismiss = { songToAdd = null },
        )
    }
    shareTarget?.let { target ->
        FrostedShareExpiryDialog(
            onConfirm = { expiryDays ->
                shareTarget = null
                foldersViewModel.shareEntry(target, expiryDays)
            },
            onDismiss = { shareTarget = null },
        )
    }
    (shareState as? ShareState.Error)?.let { error ->
        ErrorDialog(R.string.common_share, error.message) { foldersViewModel.clearShareState() }
    }
    actionError?.let { (titleRes, message) ->
        ErrorDialog(titleRes, message) { actionError = null }
    }
}

/** Pulling [content] down reloads it. Not on TV, where nothing can be pulled. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PullToRefresh(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    if (LocalIsTV.current) Box(modifier, content = content)
    else PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        modifier = modifier,
        content = content,
    )
}

private const val SHELF_FOLDERS = "folders"
private const val SHELF_ADDED = "recentlyAdded"
private const val SHELF_MIXES = "mixes"

/** The same song can sit in several shelves: a tile is identified by both. */
private fun focusKey(shelf: String, id: String) = "$shelf|$id"

/** Title of a [com.tiritibambix.sharesonic.data.HomeDay] shelf; null for a key this version doesn't know. */
private fun dayTitle(key: String): Int? = when (key) {
    "yesterday" -> R.string.home_yesterday
    "lastWeekSameDay" -> R.string.home_last_week
    "lastMonthSameDay" -> R.string.home_last_month
    "lastYearSameDay" -> R.string.home_last_year
    else -> null
}

@Composable
private fun ErrorDialog(titleRes: Int, message: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(titleRes)) },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_ok)) } }
    )
}

// ── Folders ───────────────────────────────────────────────────────────────────

/** The folders, as small icon + name tiles. [folders] is null until they are known. */
@Composable
private fun FolderShelf(
    folders: List<EntryDto>?,
    error: String?,
    focus: TvListFocus,
    onOpenAll: () -> Unit,
    onOpen: (EntryDto) -> Unit,
    onMenu: (EntryDto) -> Unit,
    onRetry: () -> Unit,
) {
    val isTV = LocalIsTV.current
    if (error != null) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = ScreenPadding, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(error, color = MaterialTheme.colorScheme.error)
            Button(onClick = onRetry, modifier = Modifier.tvFocusRing(isTV, TvPillShape)) {
                Text(stringResource(R.string.common_retry))
            }
        }
        return
    }
    Shelf(title = stringResource(R.string.home_folders), spacing = 8, onOpenAll = onOpenAll) {
        if (folders == null) {
            // Same height as the tiles, so the page doesn't jump when they arrive.
            item { Spacer(Modifier.height(FolderTileHeight)) }
        } else {
            items(folders, key = { it.id }) { folder ->
                FolderTile(
                    name = folder.displayName,
                    focusModifier = focus.itemModifier(focusKey(SHELF_FOLDERS, folder.id)),
                    onClick = { onOpen(folder) },
                    onLongClick = { onMenu(folder) },
                )
            }
        }
    }
}

private val FolderTileHeight = 44.dp

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderTile(
    name: String,
    focusModifier: Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val isTV = LocalIsTV.current
    val shape = RoundedCornerShape(12.dp)
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.borderSoft),
        modifier = focusModifier
            .tvPressKeys(isTV, onClick, onLongClick)
            .tvFocusRing(isTV, shape)
            .clip(shape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = stringResource(R.string.common_more),
            )
    ) {
        Row(
            modifier = Modifier.height(FolderTileHeight).padding(start = 12.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Default.Folder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Text(
                name,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 180.dp)
            )
        }
    }
}

// ── Greeting ──────────────────────────────────────────────────────────────────

@OptIn(ExperimentalComposeUiApi::class) // pluralStringResource, on older Compose
@Composable
private fun Greeting(home: HomeState) {
    val hour = LocalTime.now().hour
    val hello = stringResource(
        when {
            hour < 12 -> R.string.home_greeting_morning
            hour < 18 -> R.string.home_greeting_afternoon
            else -> R.string.home_greeting_evening
        }
    )
    val name = home.username.trim().replaceFirstChar { it.uppercase() }
    val stats = buildList<AnnotatedString> {
        if (home.todayCount > 0) add(
            boldNumber(pluralStringResource(R.plurals.home_stat_today, home.todayCount, home.todayCount), home.todayCount)
        )
        if (home.weekCount > 0) add(
            boldNumber(stringResource(R.string.home_stat_week, home.weekCount), home.weekCount)
        )
        // One day is not a streak.
        if (home.streak > 1) add(
            boldNumber(
                pluralStringResource(R.plurals.home_stat_streak, home.streak, home.streak),
                home.streak,
                MaterialTheme.colorScheme.primary,
            )
        )
    }
    Column(
        modifier = Modifier.padding(horizontal = ScreenPadding),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            if (name.isEmpty()) hello else stringResource(R.string.home_greeting_named, hello, name),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        if (stats.isNotEmpty()) {
            Text(
                buildAnnotatedString {
                    stats.forEachIndexed { i, stat ->
                        if (i > 0) append("  ·  ")
                        append(stat)
                    }
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.textSecondary,
            )
        }
    }
}

/** [text] with [number] in bold, wherever the translation puts it. */
@Composable
private fun boldNumber(
    text: String,
    number: Int,
    color: Color = MaterialTheme.colorScheme.onSurface,
): AnnotatedString = buildAnnotatedString {
    val digits = number.toString()
    val at = text.indexOf(digits)
    if (at < 0) {
        append(text)
    } else {
        append(text.substring(0, at))
        withStyle(SpanStyle(color = color, fontWeight = FontWeight.Bold)) { append(digits) }
        append(text.substring(at + digits.length))
    }
}

// ── Auto-DJ card ──────────────────────────────────────────────────────────────

/** Where each cover of the fan goes: left offset, drop and tilt. */
private val FAN_X = listOf(0, 48, 96, 142)
private val FAN_Y = listOf(0, -6, 0, 8)
private val FAN_TILT = listOf(-9f, -3f, 4f, 10f)
private const val FAN_COVER = 110

/** Velvet's "Keep the vibe going": what Auto-DJ is, or would be, carrying on from. */
@Composable
private fun VibeCard(
    title: String,
    artists: List<String>,
    coverUrls: List<String>,
    autoDjOn: Boolean,
    onStart: () -> Unit,
) {
    val glow = rememberAmbientColor(coverUrls.firstOrNull(), vibrant = true)
        ?: MaterialTheme.colorScheme.primary
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = ScreenPadding)) {
        val wide = maxWidth >= 560.dp
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.borderSoft),
            modifier = Modifier.fillMaxWidth(),
        ) {
            // Halo in the colour of the cover, behind the fan and fading towards the text.
            val halo = Modifier.drawBehind {
                val center = if (wide) Offset(size.width * 0.8f, size.height / 2f)
                    else Offset(size.width / 2f, size.height * 0.3f)
                drawRect(
                    Brush.radialGradient(
                        colors = listOf(glow.copy(alpha = 0.38f), Color.Transparent),
                        center = center,
                        radius = (size.width * if (wide) 0.45f else 0.7f).coerceAtLeast(1f),
                    )
                )
            }
            if (wide) {
                Row(
                    modifier = halo.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    VibeText(title, artists, autoDjOn, onStart, Modifier.weight(1f))
                    CoverFan(coverUrls)
                }
            } else {
                Column(
                    modifier = halo.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CoverFan(coverUrls, Modifier.align(Alignment.CenterHorizontally))
                    VibeText(title, artists, autoDjOn, onStart, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun VibeText(
    title: String,
    artists: List<String>,
    autoDjOn: Boolean,
    onStart: () -> Unit,
    modifier: Modifier,
) {
    val isTV = LocalIsTV.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (autoDjOn) {
                Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
            }
            Text(
                stringResource(if (autoDjOn) R.string.home_vibe_on else R.string.home_vibe_off),
                style = MaterialTheme.typography.labelLarge,
                color = if (autoDjOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.textSecondary,
            )
        }
        Text(
            stringResource(R.string.home_vibe_title, title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (artists.isNotEmpty()) {
            Text(
                artists.joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!autoDjOn) {
            Button(
                onClick = onStart,
                modifier = Modifier.padding(top = 8.dp).tvFocusRing(isTV, TvPillShape),
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.home_vibe_start))
            }
        }
    }
}

/** Up to four covers, fanned like a hand of cards. */
@Composable
private fun CoverFan(urls: List<String>, modifier: Modifier = Modifier) {
    val covers = urls.take(FAN_X.size)
    if (covers.isEmpty()) return
    Box(
        modifier = modifier.size(width = (FAN_X[covers.lastIndex] + FAN_COVER).dp, height = (FAN_COVER + 30).dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        covers.forEachIndexed { i, url ->
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .offset(x = FAN_X[i].dp, y = FAN_Y[i].dp)
                    .size(FAN_COVER.dp)
                    .graphicsLayer { rotationZ = FAN_TILT[i] }
                    .shadow(8.dp, TileShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            )
        }
    }
}

// ── Shelves ───────────────────────────────────────────────────────────────────

/**
 * A titled row of tiles that scrolls sideways.
 *
 * @param onOpenAll makes the title a button (with a chevron) leading to the full list.
 */
@Composable
private fun Shelf(
    title: String,
    badge: String? = null,
    spacing: Int = 14,
    onOpenAll: (() -> Unit)? = null,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    val isTV = LocalIsTV.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier
                .padding(horizontal = ScreenPadding - 4.dp)
                .then(
                    if (onOpenAll == null) Modifier
                    else Modifier
                        .tvFocusRing(isTV, TvRowShape, 1.02f)
                        .clip(TvRowShape)
                        .clickable(onClick = onOpenAll)
                )
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            if (badge != null) {
                Text(
                    badge,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                )
            }
            if (onOpenAll != null) {
                Icon(
                    Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.textSecondary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        LazyRow(
            // The vertical padding leaves room for the zoom of a focused tile (TV).
            contentPadding = PaddingValues(horizontal = ScreenPadding, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(spacing.dp),
            content = content,
        )
    }
}

/** A cover with a title and an optional second line. [count] shows in a corner of the cover. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CoverTile(
    title: String,
    subtitle: String?,
    coverUrl: String?,
    seedKey: String,
    focusModifier: Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    count: Int? = null,
) {
    val isTV = LocalIsTV.current
    Column(
        modifier = focusModifier
            .width(TileWidth)
            .tvPressKeys(isTV, onClick, onLongClick)
            .tvFocusRing(isTV, TileShape)
            .clip(TileShape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = stringResource(R.string.common_more),
            )
            .padding(bottom = 4.dp)
    ) {
        Box(Modifier.size(TileWidth)) {
            if (coverUrl != null) {
                AsyncImage(
                    model = coverUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(TileShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                )
            } else {
                NoArtworkThumb(seedKey = seedKey, modifier = Modifier.fillMaxSize(), shape = TileShape)
            }
            if (count != null) {
                Text(
                    count.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                        .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                )
            }
        }
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 2.dp, end = 2.dp, top = 8.dp)
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 2.dp)
            )
        }
    }
}

// ── Mixes ─────────────────────────────────────────────────────────────────────

private val MixWidth = 160.dp
/** How much each card of the pile shows above the one in front of it. */
private val MixPeek = 6.dp

@Composable
internal fun mixTitle(mix: HomeMix): String = when (mix.kind) {
    MixKind.THIS_HOUR -> stringResource(R.string.home_mix_hour)
    MixKind.FORGOTTEN -> stringResource(R.string.home_mix_forgotten)
    MixKind.BECAUSE -> stringResource(R.string.home_mix_because, mix.artist.orEmpty())
}

/**
 * A mix, as a cover on top of a pile of cards in its colour. The pill with the number of
 * songs plays it; so does a long press, which is the way on TV (a button inside a tile
 * can't be reached with a remote).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MixTile(
    mix: HomeMix,
    coverUrl: String?,
    focusModifier: Modifier,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
) {
    val isTV = LocalIsTV.current
    val tint = rememberAmbientColor(coverUrl, vibrant = true) ?: MaterialTheme.colorScheme.primary
    Column(
        modifier = focusModifier
            .width(MixWidth)
            .tvPressKeys(isTV, onOpen, onPlay)
            .tvFocusRing(isTV, TileShape)
            .clip(TileShape)
            .combinedClickable(
                onClick = onOpen,
                onLongClick = onPlay,
                onLongClickLabel = stringResource(R.string.home_mix_play),
            )
            .padding(bottom = 4.dp)
    ) {
        Box(Modifier.size(width = MixWidth, height = MixWidth + MixPeek * 2)) {
            MixCard(tint.copy(alpha = 0.35f), inset = 20.dp, top = 0.dp)
            MixCard(tint.copy(alpha = 0.65f), inset = 10.dp, top = MixPeek)
            val cover = Modifier.align(Alignment.BottomCenter).size(MixWidth)
            if (coverUrl != null) {
                AsyncImage(
                    model = coverUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = cover.clip(TileShape).background(MaterialTheme.colorScheme.surfaceVariant)
                )
            } else {
                // Opaque, or the cards behind would show through.
                Box(cover.background(MaterialTheme.colorScheme.surfaceVariant, TileShape)) {
                    NoArtworkThumb(seedKey = mix.key, modifier = Modifier.fillMaxSize(), shape = TileShape)
                }
            }
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.65f))
                    .then(
                        if (isTV) Modifier
                        else Modifier.clickable(
                            onClickLabel = stringResource(R.string.home_mix_play),
                            onClick = onPlay,
                        )
                    )
                    .padding(start = 8.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                Text(mix.songs.size.toString(), style = MaterialTheme.typography.labelLarge, color = Color.White)
            }
        }
        Text(
            mixTitle(mix),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 2.dp, end = 2.dp, top = 8.dp)
        )
        Text(
            mix.songs.take(4).joinToString(", ") { it.displayName },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp)
        )
    }
}

/** One of the cards behind the cover of a mix, of which only the top edge shows. */
@Composable
private fun BoxScope.MixCard(color: Color, inset: Dp, top: Dp) {
    Box(
        Modifier
            .align(Alignment.TopCenter)
            .padding(start = inset, end = inset, top = top)
            .fillMaxWidth()
            .height(40.dp)
            .background(color, TileShape)
    )
}
