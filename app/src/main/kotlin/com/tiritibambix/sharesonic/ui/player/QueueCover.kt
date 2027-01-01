package com.tiritibambix.sharesonic.ui.player

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.data.api.models.EntryDto
import kotlin.math.PI
import kotlin.math.sin

/**
 * Cover at the start of a queue row. The current track's is dimmed under three small bars,
 * which move while [moving].
 */
@Composable
internal fun QueueCover(song: EntryDto, url: String?, isCurrent: Boolean, moving: Boolean) {
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier = Modifier.size(48.dp).clip(shape),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null) {
            AsyncImage(
                model = rememberCoverRequest(url),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    // Holds the place while the image loads, like the other covers.
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
            )
        } else {
            NoArtworkThumb(seedKey = song.id, modifier = Modifier.fillMaxSize(), shape = shape)
        }
        if (isCurrent) {
            val description = stringResource(R.string.player_now_playing)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .semantics { contentDescription = description },
                contentAlignment = Alignment.Center,
            ) {
                PlayingBars(moving, Modifier.size(18.dp))
            }
        }
    }
}

/** Three bars going up and down, at rest when not [moving]. */
@Composable
private fun PlayingBars(moving: Boolean, modifier: Modifier) {
    // Only exists while it is needed: an endless animation keeps the screen redrawing.
    val phase: State<Float>? = if (moving) {
        rememberInfiniteTransition(label = "playingBars").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1_800, easing = LinearEasing)),
            label = "phase",
        )
    } else {
        null
    }
    Canvas(modifier) {
        val turn = phase?.value // read here: redraws without recomposing
        val barWidth = size.width / 5f
        for (i in 0 until 3) {
            val level = if (turn == null) {
                REST_LEVEL
            } else {
                // Whole numbers of swings per turn, so that the loop has no jump.
                0.62f + 0.38f * sin(2.0 * PI * (SWINGS[i] * turn + STARTS[i])).toFloat()
            }
            val height = size.height * level
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(i * barWidth * 2f, size.height - height),
                size = Size(barWidth, height),
                cornerRadius = CornerRadius(barWidth / 2f),
            )
        }
    }
}

private const val REST_LEVEL = 0.3f
private val SWINGS = intArrayOf(2, 3, 2)
private val STARTS = floatArrayOf(0f, 0.35f, 0.6f)
