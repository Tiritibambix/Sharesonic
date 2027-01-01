package com.tiritibambix.sharesonic.data.api

import com.tiritibambix.sharesonic.data.api.models.ForgetLearnedRequest
import com.tiritibambix.sharesonic.data.api.models.LearnedSkipsResponse
import com.tiritibambix.sharesonic.data.api.models.GenresResponse
import com.tiritibambix.sharesonic.data.api.models.SmartPlaylistSaveRequest
import com.tiritibambix.sharesonic.data.api.models.SmartPlaylistSaved
import com.tiritibambix.sharesonic.data.api.models.SmartPlaylistsResponse
import com.tiritibambix.sharesonic.data.api.models.SongCountRequest
import com.tiritibambix.sharesonic.data.api.models.SongCountResponse
import com.tiritibambix.sharesonic.data.api.models.SongFilterRequest
import com.tiritibambix.sharesonic.data.api.models.SongFilterResponse
import com.tiritibambix.sharesonic.data.api.models.StatsResponse
import com.tiritibambix.sharesonic.data.api.models.ArtistFolderSongsRequest
import com.tiritibambix.sharesonic.data.api.models.ArtistImageResponse
import com.tiritibambix.sharesonic.data.api.models.FileExplorerRequest
import com.tiritibambix.sharesonic.data.api.models.NativePlaylist
import com.tiritibambix.sharesonic.data.api.models.NativePlaylistAddSongRequest
import com.tiritibambix.sharesonic.data.api.models.NativePlaylistDeleteRequest
import com.tiritibambix.sharesonic.data.api.models.NativePlaylistNewRequest
import com.tiritibambix.sharesonic.data.api.models.NativePlaylistRemoveSongRequest
import com.tiritibambix.sharesonic.data.api.models.NativePlaylistRenameRequest
import com.tiritibambix.sharesonic.data.api.models.NativePlaylistEntry
import com.tiritibambix.sharesonic.data.api.models.NativePlaylistLoadRequest
import com.tiritibambix.sharesonic.data.api.models.NativePlaylistSaveRequest
import com.tiritibambix.sharesonic.data.api.models.FileExplorerResponse
import com.tiritibambix.sharesonic.data.api.models.VelvetArtResponse
import com.tiritibambix.sharesonic.data.api.models.VelvetFileMetaWrapper
import com.tiritibambix.sharesonic.data.api.models.MetadataRequest
import com.tiritibambix.sharesonic.data.api.models.LyricsResponse
import com.tiritibambix.sharesonic.data.api.models.WaveformResponse
import com.tiritibambix.sharesonic.data.api.models.RecursiveScanRequest
import com.tiritibambix.sharesonic.data.api.models.NativeSearchRequest
import com.tiritibambix.sharesonic.data.api.models.NativeSearchResponse
import com.tiritibambix.sharesonic.data.api.models.HistoryResponse
import com.tiritibambix.sharesonic.data.api.models.HomeSummaryResponse
import com.tiritibambix.sharesonic.data.api.models.PlayEventRequest
import com.tiritibambix.sharesonic.data.api.models.PlayPauseRequest
import com.tiritibambix.sharesonic.data.api.models.SongLimitRequest
import com.tiritibambix.sharesonic.data.api.models.SongsByArtistsRequest
import com.tiritibambix.sharesonic.data.api.models.PlayStartRequest
import com.tiritibambix.sharesonic.data.api.models.PlayStartResponse
import com.tiritibambix.sharesonic.data.api.models.ScrobbleFilepathRequest
import com.tiritibambix.sharesonic.data.api.models.SessionEndRequest
import com.tiritibambix.sharesonic.data.api.models.VelvetLoginRequest
import com.tiritibambix.sharesonic.data.api.models.VelvetPairStartResponse
import com.tiritibambix.sharesonic.data.api.models.VelvetPairStatusResponse
import com.tiritibambix.sharesonic.data.api.models.VelvetUserPrefsRequest
import com.tiritibambix.sharesonic.data.api.models.VelvetUserSettingsRequest
import com.tiritibambix.sharesonic.data.api.models.VelvetUserSettingsResponse
import com.tiritibambix.sharesonic.data.api.models.VelvetLoginResponse
import com.tiritibambix.sharesonic.data.api.models.VelvetRandomSongsRequest
import com.tiritibambix.sharesonic.data.api.models.VelvetRandomSongsResponse
import com.tiritibambix.sharesonic.data.api.models.VelvetRefreshResponse
import com.tiritibambix.sharesonic.data.api.models.VelvetShareListItem
import com.tiritibambix.sharesonic.data.api.models.VelvetShareRequest
import com.tiritibambix.sharesonic.data.api.models.VelvetShareResponse
import com.tiritibambix.sharesonic.data.api.models.SimilarArtistsResponse
import com.tiritibambix.sharesonic.data.api.models.SimilarStatusResponse
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Path
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Query

interface VelvetApiService {

    // ── Auth ──────────────────────────────────────────────────────────────────

    @POST("api/v1/auth/login")
    suspend fun login(@Body request: VelvetLoginRequest): VelvetLoginResponse

    /** Refresh the JWT — call on boot to get a token signed by the current server secret. */
    @GET("api/v1/auth/refresh")
    suspend fun refreshToken(@Header("x-access-token") token: String): VelvetRefreshResponse

    /** Start a cross-device pairing: this device shows the returned code. No auth. */
    @POST("api/v1/auth/pair/start")
    suspend fun pairStart(): VelvetPairStartResponse

    /** Poll until another signed-in device approves the code. No auth. */
    @GET("api/v1/auth/pair/status")
    suspend fun pairStatus(@Query("pairId") pairId: String): VelvetPairStatusResponse

    // ── Cross-device session ──────────────────────────────────────────────────

    /** The user's server-stored preferences and queue. */
    @GET("api/v1/user/settings")
    suspend fun getUserSettings(@Header("x-access-token") token: String): VelvetUserSettingsResponse

    /** Merged write — sending only `queue` leaves the web player's prefs alone. */
    @POST("api/v1/user/settings")
    suspend fun saveUserSettings(
        @Header("x-access-token") token: String,
        @Body request: VelvetUserSettingsRequest
    ): okhttp3.ResponseBody

    /** Merged write too: the preferences left out keep their value, and so does the queue. */
    @POST("api/v1/user/settings")
    suspend fun saveUserPrefs(
        @Header("x-access-token") token: String,
        @Body request: VelvetUserPrefsRequest
    ): okhttp3.ResponseBody

    // ── File explorer ─────────────────────────────────────────────────────────

    @POST("api/v1/file-explorer")
    suspend fun fileExplorer(
        @Header("x-access-token") token: String,
        @Body request: FileExplorerRequest
    ): FileExplorerResponse

    // ── Share ─────────────────────────────────────────────────────────────────

    /** Create a public share link. Returns { playlistId } → URL = <serverUrl>/shared/<playlistId> */
    @POST("api/v1/share")
    suspend fun share(
        @Header("x-access-token") token: String,
        @Body request: VelvetShareRequest
    ): VelvetShareResponse

    /** List all share links created by the authenticated user. */
    @GET("api/v1/share/list")
    suspend fun getShareList(@Header("x-access-token") token: String): List<VelvetShareListItem>

    /** Revoke (delete) a share link by its playlistId. */
    @DELETE("api/v1/share/{playlistId}")
    suspend fun deleteShare(
        @Header("x-access-token") token: String,
        @Path("playlistId") playlistId: String
    ): ResponseBody

    // ── Listening statistics ──────────────────────────────────────────────────

    /** [period]: weekly, monthly, yearly. [offset]: 0 = the current one, -1 = the one before… */
    @GET("api/v1/user/wrapped")
    suspend fun getStats(
        @Header("x-access-token") token: String,
        @Query("period") period: String,
        @Query("offset") offset: Int
    ): StatsResponse

    // ── Automatic playlists ───────────────────────────────────────────────────

    @GET("api/v1/smart-playlists")
    suspend fun getSmartPlaylists(@Header("x-access-token") token: String): SmartPlaylistsResponse

    /** 409 when the name is in use, like [updateSmartPlaylist]. */
    @POST("api/v1/smart-playlists")
    suspend fun createSmartPlaylist(
        @Header("x-access-token") token: String,
        @Body request: SmartPlaylistSaveRequest
    ): SmartPlaylistSaved

    @PUT("api/v1/smart-playlists/{id}")
    suspend fun updateSmartPlaylist(
        @Header("x-access-token") token: String,
        @Path("id") id: Int,
        @Body request: SmartPlaylistSaveRequest
    ): ResponseBody

    @DELETE("api/v1/smart-playlists/{id}")
    suspend fun deleteSmartPlaylist(
        @Header("x-access-token") token: String,
        @Path("id") id: Int
    ): ResponseBody

    @POST("api/v1/smart-playlists/count")
    suspend fun countSongs(
        @Header("x-access-token") token: String,
        @Body request: SongCountRequest
    ): SongCountResponse

    /** The same genres, in the groups the web player shows. */
    @GET("api/v1/db/genre-groups")
    suspend fun getGenreGroups(
        @Header("x-access-token") token: String
    ): com.tiritibambix.sharesonic.data.api.models.GenreGroupsResponse

    /** Genres of the library, the most frequent first. */
    @GET("api/v1/db/genres")
    suspend fun getGenres(@Header("x-access-token") token: String): GenresResponse

    /** Songs matching a filter. */
    @POST("api/v1/smart-playlists/run")
    suspend fun filterSongs(
        @Header("x-access-token") token: String,
        @Body request: SongFilterRequest
    ): SongFilterResponse

    // ── Auto-DJ: learned from skips ───────────────────────────────────────────

    /** What Auto-DJ learned from the user's early skips of its picks. */
    @GET("api/v1/autodj/learned")
    suspend fun getLearnedSkips(@Header("x-access-token") token: String): LearnedSkipsResponse

    /** Give one song, artist or genre a fresh start. */
    @POST("api/v1/autodj/learned/forget")
    suspend fun forgetLearnedSkip(
        @Header("x-access-token") token: String,
        @Body request: ForgetLearnedRequest
    ): ResponseBody

    /** Forget everything learned so far. */
    @POST("api/v1/autodj/learned/reset")
    suspend fun resetLearnedSkips(@Header("x-access-token") token: String): ResponseBody

    // ── Home screen ───────────────────────────────────────────────────────────

    /** Latest files added to the library, newest first, each with its `ts`. */
    @POST("api/v1/db/recent/added")
    suspend fun recentlyAdded(
        @Header("x-access-token") token: String,
        @Body request: SongLimitRequest
    ): List<VelvetFileMetaWrapper>

    /** Latest songs this user played, newest first. */
    @POST("api/v1/db/stats/recently-played")
    suspend fun recentlyPlayed(
        @Header("x-access-token") token: String,
        @Body request: SongLimitRequest
    ): List<VelvetFileMetaWrapper>

    /** Songs this user played the most. */
    @POST("api/v1/db/stats/most-played")
    suspend fun mostPlayed(
        @Header("x-access-token") token: String,
        @Body request: SongLimitRequest
    ): List<VelvetFileMetaWrapper>

    /** Everything this user played between two dates (Unix ms). */
    @GET("api/v1/history")
    suspend fun getHistory(
        @Header("x-access-token") token: String,
        @Query("fromMs") fromMs: Long,
        @Query("toMs") toMs: Long
    ): HistoryResponse

    /** Random songs of these artists (exact tags), two per artist at most. */
    @POST("api/v1/db/songs-by-artists")
    suspend fun songsByArtists(
        @Header("x-access-token") token: String,
        @Body request: SongsByArtistsRequest
    ): List<VelvetFileMetaWrapper>

    /** Listening counters and what was played yesterday / a week / a month / a year ago. */
    @GET("api/v1/db/home-summary")
    suspend fun homeSummary(@Header("x-access-token") token: String): HomeSummaryResponse

    // ── Random songs ──────────────────────────────────────────────────────────

    /**
     * Returns one random song per call. Pass the [VelvetRandomSongsRequest.ignoreList]
     * from the response back on subsequent calls to avoid repeats.
     */
    @POST("api/v1/db/random-songs")
    suspend fun randomSong(
        @Header("x-access-token") token: String,
        @Body request: VelvetRandomSongsRequest
    ): VelvetRandomSongsResponse

    // ── Ratings ───────────────────────────────────────────────────────────────

    /**
     * Rate a track — Velvet's native scale is 0–10 (half-star precision); the
     * Sharesonic UI shows 0–5 stars, so `rating = stars * 2`. Pass `null` to clear.
     *
     * Takes a raw [RequestBody] (built by [VelvetRepository.rateSong] with a Gson
     * instance that serializes nulls) rather than [VelvetRateSongRequest] directly —
     * the shared converter's Gson omits null fields by default, which would drop
     * `rating` entirely from a clear request instead of sending `"rating": null`.
     */
    @POST("api/v1/db/rate-song")
    suspend fun rateSong(
        @Header("x-access-token") token: String,
        @Body body: RequestBody
    ): ResponseBody

    /**
     * Server-side recursive scan: returns every audio filepath under [request].directory
     * as one flat array (e.g. "Music/Artist/Album/track.mp3"). One request instead of the
     * thousands of per-subfolder /file-explorer calls a client-side walk would make —
     * used to gather a whole folder for shuffle at any scale.
     */
    @POST("api/v1/file-explorer/recursive")
    suspend fun recursiveScan(
        @Header("x-access-token") token: String,
        @Body request: RecursiveScanRequest
    ): List<String>

    /**
     * Batch metadata lookup: given a list of filepaths, returns a map keyed by filepath,
     * each value the same [VelvetFileMetaWrapper] shape as pullMetadata=true file-explorer
     * entries. Lets a recursive scan's bare filepaths be resolved to full metadata in one call.
     */
    @POST("api/v1/db/metadata/batch")
    suspend fun metadataBatch(
        @Header("x-access-token") token: String,
        @Body filepaths: List<String>
    ): Map<String, VelvetFileMetaWrapper>

    /**
     * Full, fresh metadata for one track (bpm / musical-key / genres included,
     * unlike search-origin entries). Response = { filepath, metadata: {...}, rg }.
     */
    @POST("api/v1/db/metadata")
    suspend fun trackMetadata(
        @Header("x-access-token") token: String,
        @Body request: MetadataRequest
    ): VelvetFileMetaWrapper

    /**
     * Lyrics for a track. Server matches on artist+title (falling back to parsing
     * "Artist - Title" from a filename-title) and prefers the DB duration for the
     * given filepath. Returns parsed lines or { notFound: true }.
     */
    @GET("api/v1/lyrics")
    suspend fun getLyrics(
        @Header("x-access-token") token: String,
        @Query("artist") artist: String,
        @Query("title") title: String,
        @Query("filepath") filepath: String,
        @Query("duration") duration: Int
    ): LyricsResponse

    // ── Waveform ──────────────────────────────────────────────────────────────

    /** Loudness of a track over time. The server decodes the file the first time (slow), then caches. */
    @GET("api/v1/db/waveform")
    suspend fun getWaveform(
        @Header("x-access-token") token: String,
        @Query("filepath") filepath: String,
        @Query("prefetch") prefetch: Int? = null
    ): WaveformResponse

    // ── On-demand art ─────────────────────────────────────────────────────────

    /** Extract embedded album art from any audio file; returns the cache filename or null. */
    @GET("api/v1/files/art")
    suspend fun getArt(
        @Header("x-access-token") token: String,
        @Query("fp") filepath: String
    ): VelvetArtResponse

    /** Picture of an artist, by name or raw tag. Empty answer when the server has none (it may fetch one for later). */
    @GET("api/v1/artists/image")
    suspend fun getArtistImage(
        @Header("x-access-token") token: String,
        @Query("artist") artist: String
    ): ArtistImageResponse

    // ── Native search ─────────────────────────────────────────────────────────

    /**
     * Full-text search across songs (title), albums, and artists.
     * Uses FTS5 — returns songs with filepath IDs, same as file-explorer entries.
     */
    @POST("api/v1/db/search")
    suspend fun nativeSearch(
        @Header("x-access-token") token: String,
        @Body request: NativeSearchRequest
    ): NativeSearchResponse

    /**
     * Every song whose artist/album_artist tag exactly matches one of the
     * requested names — see [ArtistFolderSongsRequest]. Response is a bare
     * array (not wrapped in an object), same shape as pullMetadata=true
     * file-explorer entries and [VelvetRandomSongsResponse.songs].
     */
    @POST("api/v1/db/artist-folder-songs")
    suspend fun artistFolderSongs(
        @Header("x-access-token") token: String,
        @Body request: ArtistFolderSongsRequest
    ): List<VelvetFileMetaWrapper>

    // ── Native playlists ──────────────────────────────────────────────────────

    /** List all playlists for the authenticated user (metadata only — no song entries). */
    @GET("api/v1/playlist/getall")
    suspend fun getPlaylists(@Header("x-access-token") token: String): List<NativePlaylist>

    /**
     * Fetch the full song list for a single playlist.
     * Returns one entry per song with its database row ID (for remove-song) and filepath.
     */
    @POST("api/v1/playlist/load")
    suspend fun loadPlaylist(
        @Header("x-access-token") token: String,
        @Body request: NativePlaylistLoadRequest
    ): List<NativePlaylistEntry>

    /** Create a new empty playlist. Returns {} on success. */
    @POST("api/v1/playlist/new")
    suspend fun createPlaylist(
        @Header("x-access-token") token: String,
        @Body request: NativePlaylistNewRequest
    ): ResponseBody

    /** Delete a playlist by name. Returns {} on success. */
    @POST("api/v1/playlist/delete")
    suspend fun deletePlaylist(
        @Header("x-access-token") token: String,
        @Body request: NativePlaylistDeleteRequest
    ): ResponseBody

    /** Rename a playlist. Returns {} on success; 400 if new name already exists. */
    @POST("api/v1/playlist/rename")
    suspend fun renamePlaylist(
        @Header("x-access-token") token: String,
        @Body request: NativePlaylistRenameRequest
    ): ResponseBody

    /** Append a single song (by filepath) to an existing playlist. */
    @POST("api/v1/playlist/add-song")
    suspend fun addSongToPlaylist(
        @Header("x-access-token") token: String,
        @Body request: NativePlaylistAddSongRequest
    ): ResponseBody

    /**
     * Remove a single song from a playlist by its database entry ID.
     * The entry ID comes from [NativePlaylistSong.id] in the getall response.
     */
    @POST("api/v1/playlist/remove-song")
    suspend fun removeSongFromPlaylist(
        @Header("x-access-token") token: String,
        @Body request: NativePlaylistRemoveSongRequest
    ): ResponseBody

    /** Overwrite a playlist's entire track list (for reorder / bulk-replace). */
    @POST("api/v1/playlist/save")
    suspend fun savePlaylist(
        @Header("x-access-token") token: String,
        @Body request: NativePlaylistSaveRequest
    ): ResponseBody

    // ── Similar artists ───────────────────────────────────────────────────────

    /**
     * Fetch similar artists from the source the Velvet admin selected (ListenBrainz,
     * TIDAL, Last.fm or Off — the path keeps "lastfm" for compatibility).
     * Used by Auto-DJ to prefer tracks from artists similar to the currently playing one.
     */
    @GET("api/v1/lastfm/similar-artists")
    suspend fun getSimilarArtists(
        @Header("x-access-token") token: String,
        @Query("artist") artist: String
    ): SimilarArtistsResponse

    /** Whether the server's similar-artists source can answer (`similarArtists` flag). */
    @GET("api/v1/lastfm/status")
    suspend fun getSimilarStatus(
        @Header("x-access-token") token: String
    ): SimilarStatusResponse

    // ── Scrobble ──────────────────────────────────────────────────────────────

    /** Scrobble a track to Last.fm (after 50% played). */
    @POST("api/v1/lastfm/scrobble-by-filepath")
    suspend fun lastfmScrobble(
        @Header("x-access-token") token: String,
        @Body request: ScrobbleFilepathRequest
    ): ResponseBody

    /** Send a "now playing" ping to ListenBrainz (on track start). */
    @POST("api/v1/listenbrainz/playing-now")
    suspend fun listenBrainzNowPlaying(
        @Header("x-access-token") token: String,
        @Body request: ScrobbleFilepathRequest
    ): ResponseBody

    /** Scrobble a track to ListenBrainz (after 50% played). */
    @POST("api/v1/listenbrainz/scrobble-by-filepath")
    suspend fun listenBrainzScrobble(
        @Header("x-access-token") token: String,
        @Body request: ScrobbleFilepathRequest
    ): ResponseBody

    // ── Play statistics (Wrapped) ─────────────────────────────────────────────

    /** Open a play event; answers its `eventId`. Same call as the web player's. */
    @POST("api/v1/wrapped/play-start")
    suspend fun playStart(
        @Header("x-access-token") token: String,
        @Body request: PlayStartRequest
    ): PlayStartResponse

    /** The track played to its natural end. */
    @POST("api/v1/wrapped/play-end")
    suspend fun playEnd(
        @Header("x-access-token") token: String,
        @Body request: PlayEventRequest
    ): ResponseBody

    /** The track was interrupted by the user — what Auto-DJ skip learning feeds on. */
    @POST("api/v1/wrapped/play-skip")
    suspend fun playSkip(
        @Header("x-access-token") token: String,
        @Body request: PlayEventRequest
    ): ResponseBody

    /** Explicit stop / app closed: no skip and no completion flag. */
    @POST("api/v1/wrapped/play-stop")
    suspend fun playStop(
        @Header("x-access-token") token: String,
        @Body request: PlayEventRequest
    ): ResponseBody

    /** The user paused (raises the event's pause counter). */
    @POST("api/v1/wrapped/pause")
    suspend fun playPause(
        @Header("x-access-token") token: String,
        @Body request: PlayPauseRequest
    ): ResponseBody

    /** Close the listening session. */
    @POST("api/v1/wrapped/session-end")
    suspend fun sessionEnd(
        @Header("x-access-token") token: String,
        @Body request: SessionEndRequest
    ): ResponseBody

    /** Raise the play count / last-played of a song (independent of scrobbling). */
    @POST("api/v1/db/stats/log-play")
    suspend fun logPlay(
        @Header("x-access-token") token: String,
        @Body request: ScrobbleFilepathRequest
    ): ResponseBody
}
