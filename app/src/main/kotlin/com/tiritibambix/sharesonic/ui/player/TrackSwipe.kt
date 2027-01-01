package com.tiritibambix.sharesonic.ui.player

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** How far the track must be dragged to change it, as a share of the width it crosses. */
private const val SWIPE_DISTANCE = 0.2f
/** Or how fast it must be flicked. */
private val SwipeVelocity = 400.dp

/**
 * How far the current track is dragged sideways, in px. A new track starts centred: its
 * cover has just been brought to the middle by the drag, so replacing the offset in the
 * same frame shows no jump.
 */
@Composable
internal fun rememberTrackOffset(state: PlayerState): MutableFloatState =
    remember(state.queueIndex, state.currentSong?.id) { mutableFloatStateOf(0f) }

/**
 * Changes track when dragged sideways: left = next, right = previous. The caller draws the
 * current track at [offsetX] and its neighbours [widthPx] away on either side.
 *
 * Put it on something that doesn't move with the drag: a pointer position is relative to
 * its node, which must not move under the finger.
 *
 * @param nextKnown false when the next track has yet to be picked by Auto-DJ, or isn't drawn:
 *   the current one then comes back to the middle instead of leaving an empty space
 */
@Composable
internal fun Modifier.trackSwipe(
    state: PlayerState,
    offsetX: MutableFloatState,
    widthPx: () -> Float,
    nextKnown: Boolean,
    enabled: Boolean,
    onSkipNext: () -> Unit,
    onSkipPrev: () -> Unit,
): Modifier {
    val settling = remember(offsetX) { mutableStateOf(false) }
    val hasPrevious = state.previousIndex != null
    val dragState = rememberDraggableState { delta ->
        if (settling.value) return@rememberDraggableState
        val x = offsetX.floatValue + delta
        val nothingThere = (x > 0f && !hasPrevious) || (x < 0f && !state.canSkipNext)
        offsetX.floatValue += if (nothingThere) delta * 0.25f else delta
    }
    val flingPx = with(LocalDensity.current) { SwipeVelocity.toPx() }
    return draggable(
        state = dragState,
        orientation = Orientation.Horizontal,
        enabled = enabled,
        onDragStopped = { velocity ->
            val x = offsetX.floatValue
            val width = widthPx()
            val step = when {
                x < 0f && state.canSkipNext && velocity < flingPx &&
                    (x < -width * SWIPE_DISTANCE || velocity < -flingPx) -> 1
                x > 0f && hasPrevious && velocity > -flingPx &&
                    (x > width * SWIPE_DISTANCE || velocity > flingPx) -> -1
                else -> 0
            }
            settling.value = true
            try {
                if (step == 0 || (step == 1 && !nextKnown)) {
                    // Not far enough, or a next track Auto-DJ has yet to pick.
                    if (step == 1) onSkipNext()
                    animate(x, 0f, animationSpec = tween(200)) { v, _ -> offsetX.floatValue = v }
                } else {
                    animate(x, -step * width, animationSpec = tween(180)) { v, _ -> offsetX.floatValue = v }
                    if (step == 1) onSkipNext() else onSkipPrev()
                    // The track change replaces this offset. Should it never come, put the
                    // track back.
                    delay(1_000)
                    offsetX.floatValue = 0f
                }
            } finally {
                settling.value = false
            }
        }
    )
}
