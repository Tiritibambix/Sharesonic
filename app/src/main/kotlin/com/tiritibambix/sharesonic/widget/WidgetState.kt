package com.tiritibambix.sharesonic.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import com.tiritibambix.sharesonic.data.playback.PlaybackStateStore
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import com.tiritibambix.sharesonic.playback.PlaybackService
import com.tiritibambix.sharesonic.playback.albumArtUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The track the widget shows, kept in each widget's own Glance state: it has to outlive the
 * app. What is a setting (theme, Auto-DJ, repeat…) is read from the settings instead, see
 * [WidgetLook].
 */
data class WidgetSnapshot(
    /** Null: nothing to play. */
    val title: String? = null,
    val artist: String? = null,
    /** Native Velvet filepath, the id the rate endpoint takes. Null for a song that can't
     *  be rated. */
    val filepath: String? = null,
    /** Identifies the artwork (the picture itself is a file, see WidgetCover.kt). Stored
     *  without its query, which holds the session token: this state is a plain file. */
    val coverArtUrl: String? = null,
    /** The picture is there to be read. */
    val coverReady: Boolean = false,
    /** The artwork's vivid colour, as in the player. */
    val artColor: Int? = null,
    val isPlaying: Boolean = false,
    /** 0..5 stars (the server counts 0..10). */
    val rating: Int = 0,
)

private object WidgetKeys {
    val TITLE       = stringPreferencesKey("title")
    val ARTIST      = stringPreferencesKey("artist")
    val FILEPATH    = stringPreferencesKey("filepath")
    val COVER_URL   = stringPreferencesKey("cover_url")
    val COVER_READY = booleanPreferencesKey("cover_ready")
    val ART_COLOR   = intPreferencesKey("art_color")
    val IS_PLAYING  = booleanPreferencesKey("is_playing")
    val RATING      = intPreferencesKey("rating")
}

fun Preferences.toWidgetSnapshot(): WidgetSnapshot = WidgetSnapshot(
    title       = this[WidgetKeys.TITLE]?.takeIf { it.isNotEmpty() },
    artist      = this[WidgetKeys.ARTIST]?.takeIf { it.isNotEmpty() },
    filepath    = this[WidgetKeys.FILEPATH]?.takeIf { it.isNotEmpty() },
    coverArtUrl = this[WidgetKeys.COVER_URL]?.takeIf { it.isNotEmpty() },
    coverReady  = this[WidgetKeys.COVER_READY] ?: false,
    artColor    = this[WidgetKeys.ART_COLOR],
    isPlaying   = this[WidgetKeys.IS_PLAYING] ?: false,
    rating      = this[WidgetKeys.RATING] ?: 0,
)

/**
 * The placed widgets. Asked from Android rather than Glance, whose own list doesn't have a
 * widget yet while it is being placed. Android TV has no widgets at all.
 */
private fun widgetIds(context: Context): List<GlanceId> {
    if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_APP_WIDGETS)) return emptyList()
    val manager = GlanceAppWidgetManager(context)
    return AppWidgetManager.getInstance(context)
        .getAppWidgetIds(ComponentName(context, SharesonicWidgetReceiver::class.java))
        .toList()
        // Throws for a widget that was removed meanwhile.
        .mapNotNull { runCatching { manager.getGlanceIdBy(it) }.getOrNull() }
}

/** Draw the widgets again, for a change of settings. */
suspend fun redrawWidgets(context: Context) {
    val widget = SharesonicWidget()
    widgetIds(context).forEach { widget.update(context, it) }
}

/** Change what the widgets show. Only draws those for which something did change. */
suspend fun pushWidgetState(context: Context, transform: (WidgetSnapshot) -> WidgetSnapshot) {
    val widget = SharesonicWidget()
    widgetIds(context).forEach { id ->
        var changed = false
        updateAppWidgetState(context, PreferencesGlanceStateDefinition, id) { prefs ->
            val current = prefs.toWidgetSnapshot()
            val next = transform(current).let { it.copy(coverArtUrl = it.coverArtUrl?.withoutToken()) }
            changed = next != current
            if (!changed) return@updateAppWidgetState prefs
            prefs.toMutablePreferences().apply {
                this[WidgetKeys.TITLE]       = next.title.orEmpty()
                this[WidgetKeys.ARTIST]      = next.artist.orEmpty()
                this[WidgetKeys.FILEPATH]    = next.filepath.orEmpty()
                this[WidgetKeys.COVER_URL]   = next.coverArtUrl.orEmpty()
                this[WidgetKeys.COVER_READY] = next.coverReady
                this[WidgetKeys.IS_PLAYING]  = next.isPlaying
                this[WidgetKeys.RATING]      = next.rating
                remove(WidgetKeys.ART_COLOR)
                next.artColor?.let { this[WidgetKeys.ART_COLOR] = it }
            }
        }
        if (changed) widget.update(context, id)
    }
}

/**
 * Show [track] on the widgets: the text and buttons at once, then its cover when it isn't
 * there yet. Nothing changes if [stillTrue] is false by the time it is written.
 *
 * Cancelling it stops the download only: a change written but not drawn would stay unseen.
 */
suspend fun showOnWidgets(context: Context, track: WidgetSnapshot, stillTrue: () -> Boolean = { true }) {
    val cover = track.coverArtUrl?.withoutToken()
    var coverMissing = false
    withContext(NonCancellable) {
        pushWidgetState(context) { old ->
            if (!stillTrue()) return@pushWidgetState old
            val ready = cover != null && old.coverArtUrl == cover && old.coverReady
            if (cover != null && !ready) coverMissing = true
            track.copy(coverReady = ready, artColor = if (ready) old.artColor else null)
        }
    }
    if (!coverMissing) return
    val art = cacheWidgetCover(context, track.coverArtUrl!!) ?: return
    withContext(NonCancellable) {
        pushWidgetState(context) {
            if (it.coverArtUrl == cover) it.copy(coverReady = true, artColor = art.color) else it
        }
    }
}

/** For what must go on once its caller is gone: a broadcast, a service being destroyed. */
private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

/**
 * Make the widgets true again when no player event will: the app just started, the service
 * just stopped, a widget was just placed. Without it a new widget stayed empty until the next
 * song, and one whose app was killed kept showing "pause".
 */
fun syncWidgets(context: Context) {
    val app = context.applicationContext
    scope.launch {
        try {
            if (widgetIds(app).isEmpty()) return@launch
            if (PlaybackService.hasQueue) PlaybackService.refreshWidgets() else showSavedSession(app)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("SharesonicWidget", "could not refresh the widgets", e)
        }
    }
}

/** Nothing is loaded: show the track a tap on play would resume. */
private suspend fun showSavedSession(context: Context) {
    val saved = PlaybackStateStore(context).load()
    val song = saved?.queue?.let { it.getOrNull(saved.index) ?: it.firstOrNull() }
    val track = if (song == null) WidgetSnapshot() else WidgetSnapshot(
        title = song.displayName,
        artist = song.artist,
        filepath = song.id.takeUnless { id -> id.all { it.isDigit() } },
        coverArtUrl = albumArtUrl(SettingsRepository(context).settings.first(), song),
        isPlaying = PlaybackService.isStarting,
        rating = (song.rating ?: 0) / 2,
    )
    showOnWidgets(context, track, stillTrue = { !PlaybackService.hasQueue })
}

internal fun String.withoutToken(): String = substringBefore('?')
