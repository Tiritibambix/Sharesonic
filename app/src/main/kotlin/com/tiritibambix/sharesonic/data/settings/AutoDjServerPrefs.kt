package com.tiritibambix.sharesonic.data.settings

import com.google.gson.Gson
import com.google.gson.JsonObject

/*
 * The Auto-DJ settings as Velvet stores them for each user, among the preferences of
 * `/api/v1/user/settings`. Every preference is a string.
 *
 * The web player keeps some of its Auto-DJ settings there: those are read and written under
 * its own names. The others (tempo, key, genres, track length, artist cooldown) never leave
 * its browser, so they go under a name of our own, for the user's other Sharesonic devices.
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
private const val OWN = "sharesonic_autodj"

/** The content of [OWN], as JSON. Null: not sent, by another version of the app. */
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
    put(
        OWN,
        gson.toJson(
            OwnPrefs(
                useBpm = useBpm,
                bpmRange = bpmTightRange,
                useHarmonicMixing = useHarmonicMixing,
                artistCooldown = artistCooldown,
                genreMode = genreMode,
                genres = genres,
                durationFilter = durationFilterEnabled,
                minDurationSec = minDurationSec,
                maxDurationSec = maxDurationSec,
                allowUnknownDuration = allowUnknownDuration,
            )
        )
    )
}

/** These settings with what the server holds. What it was never sent stays as it is here. */
fun AutoDjSettings.withServerPrefs(prefs: JsonObject, libraries: List<String>): AutoDjSettings {
    /** Null when the server never got [key], empty when the web player cleared it. */
    fun text(key: String): String? =
        prefs.get(key)?.let { if (it.isJsonPrimitive) it.asString else "" }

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
        useBpm = own.useBpm ?: useBpm,
        bpmTightRange = own.bpmRange?.coerceIn(5, 30) ?: bpmTightRange,
        useHarmonicMixing = own.useHarmonicMixing ?: useHarmonicMixing,
        artistCooldown = own.artistCooldown?.coerceIn(1, 10) ?: artistCooldown,
        genreMode = own.genreMode ?: genreMode,
        genres = own.genres ?: genres,
        durationFilterEnabled = own.durationFilter ?: durationFilterEnabled,
        minDurationSec = own.minDurationSec?.coerceAtLeast(0) ?: minDurationSec,
        maxDurationSec = own.maxDurationSec?.coerceAtLeast(0) ?: maxDurationSec,
        allowUnknownDuration = own.allowUnknownDuration ?: allowUnknownDuration,
    )
}

private fun stringList(json: String): List<String> = runCatching {
    gson.fromJson(json, Array<String>::class.java).map { it.trim() }.filter { it.isNotEmpty() }
}.getOrDefault(emptyList())
