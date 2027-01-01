package com.tiritibambix.sharesonic.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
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
    val previous = if (withNeighbours) state.previousIndex?.let(state.queue::getOrNull) else null
    val next = if (withNeighbours) state.nextIndex?.let(state.queue::getOrNull) else null

    val offsetX = rememberTrackOffset(state)

    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        val pagePx = with(LocalDensity.current) { maxWidth.toPx() }
        val side = minOf(maxWidth - 32.dp, maxHeight - 16.dp).coerceAtLeast(0.dp)
        Box(
            modifier = Modifier
                .size(side)
                // On the fixed square, not on the moving covers.
                .trackSwipe(
                    state = state,
                    offsetX = offsetX,
                    widthPx = { pagePx },
                    nextKnown = next != null,
                    enabled = !isTV,
                    onSkipNext = onSkipNext,
                    onSkipPrev = onSkipPrev,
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
        song.djPick?.let { DjCoverBadge(it, Modifier.align(Alignment.BottomStart).padding(12.dp)) }
    }
}
