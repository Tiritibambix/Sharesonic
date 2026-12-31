package com.tiritibambix.sharesonic.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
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
import kotlin.random.Random

/**
 * A waveform-style seek bar: a row of vertical bars whose played portion is
 * tinted [playedColor] and the rest [trackColor]. Tap or drag anywhere to seek.
 *
 * The bar heights are **deterministic per track** — seeded from [seedKey] (the
 * track id) — so a given track always shows the same shape and the waveform
 * doesn't shimmer as the position updates. This is a decorative waveform (no real
 * audio analysis); it reads as "music UI" and clearly shows progress.
 *
 * @param fraction current playback position as 0..1
 * @param seedKey stable per-track key (e.g. the song id) driving the bar shape
 * @param onSeek committed seek fraction (on tap, or when a drag ends)
 * @param onScrub optional live fraction while dragging (null when the drag ends),
 *   so the caller can show the scrubbed time before the seek commits
 */
@Composable
fun WaveformSeekBar(
    fraction: Float,
    seedKey: String,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    playedColor: Color,
    trackColor: Color,
    barCount: Int = 112,
    onScrub: ((Float?) -> Unit)? = null
) {
    // Deterministic bar heights (0.18..1.0 of the available height), stable per track.
    val heights = remember(seedKey, barCount) {
        val rng = Random(seedKey.hashCode())
        FloatArray(barCount) { 0.18f + rng.nextFloat() * 0.82f }
    }

    // Keyed on the track, like the gesture detectors below: when the key changes
    // mid-drag the pointerInput is cancelled outright, without onDragEnd or
    // onDragCancel running, so a drag interrupted by a track change would
    // otherwise leave the played portion stuck at the dropped position.
    var dragFraction by remember(seedKey) { mutableStateOf<Float?>(null) }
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
            .pointerInput(seedKey) {
                detectTapGestures { pos ->
                    currentOnSeek((pos.x / size.width).coerceIn(0f, 1f))
                }
            }
            .pointerInput(seedKey) {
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
