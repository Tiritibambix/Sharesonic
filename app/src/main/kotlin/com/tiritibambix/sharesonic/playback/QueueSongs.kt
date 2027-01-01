package com.tiritibambix.sharesonic.playback

import androidx.media3.common.MediaItem
import com.tiritibambix.sharesonic.data.api.models.EntryDto
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import java.util.concurrent.atomic.AtomicInteger

/**
 * Full song data for everything handed to the player, keyed by media id.
 *
 * The player only carries media ids plus a few display fields, and both the
 * ViewModel and [PlaybackService] add tracks to it. This process-wide lookup lets
 * either side turn a player item back into the [EntryDto] it was built from: the UI
 * to rebuild its queue (after being reopened, or when the service added a track),
 * the service to seed Auto-DJ with the current track's BPM / key / genre.
 *
 * It lives exactly as long as the player does (same process), and is bounded so a
 * long run of 5000-track shuffles can't grow it forever.
 */
object QueueSongs {
    private const val MAX = 12_000
    private val songs = LinkedHashMap<String, EntryDto>()

    @Synchronized
    fun put(song: EntryDto) {
        if (song.id.isBlank()) return
        songs.remove(song.id)   // re-insert last: the eldest entry is the one evicted
        songs[song.id] = song
        if (songs.size > MAX) songs.remove(songs.keys.first())
    }

    private val _ratings = MutableSharedFlow<Pair<String, Int?>>(extraBufferCapacity = 16)
    /** Song id to its new rating (0-10, null = none), whoever changed it. */
    val ratings: SharedFlow<Pair<String, Int?>> = _ratings

    /** [id] was rated, from the app or from the widget: the other one has to follow. */
    fun setRating(id: String, rating: Int?) {
        synchronized(this) { songs[id]?.let { songs[id] = it.copy(rating = rating) } }
        _ratings.tryEmit(id to rating)
    }

    @Synchronized
    private fun get(id: String): EntryDto? = songs[id]

    /** The song behind [item], or a minimal one rebuilt from the item's own metadata. */
    fun resolve(item: MediaItem): EntryDto {
        get(item.mediaId)?.let { return it }
        val meta = item.mediaMetadata
        return EntryDto(
            id = item.mediaId,
            title = meta.title?.toString(),
            artist = meta.artist?.toString(),
            album = meta.albumTitle?.toString(),
            // Artwork URLs look like <server>/album-art/<file>?token=…
            coverArt = meta.artworkUri
                ?.takeIf { it.pathSegments.contains("album-art") }
                ?.lastPathSegment,
            path = item.mediaId,
        )
    }
}

/**
 * Whether a PlayerViewModel exists. While it does, it picks the Auto-DJ tracks; the
 * service takes over when it doesn't. A counter rather than a flag: on a quick close
 * and reopen, the new ViewModel can be created before the old one is cleared.
 */
object PlayerUi {
    private val instances = AtomicInteger(0)
    val isAlive: Boolean get() = instances.get() > 0
    fun attached() { instances.incrementAndGet() }
    fun detached() { instances.decrementAndGet() }
}
