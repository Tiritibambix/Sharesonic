package com.tiritibambix.sharesonic.data.api.models

import com.google.gson.annotations.SerializedName

// ── Subsonic API wrapper ───────────────────────────────────────────────────────

data class SubsonicEnvelope(
    @SerializedName("subsonic-response") val response: SubsonicBody
)

data class SubsonicBody(
    val status: String = "",
    val version: String = "",
    val randomSongs: RandomSongsContainer? = null,
    val searchResult3: SearchResult3? = null,
    val shares: SharesContainer? = null,
    val playlists: PlaylistsContainer? = null,
    val playlist: PlaylistDetailDto? = null,
    val error: SubsonicError? = null
)

data class SubsonicError(val code: Int = 0, val message: String = "")

// ── EntryDto — shared by Velvet file entries and Subsonic random-songs ────────

/**
 * For Velvet file-explorer entries:
 *   isDir=true  → id = Velvet directory path (for navigation)
 *   isDir=false → id = Subsonic track ID      (for playback / createShare)
 *
 * For Subsonic getRandomSongs entries:
 *   id = Subsonic track ID
 */
data class EntryDto(
    val id: String = "",
    val title: String? = null,
    val name: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val duration: Int? = null,
    val isDir: Boolean = false,
    val suffix: String? = null,
    val contentType: String? = null,
    val coverArt: String? = null,
    val track: Int? = null,
    /** Disc number in a set. */
    val disc: Int? = null,
    /** The album's artist, when tagged; [artist] is the track's. */
    val albumArtist: String? = null,
    val year: Int? = null,
    val path: String? = null,
    /** BPM as analysed by Velvet. Used by Auto-DJ for BPM continuity. */
    val bpm: Float? = null,
    /** Musical key in Camelot notation (e.g. "8A"). Used by Auto-DJ harmonic mixing. */
    val musicalKey: String? = null,
    /** Genre tags. Used by Auto-DJ genre filtering. */
    val genres: List<String>? = null,
    /** Genre family the server attached to this Auto-DJ candidate, when an admin
     *  has approved genre-family rules. Auto-DJ prefers it over deriving the
     *  family from the genre tag. */
    val genreFamily: String? = null,
    /** Learned-from-skips penalty (0..1) the server attaches to Auto-DJ candidates
     *  (`metadata["skip-penalty"]`, Velvet 0.10.13). Auto-DJ subtracts 0.15 × this from
     *  the score. Null/absent = nothing learned about this song. */
    val skipPenalty: Double? = null,
    /** User rating, 0–10 on Velvet's native scale (half-star precision). UI shows 0–5 stars = rating / 2. */
    val rating: Int? = null,
    /** Set on the songs Auto-DJ put in the queue: why it chose this one. */
    val djPick: DjPick? = null
) {
    val displayName: String get() = title ?: name ?: id
}

/**
 * Why Auto-DJ chose a song: what it has in common with what was playing, the most decisive
 * first. Plain strings because it is saved with the queue: an app update may bring others.
 */
data class DjPick(
    val reasons: List<String> = emptyList(),
    /** The artist it is close to, with [SIMILAR]. */
    val similarTo: String? = null
) {
    companion object {
        const val SIMILAR = "similar"
        const val TEMPO = "tempo"
        const val GENRE = "genre"
        const val ERA = "era"
        const val KEY = "key"
        /** Nothing in common, or chosen to leave a genre that had been playing for too long. */
        const val VARIETY = "variety"
    }
}

// ── Random songs (Subsonic getRandomSongs) ─────────────────────────────────────

data class RandomSongsContainer(val song: List<EntryDto> = emptyList())

// ── Search (Subsonic search3) ──────────────────────────────────────────────────

data class SearchResult3(
    val song: List<EntryDto> = emptyList(),
    val album: List<EntryDto> = emptyList(),
    val artist: List<TopLevelDir> = emptyList(),
    /** Real on-disk folders whose name matched the query (each isDir=true, id=browse_path). */
    val folder: List<EntryDto> = emptyList()
)

/**
 * [variants] carries every raw artist/album_artist tag value that normalizes
 * to [name] (see [com.tiritibambix.sharesonic.data.api.models.NativeSearchArtist]) —
 * needed to resolve this artist's real folder via
 * [com.tiritibambix.sharesonic.data.VelvetRepository.artistFolderSongs].
 */
data class TopLevelDir(val id: String = "", val name: String = "", val variants: List<String> = emptyList())

// ── Playlists (Subsonic getPlaylists / getPlaylist / createPlaylist / updatePlaylist) ──

data class PlaylistDto(
    val id: String = "",
    val name: String = "",
    val songCount: Int = 0,
    val duration: Int = 0,
    val coverArt: String? = null,
    val owner: String? = null
)

data class PlaylistsContainer(val playlist: List<PlaylistDto> = emptyList())

data class PlaylistDetailDto(
    val id: String = "",
    val name: String = "",
    val songCount: Int = 0,
    val duration: Int = 0,
    val entry: List<EntryDto> = emptyList()
)

// ── Shares (Subsonic createShare / getShares) ──────────────────────────────────

data class SharesContainer(val share: List<ShareDto> = emptyList())

data class ShareDto(
    val id: String = "",
    val url: String = "",
    val description: String? = null,
    val username: String? = null,
    val created: String? = null,
    val expires: String? = null,
    val visitCount: Int = 0
)
