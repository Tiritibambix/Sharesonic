package com.tiritibambix.sharesonic.data.api.models

import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName

// ── Login ──────────────────────────────────────────────────────────────────────

data class VelvetLoginRequest(
    val username: String,
    val password: String
)

data class VelvetLoginResponse(
    val token: String? = null,
    val vpaths: List<String> = emptyList(),
    val err: String? = null
)

// ── Cross-device login pairing ─────────────────────────────────────────────────
// This device shows a short code; a device already signed in approves it, and
// this one gets a session without anyone typing a password on a remote.

/** `POST /api/v1/auth/pair/start` — no auth. */
data class VelvetPairStartResponse(
    val pairId: String? = null,
    /** Six characters from an unambiguous alphabet (no 0/O/1/I). */
    val code: String? = null,
    val expiresInSec: Int? = null,
)

/**
 * `GET /api/v1/auth/pair/status?pairId=` — no auth. `status` is `pending`,
 * `expired`, or `approved`; the approved answer carries the session and is
 * served exactly once (the pairing is consumed by it).
 */
data class VelvetPairStatusResponse(
    val status: String? = null,
    val token: String? = null,
    val vpaths: List<String> = emptyList(),
    val username: String? = null,
)

// ── User settings / cross-device queue ─────────────────────────────────────────
// `/api/v1/user/settings` keeps each user's preferences and playback queue on
// the server so a session can be picked up on another device. `prefs` holds the web
// player's own settings (volume, theme, the dj_* keys): only the Auto-DJ ones are
// read and written here, and only when the user asked for it (see AutoDjSync).

data class VelvetQueueEntry(
    val filepath: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
)

data class VelvetSavedQueue(
    val queue: List<VelvetQueueEntry> = emptyList(),
    val idx: Int = 0,
    /** Position in the current track, in SECONDS (the web player stores audio time). */
    val time: Double = 0.0,
    val playing: Boolean = false,
    /** Unix ms, set by whichever client last wrote. Decides which side is newer. */
    val savedAt: Long? = null,
)

data class VelvetUserSettingsResponse(
    val queue: VelvetSavedQueue? = null,
    val prefs: JsonObject? = null,
)

/** Body for `POST /api/v1/user/settings`. Merged server-side, so sending only
 *  `queue` leaves `prefs` untouched. */
data class VelvetUserSettingsRequest(
    val queue: VelvetSavedQueue,
)

/** Same, sending only some preferences: the server merges them key by key. */
data class VelvetUserPrefsRequest(
    val prefs: Map<String, String>,
)

// ── File Explorer ──────────────────────────────────────────────────────────────

data class FileExplorerRequest(
    val directory: String,
    val sort: Boolean = true,
    val pullMetadata: Boolean = false
)

data class FileExplorerResponse(
    val path: String? = null,
    val directories: List<VelvetDir> = emptyList(),
    val files: List<VelvetFile> = emptyList()
)

data class VelvetDir(
    val name: String = "",
    /** Full path provided by the server on non-root responses. */
    val path: String? = null
)

/**
 * A file entry from /api/v1/file-explorer.
 *
 * When pullMetadata=true, the server adds a nested [metadata] object shaped as:
 *   { "filepath": "library/Artist/Album/track.mp3", "metadata": { ... } }
 *
 * The [metadata.filepath] is the **full Velvet path** (library name + relative path)
 * and is the correct identifier for the native /media/<filepath>?token=<jwt> stream URL.
 *
 * NOTE: Velvet Subsonic IDs are plain integer DB row IDs — they are NOT related
 * to the [metadata.metadata.hash] field, which is the audio-file content hash.
 * Do not pass the hash to any Subsonic endpoint.
 */
data class VelvetFile(
    val name: String = "",
    val path: String? = null,
    val type: String? = null,
    /** Present when pullMetadata=true. Contains the full filepath + inner metadata. */
    val metadata: VelvetFileMetaWrapper? = null
) {
    /**
     * The full Velvet filepath (e.g. "library/Artist/Album/track.mp3").
     * Use this to build the native stream URL: /media/<filepath>?token=<jwt>
     */
    val velvetFilepath: String? get() = metadata?.filepath

    val isAudio: Boolean
        get() = type?.lowercase() in AUDIO_EXTENSIONS

    companion object {
        val AUDIO_EXTENSIONS = setOf(
            "mp3", "flac", "ogg", "opus", "m4a", "aac",
            "wav", "aiff", "wv", "ape", "mp4", "alac"
        )
    }
}

/** Outer wrapper returned by pullMetadata=true on each file entry. */
data class VelvetFileMetaWrapper(
    val filepath: String? = null,
    val metadata: VelvetInnerMetadata? = null,
    /** When the file was added, in Unix seconds. Only `/db/recent/added` sends it. */
    val ts: Double? = null
)

/** Inner metadata object (audio tags + file hash). */
data class VelvetInnerMetadata(
    val hash: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    @SerializedName("album-art") val albumArt: String? = null,
    /** Track BPM as detected by Velvet's audio analysis. */
    val bpm: Float? = null,
    /** Musical key in Camelot notation (e.g. "8A", "11B"). The server emits this
     *  under the JSON key "musical-key" (hyphen); the previous "musical_key"
     *  (underscore) never matched, so the key silently stayed null — it never showed
     *  in the UI and Auto-DJ harmonic mixing had no anchor key. */
    @SerializedName("musical-key") val musicalKey: String? = null,
    /** The song's genre tag, one text that can name several ("Soul, Funk"). The server has
     *  no list of genres: reading one left every song without a genre. */
    val genre: String? = null,
    /** Genre family (electronic / disco / soft / ambient / hard / other) the
     *  server attaches to Auto-DJ candidates once an admin has approved
     *  genre-family rules. Absent otherwise — Auto-DJ then derives the family
     *  from the genre tag itself, as it always did. */
    @SerializedName("genre-family") val genreFamily: String? = null,
    /** How much the server has learned to avoid this song from the user's quick skips
     *  of Auto-DJ picks (0..1). Attached to `returnAll` candidates since Velvet 0.10.13;
     *  absent when nothing was learned or when learning is off. */
    @SerializedName("skip-penalty") val skipPenalty: Double? = null,
    /** Release year (present in the fresh /db/metadata response). */
    val year: Int? = null,
    /** Track length in seconds (present in the /db/random-songs response). */
    val duration: Float? = null,
    /** Track number (present in the fresh /db/metadata response). */
    val track: Int? = null,
    @SerializedName("disk") val disc: Int? = null,
    @SerializedName("album-artist") val albumArtist: String? = null,
    /** User rating, 0–10 (Velvet's native scale — half-star precision; UI shows 0–5 stars = rating / 2). */
    val rating: Int? = null,
    /** Times this user played it (Home lists and automatic playlists only). */
    @SerializedName("play-count") val playCount: Int? = null,
    /** When this user last played it, in ms. Same lists. */
    @SerializedName("last-played") val lastPlayed: Double? = null
) {
    /** [genre] as the one-item list [EntryDto.genres] holds, null without a tag. */
    val genres: List<String>? get() = genre?.takeIf { it.isNotBlank() }?.let(::listOf)
}

// ── Native share ───────────────────────────────────────────────────────────────

/**
 * POST /api/v1/share — create a public share link.
 * [time] = number of days until expiry; omit for a permanent link.
 * The resulting URL is <serverUrl>/shared/<playlistId>.
 */
data class VelvetShareRequest(
    val playlist: List<String>,
    val time: Int? = null
)

data class VelvetShareResponse(
    val playlistId: String? = null,
    /** Unix timestamp (seconds) of expiry, or null for permanent links. */
    val expires: Long? = null
)

/** One item from GET /api/v1/share/list. */
data class VelvetShareListItem(
    val playlistId: String = "",
    val songCount: Int = 0,
    /** Unix timestamp (seconds) of expiry, or null for permanent links. */
    val expires: Long? = null
)

// ── Native random songs (POST /api/v1/db/random-songs) ────────────────────────

/** BPM range for Auto-DJ filtering. */
data class BpmRange(val min: Float, val max: Float)

/**
 * Request body for POST /api/v1/db/random-songs.
 *
 * Two modes:
 *  - **Single song** (default, [returnAll] null/false): the server returns one
 *    random song per call — used by shuffle-all ([getRandomSongs]).
 *  - **Batch** ([returnAll] = true): the server returns a broad candidate pool
 *    (up to ~500) — used by the redesigned Auto-DJ, which scores every candidate
 *    client-side (see [com.tiritibambix.sharesonic.playback.AutoDjOrchestrator]).
 *
 * Under the v0.4.0 soft-scoring redesign, Auto-DJ only sends the **hard scope**
 * filters (rating, similar-artist list, cooldown, vpath scope, track-length
 * window). BPM / musical-key / genre are scored client-side and are NEVER sent
 * as server-side filters — the [bpmRanges] / [musicalKeys] / [genres] fields
 * below are retained only for the legacy single-song path and are unused by the
 * current Auto-DJ.
 */
data class VelvetRandomSongsRequest(
    val ignoreList: List<Int> = emptyList(),
    val ignorePercentage: Float? = null,
    val ignoreVPaths: List<String>? = null,
    val filepathPrefix: String? = null,
    /** Return a broad candidate batch instead of a single song (Auto-DJ soft-scoring). */
    val returnAll: Boolean? = null,
    /** Legacy tight BPM range — unused by the soft-scoring Auto-DJ. */
    val bpmRanges: List<BpmRange>? = null,
    /** Legacy wide BPM range — unused by the soft-scoring Auto-DJ. */
    val bpmRangesWide: List<BpmRange>? = null,
    /** Legacy — unused by the soft-scoring Auto-DJ. */
    val requireBpm: Boolean? = null,
    /** Legacy Camelot key filter — unused by the soft-scoring Auto-DJ. */
    val musicalKeys: List<String>? = null,
    /** Legacy — unused by the soft-scoring Auto-DJ. */
    val requireMusicalKey: Boolean? = null,
    /** Prefer tracks from these artists (similar-artist list from the server's configured source). */
    val artists: List<String>? = null,
    /** Exclude tracks from these artists (artist cooldown). */
    val ignoreArtists: List<String>? = null,
    /** Legacy genre filter — unused by the soft-scoring Auto-DJ (scored client-side). */
    val genres: List<String>? = null,
    /** Legacy genre filter mode — unused by the soft-scoring Auto-DJ. */
    val genreMode: String? = null,
    /** Minimum track rating to include (0 = disabled). A true hard scope filter. */
    val minRating: Int? = null,
    /** Lower bound of the track-length window, in seconds. Omitted / 0 = no lower bound.
     *  A hard scope filter (like [minRating]) — never relaxed server-side (v0.4.24). */
    val minDuration: Int? = null,
    /** Upper bound of the track-length window, in seconds. Omitted / 0 = no upper bound. */
    val maxDuration: Int? = null,
    /** When a duration bound is set, whether tracks with no scanned duration are
     *  included. Default (null/false) excludes them. */
    val allowUnknownDuration: Boolean? = null
)

/**
 * Response from POST /api/v1/db/random-songs.
 * [songs] contains exactly one entry in single-song mode, or the full candidate
 * batch when the request set `returnAll = true`.
 * [ignoreList] is the input list with the returned song indices appended;
 * pass it back on the next call.
 * Reuses [VelvetFileMetaWrapper] — same shape as pullMetadata=true file-explorer entries.
 */
data class VelvetRandomSongsResponse(
    val songs: List<VelvetFileMetaWrapper> = emptyList(),
    val ignoreList: List<Int> = emptyList()
)

// ── Ratings ────────────────────────────────────────────────────────────────────

/**
 * Request body for POST /api/v1/db/rate-song.
 * Velvet's native rating scale is 0–10 (half-star precision); Sharesonic's UI
 * shows 0–5 stars, so the ViewModel sends `rating = stars * 2`. `null` clears it.
 */
data class VelvetRateSongRequest(
    val filepath: String,
    val rating: Int?
)

// ── Auth refresh ───────────────────────────────────────────────────────────────

/** Response from GET /api/v1/auth/refresh. */
data class VelvetRefreshResponse(val token: String? = null)

// ── On-demand art ─────────────────────────────────────────────────────────────

/** Response from GET /api/v1/files/art?fp=<filepath>. */
data class VelvetArtResponse(@SerializedName("aaFile") val aaFile: String? = null)

/**
 * Request body for POST /api/v1/db/metadata — full, fresh metadata for a single
 * track. The response reuses [VelvetFileMetaWrapper] (filepath + inner metadata),
 * and always carries bpm/musical-key/genres (via the server's renderMetadataObj),
 * regardless of how the track was originally queued (search results, for example,
 * don't carry those). Used to populate the Now Playing track-info dialog.
 */
data class MetadataRequest(val filepath: String)

/**
 * Response from GET /api/v1/lyrics?artist=&title=&filepath=&duration=.
 * The server fetches from lrclib and already parses LRC into [lines] — no
 * client-side tag stripping needed. Shapes:
 *   { "synced": true,  "lines": [{ "time": 12.3, "text": "…" }] }   // timed
 *   { "synced": false, "lines": [{ "time": null, "text": "…" }] }   // plain
 *   { "notFound": true }                                            // nothing
 */
data class LyricsResponse(
    val synced: Boolean? = null,
    val lines: List<LyricLine>? = null,
    val notFound: Boolean? = null
)

/** One lyric line: [time] in seconds for synced lyrics, null for plain. */
data class LyricLine(
    val time: Double? = null,
    val text: String? = null
)

/** GET /api/v1/db/waveform: 600 loudness levels over the track, 0-255. */
data class WaveformResponse(val waveform: List<Int>? = null)

// ── Native search (POST /api/v1/db/search) ────────────────────────────────────

data class NativeSearchRequest(
    val search: String,
    val noFolders: Boolean = true   // we don't need folder results in the UI
)

/**
 * A song, album, or file result from the native search endpoint.
 * All String fields are nullable — GSON bypasses Kotlin non-nullability
 * and would set them to null if absent, causing NPE on access.
 */
data class NativeSearchItem(
    /** For songs: "Artist - Title". For albums: album name. */
    val name: String? = null,
    /** Album-art cache filename — use with GET /album-art/<file>?token=<jwt>. */
    @SerializedName("album_art_file") val albumArtFile: String? = null,
    /** Full Velvet filepath — use as EntryDto.id for native streaming. */
    val filepath: String? = null,
    /** Track length in seconds (song / file results, Velvet v0.4.1+). */
    val duration: Float? = null
)

/**
 * A folder result from the native search endpoint — a real on-disk directory
 * whose name matched the query (Velvet trigram-searches folder names). This is
 * the precise, server-provided way to reach an artist/album folder: no path
 * guessing. [browsePath] is `/vpath/dirpath`, directly usable as a
 * file-explorer `directory` argument.
 */
data class NativeSearchFolder(
    @SerializedName("folder_name") val folderName: String? = null,
    @SerializedName("browse_path") val browsePath: String? = null
)

/**
 * An artist result from the native search endpoint.
 *
 * [name] is a normalized/cleaned display name (e.g. "Ben Liebrand" grouping
 * the raw tag "01 Ben Liebrand"). [variants] lists every raw artist/album_artist
 * tag value that normalizes to this name — the server computes this specifically
 * so callers can query by tag across all mistagged variants at once (see
 * artists_normalized in the Velvet server). Required by
 * [com.tiritibambix.sharesonic.data.VelvetRepository.artistFolderSongs], whose
 * server-side match is an exact match against the raw tag, not the normalized name.
 */
data class NativeSearchArtist(val name: String? = null, val variants: List<String>? = null)

data class NativeSearchResponse(
    /** Song results — each item has filepath and name formatted as "Artist - Title". */
    val title: List<NativeSearchItem> = emptyList(),
    val albums: List<NativeSearchItem> = emptyList(),
    val artists: List<NativeSearchArtist> = emptyList(),
    /** Real folders whose name matched the query — only present when noFolders=false. */
    val folders: List<NativeSearchFolder> = emptyList(),
    /** Songs matched only by filename (no tag-title hit). The Velvet webapp folds
     *  these into its Tracks results, de-duplicated against [title]. */
    val files: List<NativeSearchItem> = emptyList()
)

/**
 * Request body for POST /api/v1/db/artist-folder-songs — returns every song
 * whose artist/album_artist tag exactly matches one of [artists]. Callers
 * should pass an artist's normalized display name PLUS all of its raw tag
 * [NativeSearchArtist.variants], since the server match is exact-string
 * against the raw tag column, not the normalized name.
 */
data class ArtistFolderSongsRequest(val artists: List<String>)

/**
 * Request body for POST /api/v1/file-explorer/recursive — the server walks its
 * own filesystem under [directory] and returns every audio filepath in the
 * whole subtree as one flat array (no per-subfolder round-trips). The server
 * schema accepts ONLY `directory`, so this must not carry extra fields.
 */
data class RecursiveScanRequest(val directory: String)

// ── Native playlists (POST /api/v1/playlist/*) ────────────────────────────────

/**
 * One playlist as returned by GET /api/v1/playlist/getall.
 * Does NOT include song entries — use POST /api/v1/playlist/load to fetch them.
 * [name] is the playlist name AND the identifier used by all mutation endpoints.
 */
data class NativePlaylist(
    val name: String = "",
    val songCount: Int = 0,
    val totalDuration: Int = 0
)

/**
 * One song entry from POST /api/v1/playlist/load.
 * [id]       = SQLite rowid — used by POST /api/v1/playlist/remove-song { id }
 * [filepath] = "vpath/relative/path.mp3" — same format as file-explorer, use for streaming
 */
data class NativePlaylistEntry(
    val id: Int = 0,
    val filepath: String = "",
    /** The same as everywhere else, empty for a file the server hasn't indexed. */
    val metadata: VelvetInnerMetadata? = null
)

/** Body for POST /api/v1/playlist/load — fetch the full song list for one playlist. */
data class NativePlaylistLoadRequest(val playlistname: String)

// Playlist request bodies ───────────────────────��─────────────────────────────

data class NativePlaylistNewRequest(val title: String)
data class NativePlaylistDeleteRequest(val playlistname: String)
data class NativePlaylistRenameRequest(val oldName: String, val newName: String)
data class NativePlaylistAddSongRequest(val song: String, val playlist: String)
data class NativePlaylistRemoveSongRequest(val id: Int)
/** Overwrite a playlist's entire song list (used to reorder or bulk-replace). */
data class NativePlaylistSaveRequest(
    val title: String,
    val songs: List<String>,
    val live: Boolean = false
)

// ── Scrobble ───────────────────────────────────────────────────────────────────

/** Body for Last.fm and ListenBrainz scrobble / playing-now endpoints. */
data class ScrobbleFilepathRequest(val filePath: String)

// ── Play statistics (Wrapped) ──────────────────────────────────────────────────
//
// The same events Velvet's web player sends (src/api/wrapped.js), so a phone or TV
// session shows up in Wrapped, in the play counts and in Auto-DJ's skip learning.
// Joi on the server rejects unknown keys and wants `playedMs` as an integer, so these
// bodies carry exactly the schema's fields. Null fields are omitted by Gson.

/**
 * Auto-DJ decision trace handed over with `play-start` (`source = "autodj"` only).
 * The server logs it (one line per pick) and, more importantly, its presence is what
 * marks the play as an Auto-DJ pick (`dj_pick = 1`) — the only plays skip learning
 * looks at. Bounds mirror the server's Joi caps.
 */
data class PlayDjTrace(
    val cands: Int? = null,
    val score: Double? = null,
    val similar: Int? = null,
    val escape: String? = null,
    val dropArtist: Boolean? = null,
    val curBpm: Double? = null,
    val curKey: String? = null,
    val curYear: Int? = null,
    val curGenre: String? = null,
)

/** POST /api/v1/wrapped/play-start. [source]: manual | queue | shuffle | autodj | playlist | smart-playlist. */
data class PlayStartRequest(
    val filePath: String,
    val sessionId: String,
    val source: String,
    val dj: PlayDjTrace? = null,
)

/** `{ ok, eventId, resumed? }` — [resumed] when the server reused a recent unfinished play. */
data class PlayStartResponse(
    val ok: Boolean? = null,
    val eventId: Long? = null,
    val resumed: Boolean? = null,
)

/** Body of play-end / play-skip / play-stop. */
data class PlayEventRequest(val eventId: Long, val playedMs: Long)

/** Body of POST /api/v1/wrapped/pause. */
data class PlayPauseRequest(val eventId: Long)

/** Body of POST /api/v1/wrapped/session-end. */
data class SessionEndRequest(val sessionId: String)

// ── Similar artists ────────────────────────────────────────────────────────────

/**
 * Response from GET /api/v1/lastfm/similar-artists?artist=<name>.
 *
 * The path keeps "lastfm" for compatibility, but since Velvet 0.10.7 the data no
 * longer necessarily comes from Last.fm: the server admin picks ONE similar-artists
 * source (ListenBrainz by default, TIDAL, Last.fm, or Off) and this endpoint answers
 * from it. A Last.fm key without Last.fm Pro silently falls back to ListenBrainz
 * server-side. The app therefore never assumes a provider.
 *
 * Server shape (src/api/scrobbler.js):
 *   { artists: [...db variants...], displayArtists: [...], displayVariantMap: {},
 *     variantRankMap: { "<db artist variant>": <1-indexed rank> } }
 * An unconfigured / Off source answers `{ "artists": [] }`.
 *
 * - [artists] — every DB artist-name variant that resolves from the similar-artists
 *   list; passed back as the `artists` filter to /db/random-songs.
 * - [variantRankMap] — DB variant → 1-indexed similarity rank (lower = more
 *   similar). The Auto-DJ soft-scoring engine turns this into the similar-artist
 *   score (rank 1 → 1.0, decaying with rank).
 */
data class SimilarArtistsResponse(
    val artists: List<String> = emptyList(),
    val displayArtists: List<String> = emptyList(),
    val variantRankMap: Map<String, Int> = emptyMap()
)

/**
 * Response from GET /api/v1/lastfm/status (only the field Auto-DJ needs).
 * [similarArtists] is true when the server's chosen similar-artists source can
 * answer right now; false when it is Off or not configured. Null = an older
 * server that predates the field (treated as available).
 */
data class SimilarStatusResponse(
    val similarArtists: Boolean? = null
)

// ── Listening statistics ──────────────────────────────────────────────────────

data class StatsSong(
    /** Content hash of the file: the server gives no path here. */
    val hash: String = "",
    val title: String? = null,
    val artist: String? = null,
    @SerializedName("aaFile") val coverArt: String? = null,
    @SerializedName("play_count") val plays: Int = 0
)

data class StatsArtist(
    val artist: String = "",
    @SerializedName("play_count") val plays: Int = 0,
    @SerializedName("total_played_ms") val listenedMs: Long = 0
)

/** GET /api/v1/user/wrapped (only the fields the statistics page shows). */
data class StatsResponse(
    @SerializedName("total_plays") val totalPlays: Int = 0,
    @SerializedName("unique_songs") val uniqueSongs: Int = 0,
    @SerializedName("total_listening_ms") val listenedMs: Long = 0,
    /** Songs of the period never played before it. */
    @SerializedName("new_discoveries") val newDiscoveries: Int = 0,
    /** The 10 most played, like [topArtists]. */
    @SerializedName("top_songs") val topSongs: List<StatsSong> = emptyList(),
    @SerializedName("top_artists") val topArtists: List<StatsArtist> = emptyList(),
    /** Plays per hour, from midnight, in the server's time zone. */
    @SerializedName("listening_by_hour") val byHour: List<Int> = emptyList(),
    /** Plays per day of the week, from Monday. */
    @SerializedName("listening_by_weekday") val byWeekday: List<Int> = emptyList(),
    /** Start of the period: midnight for the server. */
    @SerializedName("from_ms") val fromMs: Long = 0
)

/** GET /api/v1/artists/image. The file is served under /api/v1/artists/images/. */
data class ArtistImageResponse(val imageFile: String? = null)

// ── Automatic ("smart") playlists ─────────────────────────────────────────────

/** Rules of an automatic playlist. A song must match all of them. */
data class SongFilters(
    /** Any of these, by the names of GET /db/genres. Empty = all. */
    val genres: List<String> = emptyList(),
    val yearFrom: Int? = null,
    val yearTo: Int? = null,
    /** 0 = any, else 2 per star. */
    val minRating: Int = 0,
    /** any, never, played. */
    val playedStatus: String = "any",
    val minPlayCount: Int = 0,
    val starred: Boolean = false,
    /** Part of the artist tag of the song, 200 characters at most. */
    val artistSearch: String = "",
    /** Libraries to look in. Empty = all. */
    val selectedVpaths: List<String> = emptyList(),
    /** Set by the web player: a random order on each opening, whatever the sort. */
    val freshPicks: Boolean = false
)

/** One item of GET /api/v1/smart-playlists. */
data class SmartPlaylist(
    /** 0 = not saved yet. */
    val id: Int = 0,
    val name: String = "",
    val filters: SongFilters = SongFilters(),
    /** artist, album, year_asc, year_desc, rating, play_count, last_played, random. */
    val sort: String = "artist",
    @SerializedName("limit_n") val limit: Int = 100
) {
    val effectiveSort: String get() = if (filters.freshPicks) "random" else sort
}

data class SmartPlaylistsResponse(val playlists: List<SmartPlaylist> = emptyList())

data class SmartPlaylistSaveRequest(val name: String, val filters: SongFilters, val sort: String, val limit: Int)

/** The id is only in the answer to a creation. */
data class SmartPlaylistSaved(val id: Int = 0)

/** Request body for POST /api/v1/smart-playlists/run, which lists songs without saving anything. */
data class SongFilterRequest(
    val filters: SongFilters,
    val sort: String = "artist",
    /** 1000 at most. */
    val limit: Int = 1000
)

data class SongFilterResponse(val songs: List<VelvetFileMetaWrapper> = emptyList())

data class SongCountRequest(val filters: SongFilters)

data class SongCountResponse(val count: Int = 0)

data class GenreCount(val genre: String = "", @SerializedName("cnt") val count: Int = 0)

data class GenresResponse(val genres: List<GenreCount> = emptyList())

data class GenreGroup(val name: String = "", val genres: List<GenreCount> = emptyList())

data class GenreGroupsResponse(val groups: List<GenreGroup>? = null)

// ── Auto-DJ: learned from skips ───────────────────────────────────────────────

/** What a learned entry is about. [apiName] is the server's name for it. */
enum class LearnedKind(val apiName: String) { SONG("song"), ARTIST("artist"), GENRE("genre") }

data class LearnedItem(
    /** The song's hash, or the artist / genre in lower case: what `forget` wants back. */
    val key: String = "",
    val label: String? = null,
    val skips: Int = 0,
    /** Songs only: skipped twice within 30 days, so Auto-DJ leaves it out for now. */
    val excluded: Boolean = false
)

/** GET /api/v1/autodj/learned: at most 50 entries of each kind, the most avoided first. */
data class LearnedSkipsResponse(
    val songs: List<LearnedItem> = emptyList(),
    val artists: List<LearnedItem> = emptyList(),
    val genres: List<LearnedItem> = emptyList()
)

data class ForgetLearnedRequest(val kind: String, val key: String)

// ── Home screen ────────────────────────────────────────────────────────────────

/** Body of the "latest songs" lists: recently added, recently played, most played. */
data class SongLimitRequest(val limit: Int)

/** GET /api/v1/history: what this user played, the latest first. */
data class HistoryResponse(val events: List<HistoryEvent> = emptyList())

data class HistoryEvent(
    @SerializedName("started_at") val startedAt: Long = 0,
    @SerializedName("played_ms") val playedMs: Long = 0,
    /** Played to its end. */
    val completed: Boolean = false,
    val filepath: String? = null
)

/** Body of POST /api/v1/db/songs-by-artists: 50 artists and 50 songs at most. */
data class SongsByArtistsRequest(val artists: List<String>, val limit: Int)

/** Songs played on one past day. [key]: yesterday, lastWeekSameDay, lastMonthSameDay, lastYearSameDay. */
data class HomeSummarySection(
    val key: String? = null,
    val songs: List<VelvetFileMetaWrapper> = emptyList()
)

/** GET /api/v1/db/home-summary. The server counts days in UTC. */
data class HomeSummaryResponse(
    val todayCount: Int = 0,
    val weekCount: Int = 0,
    /** Consecutive days with at least one play. */
    val streak: Int = 0,
    val sections: List<HomeSummarySection> = emptyList()
)
