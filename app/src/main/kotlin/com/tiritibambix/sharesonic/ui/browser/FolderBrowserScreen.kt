package com.tiritibambix.sharesonic.ui.browser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.clickable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.tiritibambix.sharesonic.playback.PlayContext
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.data.api.models.EntryDto
import com.tiritibambix.sharesonic.ui.components.FrostedPlaylistPicker
import com.tiritibambix.sharesonic.ui.components.FrostedShareExpiryDialog
import com.tiritibambix.sharesonic.ui.player.PlayerViewModel
import com.tiritibambix.sharesonic.ui.theme.textSecondary
import com.tiritibambix.sharesonic.utils.LocalIsTV
import com.tiritibambix.sharesonic.utils.TvCircleShape
import com.tiritibambix.sharesonic.utils.TvInitialFocus
import com.tiritibambix.sharesonic.utils.TvListFocusEffect
import com.tiritibambix.sharesonic.utils.TvPillShape
import com.tiritibambix.sharesonic.utils.TvRefocusAfter
import com.tiritibambix.sharesonic.utils.TvRowShape
import com.tiritibambix.sharesonic.utils.rememberTvListFocus
import com.tiritibambix.sharesonic.utils.tvFocusRing
import com.tiritibambix.sharesonic.utils.tvFocusTrap
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun FolderBrowserScreen(
    folderName: String,
    viewModel: FolderBrowserViewModel,
    playerViewModel: PlayerViewModel,
    onOpenFolder: (id: String, name: String) -> Unit,
    onOpenServerSettings: () -> Unit,
    onOpenAutoDjSettings: () -> Unit,
    onOpenThemeSettings: () -> Unit,
    onOpenLanguageSettings: () -> Unit,
    onOpenPublicLinks: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenNowPlaying: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onGoRoot: () -> Unit,
    onShareCreated: (url: String) -> Unit
) {
    val isTV = LocalIsTV.current
    val state by viewModel.state.collectAsState()
    val shareState by viewModel.shareState.collectAsState()
    val playerState by playerViewModel.state.collectAsState()
    val folderArt by viewModel.folderArt.collectAsState()

    // Animate FAB and list padding up when the mini player bar is visible
    val miniPlayerVisible = playerState.currentSong != null
    val fabBottomPadding by animateDpAsState(
        targetValue = if (miniPlayerVisible) 68.dp else 0.dp,
        label = "fabBottomPadding"
    )
    val listBottomPadding by animateDpAsState(
        targetValue = if (miniPlayerVisible) 156.dp else 88.dp,
        label = "listBottomPadding"
    )

    var contextEntry by remember { mutableStateOf<EntryDto?>(null) }
    var showContextMenu by remember { mutableStateOf(false) }
    // Entry awaiting an expiry-days choice before its share link is created.
    var shareExpiryTarget by remember { mutableStateOf<EntryDto?>(null) }
    var shuffleLoading by remember { mutableStateOf(false) }
    var playAllLoading by remember { mutableStateOf(false) }
    // (title string res, message) of a failed folder action — Shuffle or Play all —
    // so the error dialog is titled after the action that actually failed.
    var actionError by remember { mutableStateOf<Pair<Int, String>?>(null) }

    /**
     * Shuffle [path], or the folder currently on screen when null (FAB / top bar).
     * The long-press context menu passes the pressed folder's id.
     */
    fun triggerShuffle(path: String? = null) {
        shuffleLoading = true
        val onReady: (List<EntryDto>) -> Unit = { songs ->
            shuffleLoading = false
            playerViewModel.playQueue(songs, PlayContext.SHUFFLE)
            onOpenNowPlaying()
        }
        val onError: (String) -> Unit = { err ->
            shuffleLoading = false
            actionError = R.string.browser_shuffle to err
        }
        if (path == null) viewModel.shuffleCurrent(onReady = onReady, onError = onError)
        else viewModel.shuffleCurrent(path = path, onReady = onReady, onError = onError)
    }

    /**
     * Play [path]'s whole subtree in deterministic order, or the folder currently
     * on screen when null. The long-press context menu passes the pressed
     * folder's id — not the displayed parent.
     */
    fun triggerPlayAll(path: String? = null) {
        playAllLoading = true
        val onReady: (List<EntryDto>) -> Unit = { songs ->
            playAllLoading = false
            playerViewModel.playQueue(songs)
            onOpenNowPlaying()
        }
        val onError: (String) -> Unit = { err ->
            playAllLoading = false
            actionError = R.string.browser_play_all to err
        }
        if (path == null) viewModel.playAllFolder(onReady = onReady, onError = onError)
        else viewModel.playAllFolder(path = path, onReady = onReady, onError = onError)
    }

    // ── Swipe-to-add-to-playlist state ────────────────────────────────────────
    var songToAdd by remember { mutableStateOf<EntryDto?>(null) }
    var showPlaylistPicker by remember { mutableStateOf(false) }
    val playlists by viewModel.playlists.collectAsState()

    // Load playlists lazily when the picker is first opened
    LaunchedEffect(showPlaylistPicker) {
        if (showPlaylistPicker) viewModel.loadPlaylists()
    }

    // ── Letter strip state ────────────────────────────────────────────────────
    val listState = rememberLazyListState()
    val haptic = LocalHapticFeedback.current
    var draggingLetter by remember { mutableStateOf<Char?>(null) }

    // Build letter → first-item-index map whenever the entry list changes.
    // Computed at top level (not inside `when`) to comply with Compose rules.
    val entries = (state as? BrowserState.Ready)?.entries ?: emptyList()

    // "Play all" for the folder on screen. Leaf folder (tracks, no subfolders):
    // play the visible tracks instantly in their displayed order — no network.
    // Folder with subfolders: "all content" means the subtree, so collect it
    // server-side in deterministic path order, the same way Shuffle collects it.
    val hasTracks = entries.any { !it.isDir }
    val isLeafFolder = hasTracks && entries.none { it.isDir }
    fun playInOrder() {
        if (isLeafFolder) {
            playerViewModel.playQueue(entries.filter { !it.isDir })
            onOpenNowPlaying()
        } else {
            triggerPlayAll()
        }
    }

    val letterIndex: Map<Char, Int> = remember(entries) {
        buildMap {
            entries.forEachIndexed { idx, entry ->
                val ch = entry.displayName.firstOrNull() ?: return@forEachIndexed
                val key = if (ch.isLetter()) ch.uppercaseChar() else '#'
                if (!containsKey(key)) put(key, idx)
            }
        }
    }
    val letters: List<Char> = remember(letterIndex) { letterIndex.keys.toList() }

    // Reset drag state when the folder changes
    LaunchedEffect(entries) { draggingLetter = null }

    // TV: initial focus on the first row, and back on the row that was opened
    // when returning to this folder (the key is saved with the back-stack entry).
    val listFocus = rememberTvListFocus(isTV)
    TvListFocusEffect(listFocus, listState, keys = entries.map { it.id })

    LaunchedEffect(shareState) {
        if (shareState is ShareState.Done) {
            onShareCreated((shareState as ShareState.Done).url)
            viewModel.clearShareState()
        }
    }

    // ── Navigation drawer ─────────────────────────────────────────────────────
    // Classic hamburger menu, top-left — replaces the old top-right gear icon.
    // ModalNavigationDrawer natively supports the partial fold/unfold drag gesture
    // (swipe from the edge to peek it open, or drag the open drawer to dismiss).
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val drawerScope = rememberCoroutineScope()
    fun closeDrawer() = drawerScope.launch { drawerState.close() }
    // TV: ModalNavigationDrawer captures focus on its drawerContent slot when open
    // (even when that slot is empty), making our AnimatedVisibility overlay
    // unreachable via D-pad. Use a plain Boolean instead so the phone drawer
    // state and the TV overlay state never interfere.
    var showTVDrawer by remember { mutableStateOf(false) }
    val drawerOpen = if (isTV) showTVDrawer else drawerState.isOpen
    // Back closes the drawer (it would otherwise leave the folder, or quit the app at
    // the library root). TV: focus returns to the hamburger.
    val tvMenuButton = remember { FocusRequester() }
    BackHandler(enabled = drawerOpen) {
        if (isTV) showTVDrawer = false else closeDrawer()
    }
    TvRefocusAfter(isTV, showTVDrawer) { runCatching { tvMenuButton.requestFocus() } }
    // TV: when a menu / picker / prompt closes, put focus back on the row it was
    // opened from instead of dropping it.
    TvRefocusAfter(isTV, showContextMenu || showPlaylistPicker || shareExpiryTarget != null) {
        listFocus.pendingKey = listFocus.last
    }

    // Frosted-glass cue: blur the browser behind the drawer while it's open, and
    // size the sheet to ~80% of the screen width so a blurred sliver of the browser
    // stays visible (and tappable-to-dismiss) on the right — making it obvious that
    // there's content behind the drawer and a way back out besides the swipe gesture.
    val contentBlur by animateDpAsState(
        targetValue = when {
            showPlaylistPicker || showContextMenu || shareExpiryTarget != null -> 18.dp
            drawerOpen -> 14.dp
            else -> 0.dp
        },
        label = "contentBlur"
    )

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = !isTV,
        drawerContent = {
            // Phone: render the sheet sized to 80% of the screen width.
            // TV: intentionally empty — ModalNavigationDrawer's offset-based hide mechanism
            // doesn't work on TV (the sheet stays at x=0 even when "closed", covering the
            // browser). The actual drawer panel is provided by the AnimatedVisibility overlay
            // inside the Box below, driven by the same drawerState.
            if (!isTV) {
                BoxWithConstraints {
                    ModalDrawerSheet(modifier = Modifier.width(maxWidth * 0.8f)) {
                        DrawerMenuItems(
                            onClose = { closeDrawer() },
                            onOpenServerSettings = onOpenServerSettings,
                            onOpenAutoDjSettings = onOpenAutoDjSettings,
                            onOpenThemeSettings = onOpenThemeSettings,
                            onOpenLanguageSettings = onOpenLanguageSettings,
                            onOpenPublicLinks = onOpenPublicLinks,
                            onOpenEqualizer = onOpenEqualizer
                        )
                    }
                }
            }
        }
    ) {
    Box(Modifier.fillMaxSize()) {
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
                    val displayName = if (folderName == "Library") stringResource(R.string.browser_library) else folderName
                    Text(displayName, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (isTV) showTVDrawer = true
                            else drawerScope.launch { drawerState.open() }
                        },
                        modifier = Modifier
                            .then(if (isTV) Modifier.focusRequester(tvMenuButton) else Modifier)
                            .tvFocusRing(isTV, TvCircleShape)
                            .size(36.dp)
                    ) {
                        Icon(Icons.Default.Menu, contentDescription = stringResource(R.string.common_menu), modifier = Modifier.size(20.dp))
                    }
                },
                actions = {
                    if (folderName != "Library") {
                        IconButton(onClick = onGoRoot, modifier = Modifier.tvFocusRing(isTV, TvCircleShape).size(36.dp)) {
                            Icon(Icons.Default.Home, contentDescription = stringResource(R.string.browser_home), modifier = Modifier.size(20.dp))
                        }
                    }
                    if (isTV) {
                        if (hasTracks) {
                            IconButton(onClick = ::playInOrder, modifier = Modifier.tvFocusRing(true, TvCircleShape).size(36.dp)) {
                                if (playAllLoading)
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                else
                                    Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.browser_play_all), modifier = Modifier.size(20.dp))
                            }
                        }
                        IconButton(onClick = { triggerShuffle() }, modifier = Modifier.tvFocusRing(true, TvCircleShape).size(36.dp)) {
                            if (shuffleLoading)
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            else
                                Icon(Icons.Default.Shuffle, contentDescription = stringResource(R.string.browser_shuffle), modifier = Modifier.size(20.dp))
                        }
                    }
                    IconButton(onClick = onOpenSearch, modifier = Modifier.tvFocusRing(isTV, TvCircleShape).size(36.dp)) {
                        Icon(Icons.Default.Search, contentDescription = stringResource(R.string.browser_search), modifier = Modifier.size(20.dp))
                    }
                    IconButton(onClick = onOpenPlaylists, modifier = Modifier.tvFocusRing(isTV, TvCircleShape).size(36.dp)) {
                        Icon(Icons.Default.QueueMusic, contentDescription = stringResource(R.string.browser_playlists), modifier = Modifier.size(20.dp))
                    }
                }
            )
        },
        floatingActionButton = {
            // Unreachable via D-pad on TV — Play-in-order/Shuffle are exposed in the
            // TopAppBar actions instead (see topBar above).
            if (!isTV) {
                // Column + Spacer: the Spacer grows when the mini player is visible,
                // pushing the FABs up above it without touching Scaffold's own FAB logic.
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Play all — shown whenever the folder holds at least one track
                    // (instant for leaf folders, recursive ordered collect when it
                    // has subfolders; see playInOrder), alongside Shuffle.
                    // Explicit primary/onPrimary — the M3 FAB default is
                    // primaryContainer, which the accent-override turns into a
                    // ~16 % alpha wash over surfaceVariant (dull/faded on a
                    // dark background). Using primary keeps Play + Shuffle
                    // visually alive whatever accent the user picks.
                    if (hasTracks) {
                        FloatingActionButton(
                            onClick = ::playInOrder,
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ) {
                            if (playAllLoading)
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            else
                                Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.browser_play_all))
                        }
                    }
                    FloatingActionButton(
                        onClick = { triggerShuffle() },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ) {
                        if (shuffleLoading)
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        else
                            Icon(Icons.Default.Shuffle, contentDescription = stringResource(R.string.browser_shuffle))
                    }
                    Spacer(modifier = Modifier.height(fabBottomPadding))
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize()) {
            when (val s = state) {
                is BrowserState.Loading -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }

                is BrowserState.Error -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(s.message, color = MaterialTheme.colorScheme.error)
                        Button(
                            onClick = { viewModel.refresh() },
                            modifier = Modifier.tvFocusRing(isTV, TvPillShape)
                        ) { Text(stringResource(R.string.common_retry)) }
                    }
                }

                is BrowserState.Ready -> {
                    if (s.entries.isEmpty()) {
                        Text(
                            stringResource(R.string.browser_no_files),
                            modifier = Modifier.align(Alignment.Center),
                            color = MaterialTheme.colorScheme.textSecondary
                        )
                    } else {
                        Box(modifier = Modifier.fillMaxSize()) {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    bottom = listBottomPadding,
                                    end = if (!isTV && letters.size >= 2) 28.dp else 0.dp
                                )
                            ) {
                                items(s.entries, key = { it.id }) { entry ->
                                    if (!entry.isDir) {
                                        if (isTV) {
                                            // TV: no swipe gestures — just the row; the context
                                            // menu (long-press on phone, "⋮" button here) exposes
                                            // "Add to queue" and "Add to playlist" via D-pad.
                                            Surface(color = MaterialTheme.colorScheme.surface) {
                                                EntryRow(
                                                    entry = entry,
                                                    coverArtUrl = entry.coverArt?.let { viewModel.coverArtUrl(it) },
                                                    isTV = true,
                                                    onClick = {
                                                        playerViewModel.playSong(entry)
                                                        onOpenNowPlaying()
                                                    },
                                                    onLongClick = {
                                                        contextEntry = entry
                                                        showContextMenu = true
                                                    },
                                                    onShowMenu = {
                                                        contextEntry = entry
                                                        showContextMenu = true
                                                    },
                                                    tvFocusModifier = listFocus.itemModifier(entry.id)
                                                )
                                            }
                                        } else {
                                        // Phone: swipe right → playlist picker | swipe left → add to queue
                                        val dismissState = rememberSwipeToDismissBoxState(
                                            confirmValueChange = { value ->
                                                when (value) {
                                                    SwipeToDismissBoxValue.StartToEnd -> {
                                                        songToAdd = entry
                                                        showPlaylistPicker = true
                                                    }
                                                    SwipeToDismissBoxValue.EndToStart -> {
                                                        playerViewModel.addToQueue(entry)
                                                    }
                                                    else -> {}
                                                }
                                                false // always bounce back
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
                                                    // Right side: add to queue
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
                                                    // Left side: add to playlist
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
                                                    entry = entry,
                                                    coverArtUrl = entry.coverArt?.let { viewModel.coverArtUrl(it) },
                                                    isTV = false,
                                                    onClick = {
                                                        playerViewModel.playSong(entry)
                                                        onOpenNowPlaying()
                                                    },
                                                    onLongClick = {
                                                        contextEntry = entry
                                                        showContextMenu = true
                                                    },
                                                    onShowMenu = null
                                                )
                                            }
                                        }
                                        } // end phone branch
                                    } else {
                                        // Folders: no swipe, direct row. Leaf folders (no
                                        // subdirectories) that contain an image get that
                                        // image as their thumbnail instead of the folder icon.
                                        LaunchedEffect(entry.id) {
                                            viewModel.loadFolderArt(entry.id)
                                        }
                                        val folderArtFile = folderArt[entry.id]
                                        EntryRow(
                                            entry = entry,
                                            coverArtUrl = folderArtFile?.let { viewModel.coverArtUrl(it) },
                                            isTV = isTV,
                                            onClick = { onOpenFolder(entry.id, entry.displayName) },
                                            onLongClick = {
                                                contextEntry = entry
                                                showContextMenu = true
                                            },
                                            onShowMenu = if (isTV) ({
                                                contextEntry = entry
                                                showContextMenu = true
                                            }) else null,
                                            tvFocusModifier = listFocus.itemModifier(entry.id)
                                        )
                                    }
                                    HorizontalDivider(thickness = 0.5.dp)
                                }
                            }

                            // LetterStrip uses a custom drag gesture — no D-pad
                            // equivalent possible, so it's hidden on TV.
                            if (!isTV && letters.size >= 2) {
                                LetterStrip(
                                    letters = letters,
                                    activeLetter = draggingLetter,
                                    letterIndex = letterIndex,
                                    listState = listState,
                                    haptic = haptic,
                                    onDragging = { draggingLetter = it },
                                    modifier = Modifier.align(Alignment.CenterEnd)
                                )
                            }
                        }
                    }
                }
            }

            // Floating letter bubble during strip drag
            draggingLetter?.let { LetterBubble(letter = it) }

            if (shareState is ShareState.Loading) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            }
        }
    }
    // ── TV overlay drawer ─────────────────────────────────────────────────────
    // Driven by the same drawerState as the phone drawer — the hamburger icon and
    // closeDrawer() work identically on both platforms.
    if (isTV) {
        AnimatedVisibility(
            visible = showTVDrawer,
            enter = slideInHorizontally { -it } + fadeIn(animationSpec = tween(200)),
            exit  = slideOutHorizontally { -it } + fadeOut(animationSpec = tween(200))
        ) {
            // Focus goes into the drawer when it opens and can't wander out of it
            // (arrows would otherwise reach the browser behind); Back closes it.
            val drawerFocus = remember { FocusRequester() }
            TvInitialFocus(true, drawerFocus)
            Row(Modifier.fillMaxSize()) {
                ModalDrawerSheet(Modifier.width(320.dp).tvFocusTrap(true, drawerFocus)) {
                    DrawerMenuItems(
                        onClose = { showTVDrawer = false },
                        onOpenServerSettings = onOpenServerSettings,
                        onOpenAutoDjSettings = onOpenAutoDjSettings,
                        onOpenThemeSettings = onOpenThemeSettings,
                        onOpenLanguageSettings = onOpenLanguageSettings,
                        onOpenPublicLinks = onOpenPublicLinks,
                        onOpenEqualizer = onOpenEqualizer
                    )
                }
                // Scrim — tapping the dim area closes the drawer
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
                        .clickable { showTVDrawer = false }
                )
            }
        }
    }
    } // Box
    } // ModalNavigationDrawer content

    // ── Playlist picker (swipe-to-add) — shared frosted-glass overlay ─────────
    if (showPlaylistPicker && songToAdd != null) {
        val song = songToAdd!!
        FrostedPlaylistPicker(
            title = stringResource(R.string.browser_pick_playlist),
            subtitle = song.displayName + (song.artist?.takeIf { it.isNotBlank() }?.let { "  ·  $it" } ?: ""),
            playlists = playlists,
            onPick = { name ->
                viewModel.addToPlaylist(song.id, name)
                showPlaylistPicker = false; songToAdd = null
            },
            onCreate = { name ->
                viewModel.createPlaylistAndAdd(name, song.id)
                showPlaylistPicker = false; songToAdd = null
            },
            onDismiss = { showPlaylistPicker = false; songToAdd = null }
        )
    }

    // ── Context menu (long press) — frosted-glass overlay ─────────────────────
    if (showContextMenu && contextEntry != null) {
        val entry = contextEntry!!
        // TV: same treatment as FrostedOverlay — the scrim and card can't be
        // clickable (their rows would be unreachable), the card traps focus and
        // takes it on open.
        val tvMenuFocus = remember { FocusRequester() }
        // Back closes the menu instead of leaving the folder behind it.
        BackHandler { showContextMenu = false }
        TvInitialFocus(isTV, tvMenuFocus)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.32f))
                .then(
                    if (isTV) Modifier
                    else Modifier.clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null,
                        onClick = { showContextMenu = false }
                    )
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = if (isTV) Modifier.tvFocusTrap(true, tvMenuFocus)
                else Modifier.clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 6.dp,
                    border = androidx.compose.foundation.BorderStroke(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            entry.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        entry.artist?.takeIf { it.isNotBlank() }?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
                        Spacer(Modifier.height(4.dp))

                        if (!entry.isDir) {
                            ContextMenuRow(
                                icon = Icons.Default.PlayArrow,
                                label = stringResource(R.string.player_play),
                                onClick = {
                                    showContextMenu = false
                                    playerViewModel.playSong(entry)
                                    onOpenNowPlaying()
                                }
                            )
                            ContextMenuRow(
                                icon = Icons.Default.PlaylistAdd,
                                label = stringResource(R.string.browser_add_to_queue),
                                onClick = {
                                    showContextMenu = false
                                    playerViewModel.addToQueue(entry)
                                }
                            )
                            ContextMenuRow(
                                icon = Icons.Default.QueueMusic,
                                label = stringResource(R.string.browser_add_to_playlist),
                                onClick = {
                                    showContextMenu = false
                                    songToAdd = entry
                                    showPlaylistPicker = true
                                }
                            )
                        }
                        if (entry.isDir) {
                            ContextMenuRow(
                                icon = Icons.Default.PlayArrow,
                                label = stringResource(R.string.browser_play_all),
                                onClick = {
                                    showContextMenu = false
                                    // Play the long-pressed folder's subtree in order —
                                    // that folder, not the one currently displayed.
                                    triggerPlayAll(entry.id)
                                }
                            )
                            ContextMenuRow(
                                icon = Icons.Default.Shuffle,
                                label = stringResource(R.string.browser_shuffle),
                                onClick = {
                                    showContextMenu = false
                                    // Shuffle the long-pressed folder, not the one
                                    // currently displayed (its parent).
                                    triggerShuffle(entry.id)
                                }
                            )
                        }
                        ContextMenuRow(
                            icon = Icons.Default.Share,
                            label = stringResource(R.string.common_share),
                            onClick = {
                                showContextMenu = false
                                shareExpiryTarget = entry
                            }
                        )
                    }
                }
            }
        }
    }

    // ── Share — ask for expiry before creating the link (Velvet style) ──
    shareExpiryTarget?.let { target ->
        FrostedShareExpiryDialog(
            onConfirm = { expiryDays ->
                shareExpiryTarget = null
                viewModel.shareEntry(target, expiryDays)
            },
            onDismiss = { shareExpiryTarget = null }
        )
    }

    // ── Error snackbar-style dialogs ──────────────────────────────────────────
    if (shareState is ShareState.Error) {
        AlertDialog(
            onDismissRequest = { viewModel.clearShareState() },
            title = { Text(stringResource(R.string.common_share)) },
            text = { Text((shareState as ShareState.Error).message) },
            confirmButton = {
                TextButton(onClick = { viewModel.clearShareState() }) { Text(stringResource(R.string.common_ok)) }
            }
        )
    }

    actionError?.let { (titleRes, err) ->
        AlertDialog(
            onDismissRequest = { actionError = null },
            title = { Text(stringResource(titleRes)) },
            text = { Text(err) },
            confirmButton = { TextButton(onClick = { actionError = null }) { Text(stringResource(R.string.common_ok)) } }
        )
    }
}

// ── Drawer menu items ─────────────────────────────────────────────────────────

/**
 * The four navigation items shown inside the hamburger drawer.
 * Shared by the phone [ModalDrawerSheet] (inside [ModalNavigationDrawer]) and
 * the TV [AnimatedVisibility] overlay, so the content is never duplicated.
 */
@Composable
private fun DrawerMenuItems(
    onClose: () -> Unit,
    onOpenServerSettings: () -> Unit,
    onOpenAutoDjSettings: () -> Unit,
    onOpenThemeSettings: () -> Unit,
    onOpenLanguageSettings: () -> Unit,
    onOpenPublicLinks: () -> Unit,
    onOpenEqualizer: () -> Unit
) {
    val isTV = LocalIsTV.current
    val itemModifier = Modifier
        .padding(horizontal = 12.dp, vertical = 4.dp)
        .tvFocusRing(isTV, TvPillShape, 1.02f)
    Spacer(Modifier.height(12.dp))
    Text(
        stringResource(R.string.app_name),
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(horizontal = 28.dp, vertical = 8.dp)
    )
    HorizontalDivider()
    NavigationDrawerItem(
        label = { Text(stringResource(R.string.browser_drawer_server)) },
        icon = { Icon(Icons.Default.Dns, contentDescription = null) },
        selected = false,
        onClick = { onClose(); onOpenServerSettings() },
        modifier = itemModifier
    )
    NavigationDrawerItem(
        label = { Text(stringResource(R.string.browser_drawer_autodj)) },
        icon = { Icon(Icons.Default.Headphones, contentDescription = null) },
        selected = false,
        onClick = { onClose(); onOpenAutoDjSettings() },
        modifier = itemModifier
    )
    NavigationDrawerItem(
        label = { Text(stringResource(R.string.browser_drawer_equalizer)) },
        icon = { Icon(Icons.Default.GraphicEq, contentDescription = null) },
        selected = false,
        onClick = { onClose(); onOpenEqualizer() },
        modifier = itemModifier
    )
    NavigationDrawerItem(
        label = { Text(stringResource(R.string.browser_drawer_theme)) },
        icon = { Icon(Icons.Default.Palette, contentDescription = null) },
        selected = false,
        onClick = { onClose(); onOpenThemeSettings() },
        modifier = itemModifier
    )
    NavigationDrawerItem(
        label = { Text(stringResource(R.string.browser_drawer_language)) },
        icon = { Icon(Icons.Default.Language, contentDescription = null) },
        selected = false,
        onClick = { onClose(); onOpenLanguageSettings() },
        modifier = itemModifier
    )
    NavigationDrawerItem(
        label = { Text(stringResource(R.string.browser_drawer_public_links)) },
        icon = { Icon(Icons.Default.Link, contentDescription = null) },
        selected = false,
        onClick = { onClose(); onOpenPublicLinks() },
        modifier = itemModifier
    )
}

// ── Entry row ─────────────────────────────────────────────────────────────────

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryRow(
    entry: EntryDto,
    coverArtUrl: String?,
    isTV: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    /** On TV, tapping this opens the context menu (replaces swipe / long-press). */
    onShowMenu: (() -> Unit)?,
    /** TV: focus bookkeeping for the row's main area (see TvListFocus). */
    tvFocusModifier: Modifier = Modifier,
) {
    if (isTV) {
        // TV: the row itself must not be clickable — D-pad focus never enters a
        // focused node's children, so a "⋮" inside a clickable row can't be
        // reached. The main area (art + text) is the clickable, the "⋮" is its
        // sibling: Right from the main area lands on it.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .then(tvFocusModifier)
                    .tvFocusRing(true, TvRowShape, 1.02f)
                    .clip(TvRowShape)
                    .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                EntryRowContent(entry, coverArtUrl)
            }
            if (onShowMenu != null) {
                IconButton(
                    onClick = onShowMenu,
                    modifier = Modifier
                        .tvFocusRing(true, TvCircleShape)
                        .size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = stringResource(R.string.common_more),
                        tint = MaterialTheme.colorScheme.textSecondary
                    )
                }
            }
        }
        return
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        EntryRowContent(entry, coverArtUrl)
    }
}

/** Thumbnail + title/subtitle + duration: the content shared by phone and TV rows. */
@Composable
private fun RowScope.EntryRowContent(entry: EntryDto, coverArtUrl: String?) {
    // Thumbnail: real cover art if available. Files without artwork use the
    // ambient-tinted placeholder so each song still gets a distinctive tile.
    // Folders keep their explicit Folder icon — a directory isn't "missing
    // artwork", the icon is intentional and the primary tint signals type.
    if (coverArtUrl != null) {
        AsyncImage(
            model = coverArtUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(4.dp))
        )
    } else if (entry.isDir) {
        Surface(
            modifier = Modifier.size(48.dp),
            shape = RoundedCornerShape(4.dp),
            color = MaterialTheme.colorScheme.surfaceVariant
        ) {
            Icon(
                imageVector = Icons.Default.Folder,
                contentDescription = null,
                modifier = Modifier.padding(12.dp),
                tint = MaterialTheme.colorScheme.primary
            )
        }
    } else {
        com.tiritibambix.sharesonic.ui.player.NoArtworkThumb(
            seedKey = entry.id,
            modifier = Modifier.size(48.dp),
            shape = RoundedCornerShape(4.dp),
        )
    }

    Column(modifier = Modifier.weight(1f)) {
        Text(
            text = entry.displayName,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!entry.isDir) {
            Text(
                text = buildString {
                    entry.artist?.let { append(it) }
                    if (!entry.artist.isNullOrBlank() && !entry.album.isNullOrBlank()) append(" · ")
                    entry.album?.let { append(it) }
                }.ifBlank { "" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    // Duration hint for songs
    if (!entry.isDir && entry.duration != null) {
        Text(
            text = formatDuration(entry.duration),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.textSecondary
        )
    }
}

@Composable
private fun ContextMenuRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusRing(LocalIsTV.current, RoundedCornerShape(10.dp), 1.02f)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp), tint = MaterialTheme.colorScheme.textSecondary)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

private fun formatDuration(seconds: Int): String {
    val m = seconds / 60
    val s = seconds % 60
    return "%d:%02d".format(m, s)
}

// ── Letter strip ──────────────────────────────────────────────────────────────

/**
 * Vertical alphabetical fast-scroller overlay.
 * Touch or drag to jump the list to the first item starting with that letter.
 * Haptic feedback fires on every letter change.
 */
@Composable
private fun LetterStrip(
    letters: List<Char>,
    activeLetter: Char?,
    letterIndex: Map<Char, Int>,
    listState: LazyListState,
    haptic: HapticFeedback,
    onDragging: (Char?) -> Unit,
    modifier: Modifier = Modifier
) {
    val coroutineScope = rememberCoroutineScope()

    Column(
        modifier = modifier
            .width(24.dp)
            .fillMaxHeight()
            .padding(vertical = 8.dp)
            .pointerInput(letters, letterIndex) {
                var lastLetter: Char? = null

                fun processY(y: Float) {
                    if (letters.isEmpty() || size.height == 0) return
                    val idx = ((y / size.height) * letters.size).toInt()
                        .coerceIn(0, letters.lastIndex)
                    val letter = letters[idx]
                    if (letter != lastLetter) {
                        lastLetter = letter
                        onDragging(letter)
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        letterIndex[letter]?.let { itemIdx ->
                            coroutineScope.launch { listState.scrollToItem(itemIdx) }
                        }
                    }
                }

                detectDragGestures(
                    onDragStart = { offset -> lastLetter = null; processY(offset.y) },
                    onDrag     = { change, _ -> processY(change.position.y) },
                    onDragEnd  = { lastLetter = null; onDragging(null) },
                    onDragCancel = { lastLetter = null; onDragging(null) }
                )
            },
        verticalArrangement = Arrangement.SpaceEvenly,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        letters.forEach { letter ->
            Text(
                text   = letter.toString(),
                fontSize = 10.sp,
                fontWeight = if (letter == activeLetter) FontWeight.Bold else FontWeight.Normal,
                color  = if (letter == activeLetter)
                    MaterialTheme.colorScheme.primary
                else
                    MaterialTheme.colorScheme.textSecondary.copy(alpha = 0.6f)
            )
        }
    }
}

// ── Letter bubble ─────────────────────────────────────────────────────────────

/**
 * Large centred bubble showing the current letter during a strip drag.
 */
@Composable
private fun LetterBubble(letter: Char) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.size(64.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            shadowElevation = 8.dp
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = letter.toString(),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
