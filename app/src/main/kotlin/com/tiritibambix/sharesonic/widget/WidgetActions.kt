package com.tiritibambix.sharesonic.widget

import android.content.Context
import android.util.Log
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import com.tiritibambix.sharesonic.data.Result
import com.tiritibambix.sharesonic.data.VelvetRepository
import com.tiritibambix.sharesonic.data.VelvetSession
import com.tiritibambix.sharesonic.data.api.VelvetClient
import com.tiritibambix.sharesonic.data.playback.PlaybackStateStore
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import com.tiritibambix.sharesonic.playback.PlaybackService
import com.tiritibambix.sharesonic.playback.QueueSongs
import kotlinx.coroutines.flow.first

/**
 * Widget action callbacks. Each runs in a Glance-managed coroutine (a
 * background WorkManager thread) when the user taps a button.
 *
 * Transport does NOT touch a MediaController — that path (building a controller
 * from a background callback) proved unreliable. Instead each transport button
 * writes a command to DataStore that [com.tiritibambix.sharesonic.playback.PlaybackService]
 * observes and executes on its ExoPlayer directly. This reuses the exact
 * DataStore-observed mechanism that already makes Auto-DJ work. When no service is
 * running to observe it, [sendTransport] starts one, which restores the saved queue.
 *
 * Rating is a direct HTTP call (fine off the main thread) plus a Glance-state
 * push. Auto-DJ is a DataStore flag flip plus a Glance-state push.
 */

/** Deliver a transport command. False when there is nothing to play. */
private suspend fun sendTransport(context: Context, command: String): Boolean {
    if (PlaybackService.hasQueue) {
        SettingsRepository(context).sendWidgetCommand(command)
        return true
    }
    if (PlaybackStateStore(context).load() == null) return false
    return try {
        PlaybackService.startFromWidget(context, command)
        true
    } catch (e: IllegalStateException) {
        // Android 12+ refused the start from the background.
        Log.w("SharesonicWidget", "could not start playback: ${e.message}")
        false
    }
}

class PrevCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        sendTransport(context, "PREV")
    }
}

class PlayPauseCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        // Optimistic icon flip — mirror the Auto-DJ pattern that works: push
        // the toggled isPlaying to the widget's Glance state immediately so the
        // play/pause glyph switches on tap. The service's Player.Listener push
        // then confirms/corrects it with the real value.
        val prefs = getAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId)
        // With no queue loaded nothing is playing, whatever a killed app left on the icon.
        val playing = PlaybackService.hasQueue && prefs.toWidgetSnapshot().isPlaying
        pushWidgetState(context) { it.copy(isPlaying = !playing) }
        if (!sendTransport(context, "PLAY_PAUSE")) {
            pushWidgetState(context) { it.copy(isPlaying = false) }
        }
    }
}

class NextCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        sendTransport(context, "NEXT")
    }
}

/**
 * Rate the current track [StarsKey] stars (0..5). Tapping the already-set star
 * clears the rating. Skipped when the current track has no filepath (Subsonic
 * numeric-id song — not ratable natively).
 */
class RateCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val stars = parameters[StarsKey] ?: return
        // Read the current display state straight from this widget's Glance state.
        val prefs = getAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId)
        val snapshot = prefs.toWidgetSnapshot()
        val filepath = snapshot.filepath ?: return
        val newStars = if (snapshot.rating == stars) 0 else stars

        // Optimistic: reflect the new rating in the widget immediately.
        showRating(context, filepath, newStars)

        val settings = SettingsRepository(context).settings.first()
        val result = VelvetSession.ensureToken(settings)?.let { token ->
            VelvetRepository(VelvetClient.build(settings.serverUrl))
                .rateSong(token, filepath, newStars.takeIf { it > 0 })
        }
        // Revert on failure so the widget stays truthful.
        if (result !is Result.Success) showRating(context, filepath, snapshot.rating)
    }

    /** Show [stars] on the widget, unless it moved on to another track, and in the app:
     *  left out, the app would put its own old rating back on the widget. */
    private suspend fun showRating(context: Context, filepath: String, stars: Int) {
        pushWidgetState(context) { if (it.filepath == filepath) it.copy(rating = stars) else it }
        QueueSongs.setRating(filepath, stars.takeIf { it > 0 }?.times(2))
    }

    companion object {
        val StarsKey = ActionParameters.Key<Int>("widget_rate_stars")
    }
}

/**
 * Flip the persistent Auto-DJ flag AND push the new value into the widget's
 * Glance state so the pill updates immediately. The [PlaybackService] observes
 * the same flag for its own behaviour; when the app is alive the ViewModel
 * bridges it into PlayerState.
 */
class ToggleAutoDjCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val settingsRepo = SettingsRepository(context)
        val next = !settingsRepo.autoDjEnabled.first()
        settingsRepo.saveAutoDjEnabled(next)
        pushWidgetState(context) { it.copy(autoDjEnabled = next) }
    }
}
