package com.tiritibambix.sharesonic.ui.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.data.LyricsLine
import com.tiritibambix.sharesonic.data.Result
import com.tiritibambix.sharesonic.data.SongLyrics
import com.tiritibambix.sharesonic.ui.theme.textSecondary
import com.tiritibambix.sharesonic.utils.LocalIsTV
import com.tiritibambix.sharesonic.utils.TvInitialFocus
import com.tiritibambix.sharesonic.utils.tvFocusRing
import com.tiritibambix.sharesonic.utils.tvScrollKeys
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

private val LyricsHeight = 460.dp
/** How long the list stays where the user scrolled it before following the song again. */
private const val BROWSE_MS = 4_000L

/**
 * Full-width lyrics bottom sheet. Fetches via [fetch] for each new [songId] and shows
 * loading / lyrics / "none" / error states. Timed lyrics follow the song (see
 * [SyncedLyrics]); plain ones are a scrollable text.
 *
 * @param positionMs the playback position right now
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LyricsSheet(
    title: String,
    songId: String,
    fetch: suspend () -> Result<SongLyrics>,
    positionMs: () -> Long,
    onSeek: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        // Fully open at once: half open, the lower half of the lyrics is off screen.
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        val result by produceState<Result<SongLyrics>?>(initialValue = null, songId) {
            value = null // the song changed: its lyrics must not stay under the new title
            value = fetch()
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 220.dp)
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            when (val r = result) {
                null -> Box(
                    modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator() }
                is Result.Success -> when {
                    r.data.lines.isEmpty() -> Text(
                        stringResource(R.string.lyrics_none),
                        color = MaterialTheme.colorScheme.textSecondary
                    )
                    r.data.synced -> SyncedLyrics(r.data.lines, positionMs, onSeek)
                    else -> PlainLyrics(r.data.lines)
                }
                is Result.Error -> Text(
                    r.message,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun PlainLyrics(lines: List<LyricsLine>) {
    val isTV = LocalIsTV.current
    // TV: the lyrics block takes focus (on open) and scrolls with Up / Down —
    // nothing else in the sheet is focusable.
    val scroll = rememberScrollState()
    val tvLyrics = remember { FocusRequester() }
    TvInitialFocus(isTV, tvLyrics)
    Column(
        modifier = Modifier
            .heightIn(max = LyricsHeight)
            .then(
                if (isTV) Modifier
                    .focusRequester(tvLyrics)
                    .tvFocusRing(true, RoundedCornerShape(10.dp), 1f)
                    .tvScrollKeys(true, scroll)
                else Modifier
            )
            .verticalScroll(scroll)
    ) {
        lines.forEach { line ->
            Text(
                text = line.text,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(vertical = 3.dp)
            )
        }
    }
}

/**
 * Timed lyrics: the line being sung is lit and kept in the middle, and tapping a line
 * plays from it. Scrolling by hand suspends the following for a moment.
 *
 * TV: the block is one focus stop (rows that scroll by themselves would carry the focus
 * away). Up / Down pick a line, OK plays from it.
 */
@Composable
private fun SyncedLyrics(
    lines: List<LyricsLine>,
    positionMs: () -> Long,
    onSeek: (Long) -> Unit,
) {
    val isTV = LocalIsTV.current
    val listState = rememberLazyListState()
    val currentPosition by rememberUpdatedState(positionMs)
    var active by remember(lines) { mutableIntStateOf(-1) }
    LaunchedEffect(lines) {
        while (true) {
            // Waiting for a frame stops the loop while the app is in the background.
            withFrameNanos { }
            val now = currentPosition()
            active = lines.indexOfLast { it.timeMs != null && it.timeMs <= now }
            delay(100)
        }
    }

    val dragged by listState.interactionSource.collectIsDraggedAsState()
    var browsing by remember { mutableStateOf(false) }
    LaunchedEffect(dragged) {
        if (dragged) {
            browsing = true
        } else {
            delay(BROWSE_MS)
            browsing = false
        }
    }
    // TV: the line picked with the arrows, until OK or a few seconds without a key.
    var picked by remember(lines) { mutableStateOf<Int?>(null) }
    LaunchedEffect(picked) {
        if (picked != null) {
            delay(BROWSE_MS)
            picked = null
        }
    }

    val centred = picked ?: active
    LaunchedEffect(centred, browsing) {
        if (centred >= 0 && !browsing) listState.animateToCentre(centred)
    }

    fun playFrom(index: Int) {
        val time = lines[index].timeMs ?: return
        active = index
        picked = null
        browsing = false
        onSeek(time)
    }

    val tvLyrics = remember { FocusRequester() }
    TvInitialFocus(isTV, tvLyrics)
    val lineShape = RoundedCornerShape(8.dp)
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = LyricsHeight)
            .then(
                if (isTV) Modifier
                    .focusRequester(tvLyrics)
                    .tvFocusRing(true, RoundedCornerShape(10.dp), 1f, fill = false)
                    .onPreviewKeyEvent { event ->
                        val move = when (event.key) {
                            Key.DirectionUp -> -1
                            Key.DirectionDown -> 1
                            Key.DirectionCenter, Key.Enter -> 0
                            else -> return@onPreviewKeyEvent false
                        }
                        if (event.type == KeyEventType.KeyDown) {
                            if (move == 0) picked?.let { playFrom(it) }
                            else picked = ((picked ?: active) + move).coerceIn(0, lines.lastIndex)
                        }
                        true
                    }
                    .focusable()
                else Modifier
            )
    ) {
        itemsIndexed(lines) { index, line ->
            val color by animateColorAsState(
                targetValue = if (index == active) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.textSecondary,
                animationSpec = tween(250),
                label = "lyricColor"
            )
            Text(
                text = line.text,
                style = MaterialTheme.typography.titleMedium,
                color = color,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(lineShape)
                    .background(
                        if (index == picked) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                        else Color.Transparent
                    )
                    .then(if (isTV) Modifier else Modifier.clickable { playFrom(index) })
                    .padding(horizontal = 8.dp, vertical = 7.dp)
            )
        }
    }
}

private suspend fun LazyListState.animateToCentre(index: Int) {
    val viewport = snapshotFlow { layoutInfo.viewportSize.height }.first { it > 0 }
    val line = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.size ?: 0
    animateScrollToItem(index, -(viewport - line) / 2)
}
