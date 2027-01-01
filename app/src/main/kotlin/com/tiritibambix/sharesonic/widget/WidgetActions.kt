package com.tiritibambix.sharesonic.widget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.media3.common.Player
import com.tiritibambix.sharesonic.data.Result
import com.tiritibambix.sharesonic.data.VelvetRepository
import com.tiritibambix.sharesonic.data.VelvetSession
import com.tiritibambix.sharesonic.data.api.VelvetClient
import com.tiritibambix.sharesonic.data.playback.PlaybackStateStore
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import com.tiritibambix.sharesonic.playback.PlaybackService
import com.tiritibambix.sharesonic.playback.QueueSongs
import kotlinx.coroutines.flow.first

/*
 * What the widget's buttons do. Android runs these in the app's own process, the one the
 * playback service lives in, so they call it directly.
 */

/** Previous, play / pause, next: [CommandKey] is the name of a [PlaybackService.Command]. */
class TransportCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val command = PlaybackService.Command.valueOf(parameters[CommandKey] ?: return)
        // Bringing the service and the queue back takes a moment: answer the tap now.
        if (!PlaybackService.hasQueue) pushWidgetState(context) { it.copy(isPlaying = true) }
        if (!PlaybackService.runFromWidget(context, command)) syncWidgets(context)
    }

    companion object {
        val CommandKey = ActionParameters.Key<String>("widget_command")
    }
}

/** Off, whole queue, this track, off: like the player's button. */
class RepeatCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        PlaybackService.cycleRepeat(context)
        redrawWidgets(context)
    }
}

/** The service and the app both follow this setting. */
class ToggleAutoDjCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val settingsRepo = SettingsRepository(context)
        val on = !settingsRepo.autoDjEnabled.first()
        // It adds nothing to a queue that repeats. The service ends the repeat itself, but it
        // may not be there.
        if (on && !PlaybackService.hasQueue && settingsRepo.repeatMode.first() == Player.REPEAT_MODE_ALL) {
            settingsRepo.saveRepeatMode(Player.REPEAT_MODE_OFF)
        }
        settingsRepo.saveAutoDjEnabled(on)
        redrawWidgets(context)
    }
}

/** Rate the track [StarsKey] stars. Tapping the star it already has clears the rating. */
class RateCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val stars = parameters[StarsKey] ?: return
        val shown = getAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId).toWidgetSnapshot()
        val filepath = shown.filepath ?: return
        val newStars = if (shown.rating == stars) 0 else stars

        // At once, then back to what the server holds if it refuses.
        showRating(context, filepath, newStars)
        val settings = SettingsRepository(context).settings.first()
        val result = VelvetSession.ensureToken(settings)?.let { token ->
            VelvetRepository(VelvetClient.build(settings.serverUrl))
                .rateSong(token, filepath, newStars.takeIf { it > 0 })
        }
        if (result !is Result.Success) showRating(context, filepath, shown.rating)
    }

    /** Show [stars] on the widget, unless it moved on to another track, and in the app. */
    private suspend fun showRating(context: Context, filepath: String, stars: Int) {
        val rating = stars.takeIf { it > 0 }?.times(2)
        pushWidgetState(context) { if (it.filepath == filepath) it.copy(rating = stars) else it }
        QueueSongs.setRating(filepath, rating)
        if (PlaybackService.hasQueue) return
        // Nobody else will write it in the session the next start brings back.
        val store = PlaybackStateStore(context)
        store.load()?.let { saved ->
            store.save(
                saved.copy(queue = saved.queue.map { if (it.id == filepath) it.copy(rating = rating) else it })
            )
        }
    }

    companion object {
        val StarsKey = ActionParameters.Key<Int>("widget_rate_stars")
    }
}
