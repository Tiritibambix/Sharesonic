package com.tiritibambix.sharesonic.ui.home

import com.tiritibambix.sharesonic.data.PlayedSong
import com.tiritibambix.sharesonic.data.Result
import com.tiritibambix.sharesonic.data.VelvetRepository
import com.tiritibambix.sharesonic.data.api.models.EntryDto
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** In the order they show. */
enum class MixKind {
    /** What this user usually plays around this time of day. */
    THIS_HOUR,
    /** Songs played a lot once, and not for a while. */
    FORGOTTEN,
    /** Songs of artists similar to one this user listens to a lot. */
    BECAUSE
}

/** A ready-made list of songs on the Home screen. [artist]: for [MixKind.BECAUSE]. */
data class HomeMix(val kind: MixKind, val songs: List<EntryDto>, val artist: String? = null) {
    val key: String get() = "$kind|${artist.orEmpty()}"
}

/**
 * Builds the mixes of the Home screen. The server has no such lists: they are made here from
 * the listening history, the play counts and the similar artists. Songs come in a random
 * order, so that a mix doesn't always start the same way. A list that would be too short is
 * left out.
 *
 * Every function returns null when the server could not be reached.
 */
internal class HomeMixer(private val velvet: VelvetRepository, private val token: String) {

    /** Songs played within [HOUR_SPAN_MIN] of this time of day over the last weeks. */
    suspend fun thisHour(): List<HomeMix>? {
        val now = ZonedDateTime.now()
        // Without what was played just now, which would fill the list with itself.
        val r = velvet.history(
            token,
            fromMs = now.minusDays(HISTORY_DAYS).toInstant().toEpochMilli(),
            toMs = now.minusHours(12).toInstant().toEpochMilli(),
        )
        if (r !is Result.Success) return null
        val paths = r.data
            .filter { (it.completed || it.playedMs >= LISTENED_MS) && isAroundNow(it.startedAt, now) }
            .mapNotNull { it.filepath }
            .groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }
            .take(MIX_SIZE).map { it.key }
        if (paths.size < MIN_SIZE) return emptyList()
        // No tags at all: a file the server no longer has.
        val songs = velvet.entriesForFilepaths(token, paths).filter { it.artist != null || it.duration != null }
        return mix(MixKind.THIS_HOUR, songs)
    }

    private fun isAroundNow(atMs: Long, now: ZonedDateTime): Boolean {
        val at = Instant.ofEpochMilli(atMs).atZone(ZoneId.systemDefault())
        val gap = abs(at.hour * 60 + at.minute - (now.hour * 60 + now.minute))
        return minOf(gap, DAY_MIN - gap) <= HOUR_SPAN_MIN
    }

    suspend fun playCounts(): List<PlayedSong>? =
        (velvet.playCounts(token, PLAY_COUNTS) as? Result.Success)?.data

    fun forgotten(played: List<PlayedSong>): List<HomeMix> {
        val limit = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(FORGOTTEN_DAYS)
        val songs = played.filter { it.plays >= FORGOTTEN_PLAYS && it.lastPlayedMs in 1 until limit }
        // Among the most played of them, not always the same ones.
        return mix(MixKind.FORGOTTEN, songs.take(MIX_SIZE * 2).map { it.song })
    }

    /**
     * Up to [BECAUSE_MIXES] mixes, for artists picked at random among the favourite ones.
     * [onFound] gets the list each time it grows: looking up similar artists can take the
     * server several seconds. Nothing when its similar-artists source is off.
     */
    suspend fun because(played: List<PlayedSong>, onFound: (List<HomeMix>) -> Unit) {
        val artists = played
            .filter { !it.song.artist.isNullOrBlank() }
            .groupBy { it.song.artist.orEmpty() }
            .mapValues { (_, songs) -> songs.sumOf { it.plays } }
            .entries.sortedByDescending { it.value }
            .take(FAVOURITE_ARTISTS).map { it.key }
            .shuffled()
        var found = emptyList<HomeMix>()
        for (artist in artists.take(BECAUSE_TRIES)) {
            if (found.size == BECAUSE_MIXES) break
            val similar = (velvet.getSimilarArtists(token, artist) as? Result.Success)?.data.orEmpty()
            if (similar.isEmpty()) continue
            val songs = velvet.songsByArtists(token, similar.take(50), MIX_SIZE)
            if (songs !is Result.Success) continue
            val mix = mix(MixKind.BECAUSE, songs.data, artist)
            if (mix.isNotEmpty()) {
                found = found + mix
                onFound(found)
            }
        }
    }

    private fun mix(kind: MixKind, songs: List<EntryDto>, artist: String? = null): List<HomeMix> =
        if (songs.size < MIN_SIZE) emptyList()
        else listOf(HomeMix(kind, songs.shuffled().take(MIX_SIZE), artist))

    private companion object {
        /** 50 at most: a limit of `songs-by-artists`. */
        const val MIX_SIZE = 50
        const val MIN_SIZE = 8
        const val DAY_MIN = 24 * 60
        const val HOUR_SPAN_MIN = 90
        const val HISTORY_DAYS = 60L
        /** Listened to this long, a song counts even when it was cut before its end. */
        const val LISTENED_MS = 60_000L
        const val PLAY_COUNTS = 500
        const val FORGOTTEN_PLAYS = 3
        const val FORGOTTEN_DAYS = 60L
        const val FAVOURITE_ARTISTS = 10
        const val BECAUSE_MIXES = 2
        const val BECAUSE_TRIES = 5
    }
}
