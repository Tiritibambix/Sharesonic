package com.tiritibambix.sharesonic.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.tiritibambix.sharesonic.utils.LocalIsTV
import com.tiritibambix.sharesonic.utils.TvRowShape
import com.tiritibambix.sharesonic.utils.tvFocusRing

private const val WAVEFORM_BARS = 112

/** Bar height of silence, and of a whole track whose loudness isn't known (yet). */
private const val FLAT_BAR = 0.08f

/**
 * Bar heights from Velvet's waveform (600 loudness levels over the track, 0-255). The
 * loudest passage fills the bar. Null when there is nothing to draw.
 */
internal fun waveformBars(levels: List<Int>): FloatArray? {
    if (levels.isEmpty()) return null
    val bars = FloatArray(WAVEFORM_BARS) { i ->
        val from = i * levels.size / WAVEFORM_BARS
        val to = ((i + 1) * levels.size / WAVEFORM_BARS).coerceAtLeast(from + 1)
        levels.subList(from, to).average().toFloat()
    }
    val loudest = bars.max()
    if (loudest <= 0f) return null
    return FloatArray(WAVEFORM_BARS) { i -> (bars[i] / loudest).coerceIn(FLAT_BAR, 1f) }
}

/**
 * Bar heights to draw for [trackKey]: a flat line until [bars] is known (and for good when
 * the server can't tell), then the bars grow to their height.
 */
@Composable
internal fun rememberWaveformHeights(trackKey: String, bars: FloatArray?): FloatArray {
    val grown = remember(trackKey) { Animatable(0f) }
    LaunchedEffect(grown, bars != null) {
        if (bars != null) grown.animateTo(1f, tween(450))
    }
    val g = grown.value
    return remember(bars, g) {
        FloatArray(WAVEFORM_BARS) { i -> FLAT_BAR + ((bars?.get(i) ?: FLAT_BAR) - FLAT_BAR) * g }
    }
}

/**
 * A waveform-style seek bar: a row of vertical bars whose played portion is
 * tinted [playedColor] and the rest [trackColor]. Tap or drag anywhere to seek.
 *
 * The bars show how loud the track is over time: see [waveformBars] and
 * [rememberWaveformHeights].
 *
 * @param fraction current playback position as 0..1
 * @param heights height of each bar, 0..1 of the available height
 * @param trackKey stable per-track key (e.g. the song id): a drag ends when it changes
 * @param onSeek committed seek fraction (on tap, or when a drag ends)
 * @param onScrub optional live fraction while dragging (null when the drag ends),
 *   so the caller can show the scrubbed time before the seek commits
 */
@Composable
fun WaveformSeekBar(
    fraction: Float,
    heights: FloatArray,
    trackKey: String,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    playedColor: Color,
    trackColor: Color,
    onScrub: ((Float?) -> Unit)? = null
) {
    // Keyed on the track, like the gesture detectors below: when the key changes
    // mid-drag the pointerInput is cancelled outright, without onDragEnd or
    // onDragCancel running, so a drag interrupted by a track change would
    // otherwise leave the played portion stuck at the dropped position.
    var dragFraction by remember(trackKey) { mutableStateOf<Float?>(null) }
    val shown = (dragFraction ?: fraction).coerceIn(0f, 1f)
    val isTV = LocalIsTV.current

    // The gesture detectors below run once per track and keep whatever they captured
    // then, when the duration is often still unknown: a tap was ignored, or landed at a
    // spot computed from the previous track's length. Read the latest callbacks instead.
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentOnScrub by rememberUpdatedState(onScrub)

    Canvas(
        modifier = modifier
            // TV: D-pad left/right to seek ±5 % (~3 s on a 1 min track)
            .then(
                if (isTV) Modifier
                    // A bare focusable Canvas shows no focus at all.
                    .tvFocusRing(true, TvRowShape, 1f)
                    .focusable()
                    .onKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown) {
                            when (event.key) {
                                Key.DirectionLeft  -> { onSeek((fraction - 0.05f).coerceIn(0f, 1f)); true }
                                Key.DirectionRight -> { onSeek((fraction + 0.05f).coerceIn(0f, 1f)); true }
                                else -> false
                            }
                        } else false
                    }
                else Modifier
            )
            .pointerInput(trackKey) {
                detectTapGestures { pos ->
                    currentOnSeek((pos.x / size.width).coerceIn(0f, 1f))
                }
            }
            .pointerInput(trackKey) {
                detectHorizontalDragGestures(
                    onDragStart = { pos ->
                        val f = (pos.x / size.width).coerceIn(0f, 1f)
                        dragFraction = f
                        currentOnScrub?.invoke(f)
                    },
                    onHorizontalDrag = { change, _ ->
                        val f = (change.position.x / size.width).coerceIn(0f, 1f)
                        dragFraction = f
                        currentOnScrub?.invoke(f)
                    },
                    onDragEnd = {
                        dragFraction?.let { currentOnSeek(it) }
                        dragFraction = null
                        currentOnScrub?.invoke(null)
                    },
                    onDragCancel = {
                        dragFraction = null
                        currentOnScrub?.invoke(null)
                    }
                )
            }
    ) {
        val n = heights.size
        if (n == 0 || size.width <= 0f) return@Canvas
        val gap = 3f
        val barWidth = ((size.width - gap * (n - 1)) / n).coerceAtLeast(1f)
        val radius = CornerRadius(barWidth / 2f, barWidth / 2f)
        val centerY = size.height / 2f
        val playedBars = (shown * n).toInt()
        for (i in 0 until n) {
            val h = (heights[i] * size.height).coerceAtLeast(barWidth)
            val x = i * (barWidth + gap)
            drawRoundRect(
                color = if (i < playedBars) playedColor else trackColor,
                topLeft = Offset(x, centerY - h / 2f),
                size = Size(barWidth, h),
                cornerRadius = radius
            )
        }
    }
}
