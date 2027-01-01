package com.tiritibambix.sharesonic.widget

import android.content.Context
import androidx.media3.common.Player
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import com.tiritibambix.sharesonic.playback.QueueSongs
import com.tiritibambix.sharesonic.playback.wantsToPlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/**
 * Keeps the widgets in step with the player. It belongs to the playback service, and nothing
 * else writes the current track on them: the app and the service used to do it side by side,
 * and could overwrite each other.
 *
 * Everything runs on [scope], the player's thread.
 */
class WidgetPublisher(
    private val context: Context,
    private val player: Player,
    private val settingsRepo: SettingsRepository,
    private val scope: CoroutineScope,
) : Player.Listener {

    private val track = MutableStateFlow<WidgetSnapshot?>(null)

    fun start() {
        player.addListener(this)
        scope.launch { QueueSongs.ratings.collect { readPlayer() } }
        // In order, and only the latest: a cover still loading for a skipped track is dropped.
        scope.launch { track.filterNotNull().collectLatest { showOnWidgets(context, it) } }
        // The first value is what the widgets were drawn with.
        scope.launch { widgetLook(settingsRepo).drop(1).collect { redrawWidgets(context) } }
    }

    /** Once per round of changes, with all of them done. */
    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(
                Player.EVENT_TIMELINE_CHANGED,
                Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_PLAY_WHEN_READY_CHANGED,
                Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED,
            )
        ) readPlayer()
    }

    /** Write it again, for a widget that was just placed. */
    fun republish() {
        readPlayer()
        track.value?.let { scope.launch { showOnWidgets(context, it) } }
    }

    private fun readPlayer() {
        val item = player.currentMediaItem
        if (item == null) {
            // Empty because the queue was cleared, not because it isn't loaded yet.
            if (track.value != null) track.value = WidgetSnapshot()
            return
        }
        val meta = item.mediaMetadata
        track.value = WidgetSnapshot(
            title = meta.title?.toString()?.takeIf { it.isNotBlank() } ?: item.mediaId,
            artist = meta.artist?.toString(),
            filepath = item.mediaId.takeUnless { id -> id.all { it.isDigit() } },
            coverArtUrl = meta.artworkUri?.toString(),
            isPlaying = player.wantsToPlay,
            rating = (QueueSongs.resolve(item).rating ?: 0) / 2,
        )
    }
}
