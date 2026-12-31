package com.tiritibambix.sharesonic.ui.player

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.data.api.models.EntryDto
import com.tiritibambix.sharesonic.utils.LocalIsTV
import kotlinx.coroutines.delay

/** How far the cover must be dragged to change track, as a share of the page width. */
private const val SWIPE_DISTANCE = 0.2f
/** Or how fast it must be flicked. */
private val SwipeVelocity = 400.dp

/**
 * Coil request for a cover URL: the same artwork fades in rather than popping.
 *
 * Coil skips the transition on a memory-cache hit, so going back to a track
 * whose art is already loaded is still instant — the fade only covers the
 * window where the bitmap is actually being fetched. Callers paint a tile
 * behind it so that window is never a hole in the layout.
 */
@Composable
internal fun rememberCoverRequest(url: String): ImageRequest {
    val context = LocalContext.current
    return remember(url, context) {
        ImageRequest.Builder(context)
            .data(url)
            .crossfade(220)
            .build()
    }
}

/**
 * Cover art: a centred square sized to fit [modifier]'s area.
 *
 * Phone: dragging it sideways changes track (left = next, right = previous), the
 * neighbouring cover following the finger. The drag is consumed here, so the pager
 * around the page only sees the ones that start outside the cover: those open the queue.
 *
 * @param coverUrl cover of any queued track
 * @param showNeighbours false while the player is collapsed, so that nothing is loaded
 *   for covers nobody can see
 */
@Composable
internal fun NowPlayingCover(
    state: PlayerState,
    coverUrl: (EntryDto) -> String?,
    showNeighbours: Boolean,
    onCoverTap: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrev: () -> Unit,
    modifier: Modifier,
) {
    val isTV = LocalIsTV.current
    val song = state.currentSong ?: return
    val withNeighbours = !isTV && showNeighbours
    val previous = if (withNeighbours) state.queue.getOrNull(state.queueIndex - 1) else null
    val next = if (withNeighbours) state.queue.getOrNull(state.queueIndex + 1) else null

    // A new track starts centred again: its cover has just been brought to the middle
    // by the drag, so replacing the offset in the same frame shows no jump.
    val offsetX = remember(state.queueIndex, song.id) { mutableFloatStateOf(0f) }
    val settling = remember(offsetX) { mutableStateOf(false) }
    val dragState = rememberDraggableState { delta ->
        if (settling.value) return@rememberDraggableState
        val x = offsetX.floatValue + delta
        val nothingThere = (x > 0f && previous == null) || (x < 0f && !state.canSkipNext)
        offsetX.floatValue += if (nothingThere) delta * 0.25f else delta
    }
    val flingPx = with(LocalDensity.current) { SwipeVelocity.toPx() }

    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        val pagePx = with(LocalDensity.current) { maxWidth.toPx() }
        val side = minOf(maxWidth - 32.dp, maxHeight - 16.dp).coerceAtLeast(0.dp)
        Box(
            modifier = Modifier
                .size(side)
                // On the fixed square, not on the moving covers: a pointer position is
                // relative to its node, which must not move under the finger.
                .draggable(
                    state = dragState,
                    orientation = Orientation.Horizontal,
                    enabled = !isTV,
                    onDragStopped = { velocity ->
                        val x = offsetX.floatValue
                        val step = when {
                            x < 0f && state.canSkipNext && velocity < flingPx &&
                                (x < -pagePx * SWIPE_DISTANCE || velocity < -flingPx) -> 1
                            x > 0f && previous != null && velocity > -flingPx &&
                                (x > pagePx * SWIPE_DISTANCE || velocity > flingPx) -> -1
                            else -> 0
                        }
                        settling.value = true
                        try {
                            if (step == 0 || (step == 1 && next == null)) {
                                // Not far enough, or a next track Auto-DJ has yet to pick.
                                if (step == 1) onSkipNext()
                                animate(x, 0f, animationSpec = tween(200)) { v, _ -> offsetX.floatValue = v }
                            } else {
                                animate(x, -step * pagePx, animationSpec = tween(180)) { v, _ -> offsetX.floatValue = v }
                                if (step == 1) onSkipNext() else onSkipPrev()
                                // The track change replaces this offset. Should it never
                                // come, put the cover back.
                                delay(1_000)
                                offsetX.floatValue = 0f
                            }
                        } finally {
                            settling.value = false
                        }
                    }
                )
                // Tap → full-screen zoomable viewer (only meaningful when artwork
                // exists). indication = null keeps it silent over the album art.
                // TV: disabled — pinch/pan aren't available on a remote so the zoom
                // overlay would be a dead end (only Back exits).
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = state.coverArtUrl != null && !isTV,
                    onClick = onCoverTap
                )
        ) {
            val covers = listOfNotNull(previous?.let { it to -1 }, song to 0, next?.let { it to 1 })
            for ((track, place) in covers) {
                // Keyed on the track: when the next cover becomes the current one it is
                // the same composable moving, with its image already loaded.
                key(track.id) {
                    CoverTile(
                        song = track,
                        url = coverUrl(track) ?: state.coverArtUrl.takeIf { place == 0 },
                        description = if (place == 0) stringResource(R.string.player_album_art) else null,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val drag = offsetX.floatValue
                                translationX = place * pagePx + drag
                                // At rest the neighbours are only preloading: hidden, or they
                                // would show over the queue while the pages are swiped.
                                alpha = if (place == 0 || drag != 0f) 1f else 0f
                            }
                    )
                }
            }
        }
    }
}

@Composable
private fun CoverTile(song: EntryDto, url: String?, description: String?, modifier: Modifier) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .clip(shape)
            // Tile painted behind the artwork, matching NoArtworkThumb's backdrop: while
            // the bitmap is being fetched the square keeps its shape and tone instead of
            // becoming a transparent hole that the halo shows through.
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
    ) {
        if (url != null) {
            AsyncImage(
                model = rememberCoverRequest(url),
                contentDescription = description,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            NoArtworkThumb(seedKey = song.id, modifier = Modifier.fillMaxSize(), shape = shape)
        }
    }
}
