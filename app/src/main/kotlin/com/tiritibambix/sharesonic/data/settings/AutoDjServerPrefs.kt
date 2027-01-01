package com.tiritibambix.sharesonic.data.settings

import com.google.gson.Gson
import com.google.gson.JsonObject

/*
 * The Auto-DJ settings as Velvet stores them for each user, among the preferences of
 * `/api/v1/user/settings`. Every preference is a string.
 *
 * The web player keeps its Auto-DJ settings there (tempo, key, genres and track length since
 * Velvet 0.10.18): they are read and written under its own names. It has no artist cooldown,
 * which goes under a name of our own, for the user's other Sharesonic devices.
 * The server merges key by key and the web player leaves the keys it doesn't know alone.
 */

private const val SIMILAR = "dj_similar"
/** 0-10, two per star. */
private const val MIN_RATING = "dj_min_rating"
/** JSON list of every library to pick from: all of them when there is no restriction. */
private const val LIBRARIES = "dj_vpaths"
private const val KEYWORDS_ON = "dj_filter_on"
private const val KEYWORDS = "dj_filter_words"
private const val CROSSFADE = "crossfade"
private const val BPM_ON = "dj_bpm_cont"
private const val BPM_RANGE = "dj_bpm_tol"
private const val HARMONIC = "dj_harmonic"
private const val GENRES_ON = "dj_genre_on"
/** `whitelist` or `blacklist`, whether the filter is on or not. */
private const val GENRES_MODE = "dj_genre_mode"
/** JSON list; an entry can be a whole group of genres, see [GENRE_GROUP_PREFIX]. */
private const val GENRES = "dj_genre_list"
private const val LENGTH_ON = "dj_duration_on"
/** Seconds, 0 for no limit. */
private const val LENGTH_MIN = "dj_min_duration"
private const val LENGTH_MAX = "dj_max_duration"
private const val LENGTH_UNKNOWN = "dj_duration_unknown"
private const val OWN = "sharesonic_autodj"

/** The widest tempo range (±) the web player accepts. */
const val BPM_RANGE_MAX = 20

/** In the genre list, "GROUP:Rock" stands for all the genres of the server's group "Rock". */
const val GENRE_GROUP_PREFIX = "GROUP:"

/**
 * The content of [OWN], as JSON. Only the artist cooldown is still written: the others are
 * read from what an older version of the app sent, when the web player's own keys are missing.
 */
private data class OwnPrefs(
    val useBpm: Boolean? = null,
    val bpmRange: Int? = null,
    val useHarmonicMixing: Boolean? = null,
    val artistCooldown: Int? = null,
    val genreMode: String? = null,
    val genres: List<String>? = null,
    val durationFilter: Boolean? = null,
    val minDurationSec: Int? = null,
    val maxDurationSec: Int? = null,
    val allowUnknownDuration: Boolean? = null,
)

private val gson = Gson()

/** What to send to the server. [libraries]: all those the user has access to. */
fun AutoDjSettings.toServerPrefs(libraries: List<String>): Map<String, String> = buildMap {
    put(SIMILAR, if (useSimilarArtists) "1" else "0")
    put(MIN_RATING, (minRating * 2).toString())
    // The web player ignores an empty list, so "all" has to be spelled out.
    val picked = sourceFolders.ifEmpty { libraries }
    if (picked.isNotEmpty()) put(LIBRARIES, gson.toJson(picked))
    put(KEYWORDS_ON, if (keywordFilterEnabled) "1" else "0")
    put(KEYWORDS, gson.toJson(keywordFilterWords))
    put(CROSSFADE, crossfadeDurationSec.toString())
    put(BPM_ON, if (useBpm) "1" else "0")
    put(BPM_RANGE, bpmTightRange.coerceIn(1, BPM_RANGE_MAX).toString())
    put(HARMONIC, if (useHarmonicMixing) "1" else "0")
    put(GENRES_ON, if (genreMode != "off") "1" else "0")
    // Off here says nothing about the mode: leave the web player's.
    if (genreMode != "off") put(GENRES_MODE, genreMode)
    put(GENRES, gson.toJson(genres))
    put(LENGTH_ON, if (durationFilterEnabled) "1" else "0")
    put(LENGTH_MIN, minDurationSec.toString())
    put(LENGTH_MAX, maxDurationSec.toString())
    put(LENGTH_UNKNOWN, if (allowUnknownDuration) "1" else "0")
    put(OWN, gson.toJson(OwnPrefs(artistCooldown = artistCooldown)))
}

/** These settings with what the server holds. What it was never sent stays as it is here. */
fun AutoDjSettings.withServerPrefs(prefs: JsonObject, libraries: List<String>): AutoDjSettings {
    /** Null when the server never got [key], empty when the web player cleared it. */
    fun text(key: String): String? =
        prefs.get(key)?.let { if (it.isJsonPrimitive) it.asString else "" }

    /** Same, but null too when the web player never set [key]. */
    fun set(key: String): String? = text(key)?.takeIf { it.isNotEmpty() }
    fun switch(key: String): Boolean? = set(key)?.let { it == "1" }

    val own = text(OWN)
        ?.let { runCatching { gson.fromJson(it, OwnPrefs::class.java) }.getOrNull() }
        ?: OwnPrefs()

    return copy(
        useSimilarArtists = text(SIMILAR)?.let { it == "1" } ?: useSimilarArtists,
        minRating = text(MIN_RATING)?.let { (it.toIntOrNull() ?: 0) / 2 }?.coerceIn(0, 5) ?: minRating,
        sourceFolders = text(LIBRARIES)?.takeIf { libraries.isNotEmpty() }?.let { json ->
            val picked = stringList(json).filter { it in libraries }.distinct().sorted()
            if (picked.size == libraries.size) emptyList() else picked
        } ?: sourceFolders,
        keywordFilterEnabled = text(KEYWORDS_ON)?.let { it == "1" } ?: keywordFilterEnabled,
        keywordFilterWords = text(KEYWORDS)?.let { stringList(it) } ?: keywordFilterWords,
        crossfadeDurationSec = text(CROSSFADE)?.let { it.toIntOrNull() ?: 0 }?.coerceIn(0, 12)
            ?: crossfadeDurationSec,
        useBpm = switch(BPM_ON) ?: own.useBpm ?: useBpm,
        bpmTightRange = (set(BPM_RANGE)?.toIntOrNull() ?: own.bpmRange)?.coerceIn(1, BPM_RANGE_MAX)
            ?: bpmTightRange,
        useHarmonicMixing = switch(HARMONIC) ?: own.useHarmonicMixing ?: useHarmonicMixing,
        artistCooldown = own.artistCooldown?.coerceIn(1, 10) ?: artistCooldown,
        genreMode = switch(GENRES_ON)?.let { on ->
            if (!on) "off" else if (set(GENRES_MODE) == "blacklist") "blacklist" else "whitelist"
        } ?: own.genreMode ?: genreMode,
        genres = set(GENRES)?.let { stringList(it) } ?: own.genres ?: genres,
        durationFilterEnabled = switch(LENGTH_ON) ?: own.durationFilter ?: durationFilterEnabled,
        minDurationSec = (set(LENGTH_MIN)?.toIntOrNull() ?: own.minDurationSec)?.coerceAtLeast(0)
            ?: minDurationSec,
        maxDurationSec = (set(LENGTH_MAX)?.toIntOrNull() ?: own.maxDurationSec)?.coerceAtLeast(0)
            ?: maxDurationSec,
        allowUnknownDuration = switch(LENGTH_UNKNOWN) ?: own.allowUnknownDuration
            ?: allowUnknownDuration,
    )
}

/** What an Auto-DJ skip counts against. Kept on the server only, for every player of the user. */
data class SkipLearning(
    val on: Boolean = true,
    val songs: Boolean = true,
    val artists: Boolean = true,
    val genres: Boolean = true,
) {
    fun toServerPrefs(): Map<String, String> = mapOf(
        "dj_learn_skips" to on,
        "dj_learn_skip_songs" to songs,
        "dj_learn_skip_artists" to artists,
        "dj_learn_skip_genres" to genres,
    ).mapValues { if (it.value) "1" else "0" }

    companion object {
        /** Each one is on unless the server holds "0". */
        fun from(prefs: JsonObject): SkipLearning {
            fun on(key: String) =
                prefs.get(key)?.takeIf { it.isJsonPrimitive }?.asString != "0"
            return SkipLearning(
                on = on("dj_learn_skips"),
                songs = on("dj_learn_skip_songs"),
                artists = on("dj_learn_skip_artists"),
                genres = on("dj_learn_skip_genres"),
            )
        }
    }
}

private fun stringList(json: String): List<String> = runCatching {
    gson.fromJson(json, Array<String>::class.java).map { it.trim() }.filter { it.isNotEmpty() }
}.getOrDefault(emptyList())
