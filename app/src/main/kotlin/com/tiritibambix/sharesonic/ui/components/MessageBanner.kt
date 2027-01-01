package com.tiritibambix.sharesonic.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.tiritibambix.sharesonic.ui.theme.textSecondary
import com.tiritibambix.sharesonic.utils.LocalIsTV
import com.tiritibambix.sharesonic.utils.UserMessages
import kotlinx.coroutines.delay

private const val SHOWN_MS = 5_000L
private const val SHOWN_WITH_ACTION_MS = 8_000L

/**
 * The latest of [UserMessages], on a card that slides in from the top, over whatever is on
 * screen: nothing moves to make room for it. It leaves by itself, or with a tap or an upward
 * swipe. The time only runs while the app is in front, so that what happened in the
 * background is still there to read.
 *
 * TV: shown only. It never takes the focus, so it has no button either.
 */
@Composable
fun MessageBanner(lifecycle: Lifecycle) {
    val message by UserMessages.current.collectAsState()

    LaunchedEffect(message, lifecycle) {
        val shown = message ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(if (shown.action != null) SHOWN_WITH_ACTION_MS else SHOWN_MS)
            UserMessages.dismiss(shown)
        }
    }

    AnimatedContent(
        targetState = message,
        transitionSpec = {
            (slideInVertically { -it } + fadeIn()) togetherWith
                (slideOutVertically { -it } + fadeOut()) using
                SizeTransform(clip = false)
        },
        contentAlignment = Alignment.TopCenter,
        // Under the top bar, whose buttons stay within reach.
        modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(top = 48.dp),
        label = "message",
    ) { shown ->
        if (shown != null) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                contentAlignment = Alignment.TopCenter,
            ) {
                MessageCard(shown)
            }
        }
    }
}

@Composable
private fun MessageCard(message: UserMessages.Message) {
    val isTV = LocalIsTV.current
    val dismiss = { UserMessages.dismiss(message) }
    Surface(
        modifier = Modifier
            .widthIn(max = 480.dp)
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
            .then(
                if (isTV) Modifier
                else Modifier.pointerInput(message) {
                    var dragged = 0f
                    detectVerticalDragGestures(onDragStart = { dragged = 0f }) { change, amount ->
                        change.consume()
                        dragged += amount
                        if (dragged < -16.dp.toPx()) dismiss()
                    }
                }
            ),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 6.dp,
        shadowElevation = 12.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier
                .then(if (isTV) Modifier else Modifier.clickable(onClick = dismiss))
                .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(22.dp),
            )
            Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                Text(
                    message.text.resolve(),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                message.detail?.let {
                    Text(
                        it.resolve(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            message.action?.takeIf { !isTV }?.let { action ->
                TextButton(onClick = { dismiss(); action.onClick() }) {
                    Text(stringResource(action.labelRes))
                }
            }
        }
    }
}

@Composable
private fun UserMessages.Text.resolve(): String = stringResource(res, *args)
