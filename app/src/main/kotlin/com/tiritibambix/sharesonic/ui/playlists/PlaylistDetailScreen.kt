package com.tiritibambix.sharesonic.ui.playlists

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.tiritibambix.sharesonic.playback.PlayContext
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.data.api.models.EntryDto
import com.tiritibambix.sharesonic.ui.components.FrostedCard
import com.tiritibambix.sharesonic.ui.components.FrostedConfirmDialog
import com.tiritibambix.sharesonic.ui.components.FrostedOverlay
import com.tiritibambix.sharesonic.ui.components.FrostedTextPromptDialog
import com.tiritibambix.sharesonic.ui.player.PlayerViewModel
import com.tiritibambix.sharesonic.ui.theme.textSecondary
import com.tiritibambix.sharesonic.utils.LocalIsTV
import com.tiritibambix.sharesonic.utils.TvCircleShape
import com.tiritibambix.sharesonic.utils.TvListFocus
import com.tiritibambix.sharesonic.utils.TvListFocusEffect
import com.tiritibambix.sharesonic.utils.TvPillShape
import com.tiritibambix.sharesonic.utils.TvRefocusAfter
import com.tiritibambix.sharesonic.utils.rememberTvListFocus
import com.tiritibambix.sharesonic.utils.tvFocusRing
import com.tiritibambix.sharesonic.utils.tvTextFieldKeys

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistDetailScreen(
    initialName: String,
    viewModel: PlaylistDetailViewModel,
    playerViewModel: PlayerViewModel,
    onBack: () -> Unit,
    onOpenNowPlaying: () -> Unit
) {
    val state by viewModel.state.collectAsState()
    val addSongsState by viewModel.addSongsState.collectAsState()
    val playerState by playerViewModel.state.collectAsState()
    // Renamed: back to the list, which shows the new name.
    val renamed by viewModel.renamed.collectAsState()
    LaunchedEffect(renamed) { if (renamed) onBack() }

    // Push FABs and list bottom padding up when the mini player bar is visible
    val miniPlayerVisible = playerState.currentSong != null
    val fabBottomPadding by animateDpAsState(
        targetValue = if (miniPlayerVisible) 68.dp else 0.dp,
        label = "fabBottomPadding"
    )
    val listBottomPadding by animateDpAsState(
        targetValue = if (miniPlayerVisible) 156.dp else 80.dp,
        label = "listBottomPadding"
    )

    val playlistName = (state as? PlaylistDetailState.Ready)?.name ?: initialName
    val isTV = LocalIsTV.current

    // Hoisted OUT of the `when` block so the scroll offset survives every
    // Loading/Ready transition — the reorder commit refresh in particular
    // used to snap the list back to the top on every drop.
    val listState = rememberLazyListState()
    var draggedKey by remember { mutableStateOf<Int?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    var showRenameDialog by remember { mutableStateOf(false) }
    var showAddDialog by remember { mutableStateOf(false) }

    // TV: removing asks first (a stray OK would otherwise delete the entry).
    var tvRemoveTarget by remember { mutableStateOf<Pair<Int, PlaylistEntry>?>(null) }

    val contentBlur by androidx.compose.animation.core.animateDpAsState(
        targetValue = if (showRenameDialog || showAddDialog || tvRemoveTarget != null) 18.dp else 0.dp,
        animationSpec = androidx.compose.animation.core.tween(200),
        label = "contentBlur"
    )

    // TV focus. Rows are keyed by POSITION on TV (see the LazyColumn), so a
    // reorder or a reload doesn't re-create them; each control registers under
    // "<control>_<index>" and focus is moved explicitly after an edit.
    val listFocus = rememberTvListFocus(isTV)
    val tvEntries = (state as? PlaylistDetailState.Ready)?.entries.orEmpty()
    TvListFocusEffect(
        listFocus, listState,
        keys = tvEntries.indices.map { "play_$it" },
        indexOf = { key -> key.substringAfterLast('_').toIntOrNull()?.takeIf { it in tvEntries.indices } ?: -1 },
    )
    TvRefocusAfter(isTV, showRenameDialog || showAddDialog || tvRemoveTarget != null) {
        // A removal already queued its own target (see the confirm dialog).
        if (listFocus.pendingKey == null) listFocus.pendingKey = listFocus.last
    }

    Scaffold(
        modifier = Modifier.blur(contentBlur),
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(
                expandedHeight = 40.dp,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                    scrolledContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                ),
                title = { Text(playlistName, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.tvFocusRing(isTV, TvCircleShape).size(36.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back), modifier = Modifier.size(20.dp))
                    }
                },
                actions = {
                    // TV: FABs aren't reliably D-pad reachable from a full-screen
                    // LazyColumn — move Play All + Shuffle into the TopAppBar so
                    // they sit alongside Rename / Add and are traversed naturally.
                    if (isTV) {
                        val entries = (state as? PlaylistDetailState.Ready)?.entries
                        if (!entries.isNullOrEmpty()) {
                            IconButton(
                                onClick = {
                                    playerViewModel.playQueue(entries.map { it.dto }, PlayContext.PLAYLIST)
                                    onOpenNowPlaying()
                                },
                                modifier = Modifier.tvFocusRing(true, TvCircleShape).size(36.dp)
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.playlist_detail_play_all), modifier = Modifier.size(20.dp))
                            }
                            IconButton(
                                onClick = {
                                    playerViewModel.playShuffled(entries.map { it.dto })
                                    onOpenNowPlaying()
                                },
                                modifier = Modifier.tvFocusRing(true, TvCircleShape).size(36.dp)
                            ) {
                                Icon(Icons.Default.Shuffle, contentDescription = stringResource(R.string.playlist_detail_shuffle), modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                    IconButton(onClick = { showRenameDialog = true }, modifier = Modifier.tvFocusRing(isTV, TvCircleShape).size(36.dp)) {
                        Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.common_rename), modifier = Modifier.size(20.dp))
                    }
                    IconButton(onClick = { showAddDialog = true }, modifier = Modifier.tvFocusRing(isTV, TvCircleShape).size(36.dp)) {
                        Icon(Icons.Default.Add, contentDescription = stringResource(R.string.playlist_detail_add_songs), modifier = Modifier.size(20.dp))
                    }
                }
            )
        },
        floatingActionButton = {
            // Phone only — see the TV branch in TopAppBar.actions above.
            if (!isTV) {
                val entries = (state as? PlaylistDetailState.Ready)?.entries
                if (!entries.isNullOrEmpty()) {
                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        FloatingActionButton(
                            onClick = {
                                playerViewModel.playShuffled(entries.map { it.dto })
                                onOpenNowPlaying()
                            },
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ) {
                            Icon(Icons.Default.Shuffle, contentDescription = stringResource(R.string.playlist_detail_shuffle))
                        }
                        FloatingActionButton(
                            onClick = {
                                playerViewModel.playQueue(entries.map { it.dto }, PlayContext.PLAYLIST)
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
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize()) {
            when (val s = state) {
                is PlaylistDetailState.Loading ->
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                is PlaylistDetailState.Error ->
                    Text(
                        s.message,
                        modifier = Modifier.align(Alignment.Center),
                        color = MaterialTheme.colorScheme.error
                    )
                is PlaylistDetailState.Ready -> {
                    if (s.entries.isEmpty()) {
                        Text(
                            stringResource(R.string.playlist_detail_empty),
                            modifier = Modifier.align(Alignment.Center),
                            color = MaterialTheme.colorScheme.textSecondary
                        )
                    } else {
                        // Drag-to-reorder: state is hoisted at the top of the
                        // screen composable so it survives Loading↔Ready
                        // transitions (see rationale near the declaration).
                        val haptic = LocalHapticFeedback.current

                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = listBottomPadding)
                        ) {
                            // TV keys rows by position so a reorder / reload keeps the
                            // same row composables — and the focus on them.
                            itemsIndexed(s.entries, key = { i, e -> if (isTV) i else e.entryId }) { index, entry ->
                                val isFirst = index == 0
                                val isLast = index == s.entries.lastIndex
                                val isDragged = draggedKey == entry.entryId
                                Box(
                                    modifier = Modifier
                                        .zIndex(if (isDragged) 1f else 0f)
                                        .graphicsLayer {
                                            translationY = if (isDragged) dragOffsetY else 0f
                                        }
                                ) {
                                    SwipeToRemoveSongRow(
                                        entry = entry,
                                        isTV = isTV,
                                        onPlay = {
                                            playerViewModel.playSong(entry.dto)
                                            onOpenNowPlaying()
                                        },
                                        onRemove = {
                                            if (isTV) tvRemoveTarget = index to entry
                                            else viewModel.removeSong(entry.entryId)
                                        },
                                        // TV keeps the compact ↑/↓ arrow pair — no drag on a remote.
                                        // Focus follows the moved song; at the new edge the
                                        // arrow it came from is disabled, so the other one.
                                        onMoveUp = if (!isTV || isFirst) null else {
                                            {
                                                viewModel.moveEntry(index, index - 1)
                                                viewModel.commitReorder()
                                                val to = index - 1
                                                listFocus.pendingKey = if (to == 0) "down_0" else "up_$to"
                                            }
                                        },
                                        onMoveDown = if (!isTV || isLast) null else {
                                            {
                                                viewModel.moveEntry(index, index + 1)
                                                viewModel.commitReorder()
                                                val to = index + 1
                                                listFocus.pendingKey =
                                                    if (to == s.entries.lastIndex) "up_$to" else "down_$to"
                                            }
                                        },
                                        tvFocus = listFocus,
                                        index = index,
                                        // Phone shows a drag handle whose pointerInput drives the
                                        // reorder. TV hides it.
                                        dragHandleModifier = if (isTV) null else Modifier.pointerInput(entry.entryId) {
                                            detectDragGesturesAfterLongPress(
                                                onDragStart = {
                                                    draggedKey = entry.entryId
                                                    dragOffsetY = 0f
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                },
                                                onDrag = { change, dragAmount ->
                                                    change.consume()
                                                    dragOffsetY += dragAmount.y
                                                    val info = listState.layoutInfo.visibleItemsInfo
                                                    val current = info.find { it.key == entry.entryId }
                                                        ?: return@detectDragGesturesAfterLongPress
                                                    val currentCenter = current.offset + current.size / 2f + dragOffsetY
                                                    val target = info.find {
                                                        it.key != entry.entryId &&
                                                            currentCenter.toInt() in it.offset..(it.offset + it.size)
                                                    }
                                                    if (target != null) {
                                                        viewModel.moveEntry(current.index, target.index)
                                                        // Compensate the visual jump so the dragged
                                                        // row follows the finger smoothly across the
                                                        // swap instead of snapping.
                                                        dragOffsetY -= (target.offset - current.offset).toFloat()
                                                    }
                                                },
                                                onDragEnd = {
                                                    draggedKey = null
                                                    dragOffsetY = 0f
                                                    viewModel.commitReorder()
                                                },
                                                // The rows already moved stay where they are
                                                // on screen, so they are saved too.
                                                onDragCancel = {
                                                    draggedKey = null
                                                    dragOffsetY = 0f
                                                    viewModel.commitReorder()
                                                }
                                            )
                                        }
                                    )
                                }
                                HorizontalDivider(thickness = 0.5.dp)
                            }
                        }
                    }
                }
            }
        }
    }

    // ── TV: confirm before removing an entry ───────────────────────────────
    tvRemoveTarget?.let { (index, entry) ->
        FrostedConfirmDialog(
            title = stringResource(R.string.playlist_detail_remove),
            message = entry.dto.displayName,
            confirmLabel = stringResource(R.string.playlist_detail_remove),
            destructive = true,
            onConfirm = {
                viewModel.removeSong(entry.entryId)
                tvRemoveTarget = null
                // Rows are keyed by position: the next song slides into this
                // slot, so its ✕ keeps the focus (or the new last one's).
                listFocus.pendingKey = "del_${minOf(index, tvEntries.lastIndex - 1).coerceAtLeast(0)}"
            },
            onDismiss = { tvRemoveTarget = null }
        )
    }

    // ── Rename dialog (frosted) ────────────────────────────────────────────
    if (showRenameDialog) {
        FrostedTextPromptDialog(
            title = stringResource(R.string.playlists_rename_title),
            label = stringResource(R.string.playlists_new_name),
            confirmLabel = stringResource(R.string.common_rename),
            initialValue = playlistName,
            onConfirm = { name ->
                viewModel.rename(name)
                showRenameDialog = false
            },
            onDismiss = { showRenameDialog = false }
        )
    }

    // ── Add songs (frosted) — inline search + result list on a FrostedCard ──
    if (showAddDialog) {
        var addQuery by remember { mutableStateOf("") }
        val closeAdd: () -> Unit = {
            showAddDialog = false
            addQuery = ""
            viewModel.clearAddSongsSearch()
        }
        FrostedOverlay(onDismiss = closeAdd) {
            FrostedCard(modifier = Modifier.heightIn(max = 520.dp)) {
                Text(
                    stringResource(R.string.playlist_detail_add_songs),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                )
                OutlinedTextField(
                    value = addQuery,
                    onValueChange = { addQuery = it; viewModel.searchSongsToAdd(it) },
                    placeholder = { Text(stringResource(R.string.search_hint)) },
                    singleLine = true,
                    trailingIcon = {
                        if (addQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { addQuery = ""; viewModel.clearAddSongsSearch() },
                                modifier = Modifier.tvFocusRing(isTV, TvCircleShape)
                            ) {
                                Icon(Icons.Default.Clear, contentDescription = null)
                            }
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().tvTextFieldKeys(isTV)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(min = 48.dp)
                ) {
                    when (val s = addSongsState) {
                        is AddSongsState.Idle ->
                            Text(
                                stringResource(R.string.search_empty),
                                modifier = Modifier.align(Alignment.Center),
                                color = MaterialTheme.colorScheme.textSecondary,
                                style = MaterialTheme.typography.bodySmall
                            )
                        is AddSongsState.Loading ->
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp).align(Alignment.Center),
                                strokeWidth = 2.dp
                            )
                        is AddSongsState.Error ->
                            Text(
                                s.message,
                                modifier = Modifier.align(Alignment.Center),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall
                            )
                        is AddSongsState.Results -> {
                            if (s.songs.isEmpty()) {
                                Text(
                                    stringResource(R.string.playlist_detail_empty),
                                    modifier = Modifier.align(Alignment.Center),
                                    color = MaterialTheme.colorScheme.textSecondary,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            } else {
                                LazyColumn {
                                    items(s.songs, key = { it.id }) { song ->
                                        AddSongRow(song = song, onAdd = {
                                            viewModel.addSong(song.id)
                                            closeAdd()
                                        })
                                    }
                                }
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = closeAdd,
                        modifier = Modifier.tvFocusRing(isTV, TvPillShape)
                    ) { Text(stringResource(R.string.common_close)) }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeToRemoveSongRow(
    entry: PlaylistEntry,
    isTV: Boolean,
    onPlay: () -> Unit,
    onRemove: () -> Unit,
    /** null when this row can't move further in that direction (list edge). */
    onMoveUp: (() -> Unit)?,
    onMoveDown: (() -> Unit)?,
    /** Phone drag handle carrier — passed to SongRow's DragHandle icon. Null on TV. */
    dragHandleModifier: Modifier? = null,
    /** TV: registers each control as "<control>_<index>" for focus moves. */
    tvFocus: TvListFocus? = null,
    index: Int = -1,
) {
    if (isTV) {
        // TV: no swipe — show visible ↑ ↓ ✕ buttons at the end of each row
        Surface(color = MaterialTheme.colorScheme.surface) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    SongRow(
                        song = entry.dto,
                        onClick = onPlay,
                        onMoveUp = onMoveUp,
                        onMoveDown = onMoveDown,
                        dragHandleModifier = null,
                        tvFocus = tvFocus,
                        index = index,
                    )
                }
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier
                        .then(tvFocus?.itemModifier("del_$index", index) ?: Modifier)
                        .tvFocusRing(true, TvCircleShape)
                        .size(40.dp)
                        .padding(end = 8.dp)
                ) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = stringResource(R.string.playlist_detail_remove),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    } else {
        val dismissState = rememberSwipeToDismissBoxState(
            confirmValueChange = { value ->
                // Only a trigger: the row goes because the entry leaves the list. Left swiped
                // away, it would stay an empty line if the server refuses.
                if (value == SwipeToDismissBoxValue.EndToStart) onRemove()
                false
            }
        )
        SwipeToDismissBox(
            state = dismissState,
            enableDismissFromStartToEnd = false,
            backgroundContent = {
                Box(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.playlist_detail_remove), tint = MaterialTheme.colorScheme.error)
                }
            }
        ) {
            Surface(color = MaterialTheme.colorScheme.surface) {
                SongRow(
                    song = entry.dto,
                    onClick = onPlay,
                    onMoveUp = onMoveUp,
                    onMoveDown = onMoveDown,
                    dragHandleModifier = dragHandleModifier,
                )
            }
        }
    }
}

@Composable
private fun SongRow(
    song: EntryDto,
    onClick: () -> Unit,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    /** Phone drag handle carrier — the caller wires it to `pointerInput` with
     *  `detectDragGesturesAfterLongPress`. Non-null ⇒ the drag handle icon is
     *  shown at the row's right edge. */
    dragHandleModifier: Modifier? = null,
    /** TV only (non-null): focus registration for play / ↑ / ↓. */
    tvFocus: TvListFocus? = null,
    index: Int = -1,
) {
    val isTV = tvFocus != null
    fun tvMod(control: String): Modifier =
        tvFocus?.itemModifier("${control}_$index", index) ?: Modifier
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier.then(tvMod("play")).tvFocusRing(isTV, TvCircleShape).size(40.dp)
        ) {
            Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.player_play), tint = MaterialTheme.colorScheme.primary)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                song.displayName,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val sub = buildString {
                song.artist?.let { append(it) }
                if (!song.artist.isNullOrBlank() && !song.album.isNullOrBlank()) append("  ·  ")
                song.album?.let { append(it) }
            }
            if (sub.isNotBlank()) {
                Text(
                    sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        song.duration?.let {
            Text(
                "%d:%02d".format(it / 60, it % 60),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.textSecondary
            )
        }
        // Reorder control — compact vertical arrow pair. Callers pass null for
        // the direction that's blocked (first row → onMoveUp null, last row →
        // onMoveDown null); the disabled arrow renders greyed but not hidden,
        // so the row's right edge stays visually stable across the list.
        if (onMoveUp != null || onMoveDown != null) {
            // TV: no overlap between the two arrows so each focus ring reads
            // clearly (the negative spacing made them overlap).
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (isTV) 4.dp else (-6).dp)
            ) {
                IconButton(
                    onClick = { onMoveUp?.invoke() },
                    enabled = onMoveUp != null,
                    modifier = Modifier.then(tvMod("up")).tvFocusRing(isTV, TvCircleShape).size(if (isTV) 32.dp else 28.dp),
                ) {
                    Icon(
                        Icons.Default.KeyboardArrowUp,
                        contentDescription = stringResource(R.string.playlist_detail_move_up),
                        modifier = Modifier.size(20.dp),
                        tint = if (onMoveUp != null) MaterialTheme.colorScheme.textSecondary
                               else MaterialTheme.colorScheme.textSecondary.copy(alpha = 0.3f)
                    )
                }
                IconButton(
                    onClick = { onMoveDown?.invoke() },
                    enabled = onMoveDown != null,
                    modifier = Modifier.then(tvMod("down")).tvFocusRing(isTV, TvCircleShape).size(if (isTV) 32.dp else 28.dp),
                ) {
                    Icon(
                        Icons.Default.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.playlist_detail_move_down),
                        modifier = Modifier.size(20.dp),
                        tint = if (onMoveDown != null) MaterialTheme.colorScheme.textSecondary
                               else MaterialTheme.colorScheme.textSecondary.copy(alpha = 0.3f)
                    )
                }
            }
        }
        // Phone drag handle. Long-press then drag to reorder — the caller wires
        // the modifier to `detectDragGesturesAfterLongPress`. Not focusable on
        // TV because it's not passed (dragHandleModifier is null there).
        if (dragHandleModifier != null) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .then(dragHandleModifier),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Default.DragHandle,
                    contentDescription = stringResource(R.string.playlist_detail_drag_handle),
                    tint = MaterialTheme.colorScheme.textSecondary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
private fun AddSongRow(song: EntryDto, onAdd: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                song.displayName,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            song.artist?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        IconButton(onClick = onAdd, modifier = Modifier.tvFocusRing(LocalIsTV.current, TvCircleShape).size(36.dp)) {
            Icon(Icons.Default.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
    }
}
