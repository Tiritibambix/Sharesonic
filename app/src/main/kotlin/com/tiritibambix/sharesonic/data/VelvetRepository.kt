package com.tiritibambix.sharesonic.data

import android.util.Log
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.tiritibambix.sharesonic.data.api.VelvetApiService
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.HttpException
import java.time.Instant
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException
import com.tiritibambix.sharesonic.data.api.models.ArtistFolderSongsRequest
import com.tiritibambix.sharesonic.data.api.models.EntryDto
import com.tiritibambix.sharesonic.data.api.models.FileExplorerRequest
import com.tiritibambix.sharesonic.data.api.models.FileExplorerResponse
import com.tiritibambix.sharesonic.data.api.models.VelvetFile
import com.tiritibambix.sharesonic.data.api.models.VelvetFileMetaWrapper
import com.tiritibambix.sharesonic.data.api.models.VelvetInnerMetadata
import com.tiritibambix.sharesonic.data.api.models.HistoryEvent
import com.tiritibambix.sharesonic.data.api.models.HomeSummaryResponse
import com.tiritibambix.sharesonic.data.api.models.ForgetLearnedRequest
import com.tiritibambix.sharesonic.data.api.models.LearnedKind
import com.tiritibambix.sharesonic.data.api.models.LearnedSkipsResponse
import com.tiritibambix.sharesonic.data.api.models.GenreCount
import com.tiritibambix.sharesonic.data.api.models.SmartPlaylist
import com.tiritibambix.sharesonic.data.api.models.SmartPlaylistSaveRequest
import com.tiritibambix.sharesonic.data.api.models.SongCountRequest
import com.tiritibambix.sharesonic.data.api.models.SongFilterRequest
import com.tiritibambix.sharesonic.data.api.models.SongFilters
import com.tiritibambix.sharesonic.data.api.models.StatsResponse
import com.tiritibambix.sharesonic.data.api.models.MetadataRequest
import com.tiritibambix.sharesonic.data.api.models.VelvetLoginRequest
import com.tiritibambix.sharesonic.data.api.models.NativePlaylist
import com.tiritibambix.sharesonic.data.api.models.NativePlaylistAddSongRequest
import com.tiritibambix.sharesonic.data.api.models.NativePlaylistDeleteRequest
import com.tiritibambix.sharesonic.data.api.models.NativePlaylistEntry
import com.tiritibambix.sharesonic.data.api.models.NativePlaylistLoadRequest
import com.tiritibambix.sharesonic.data.api.models.NativePlaylistNewRequest
import com.tiritibambix.sharesonic.data.api.models.NativePlaylistRemoveSongRequest
import com.tiritibambix.sharesonic.data.api.models.NativePlaylistRenameRequest
import com.tiritibambix.sharesonic.data.api.models.NativePlaylistSaveRequest
import com.tiritibambix.sharesonic.data.api.models.SimilarArtistsResponse
import com.tiritibambix.sharesonic.data.api.models.VelvetRandomSongsRequest
import com.tiritibambix.sharesonic.data.api.models.VelvetRateSongRequest
import com.tiritibambix.sharesonic.data.api.models.VelvetShareListItem
import com.tiritibambix.sharesonic.data.api.models.VelvetSavedQueue
import com.tiritibambix.sharesonic.data.api.models.VelvetShareRequest
import com.tiritibambix.sharesonic.data.api.models.VelvetUserPrefsRequest
import com.tiritibambix.sharesonic.data.api.models.VelvetUserSettingsRequest
import com.tiritibambix.sharesonic.data.api.models.NativeSearchRequest
import com.tiritibambix.sharesonic.data.api.models.RecursiveScanRequest
import com.tiritibambix.sharesonic.data.api.models.PlayEventRequest
import com.tiritibambix.sharesonic.data.api.models.PlayPauseRequest
import com.tiritibambix.sharesonic.data.api.models.PlayStartRequest
import com.tiritibambix.sharesonic.data.api.models.PlayStartResponse
import com.tiritibambix.sharesonic.data.api.models.ScrobbleFilepathRequest
import com.tiritibambix.sharesonic.data.api.models.SessionEndRequest
import com.tiritibambix.sharesonic.data.api.models.SearchResult3
import com.tiritibambix.sharesonic.data.api.models.SongLimitRequest
import com.tiritibambix.sharesonic.data.api.models.SongsByArtistsRequest
import com.tiritibambix.sharesonic.data.api.models.TopLevelDir

/** Outcome of one cross-device pairing poll. */
sealed interface PairPoll {
    /** Nobody has approved the code yet — keep polling. */
    data object Pending : PairPoll
    /** The five-minute window closed; start a new pairing to get a fresh code. */
    data object Expired : PairPoll
    /** Approved. The server hands the session over once and forgets the pairing. */
    data class Approved(val token: String, val vpaths: List<String>, val username: String) : PairPoll
}

/**
 * An album folder that received new files, for the Home screen.
 * [path] opens it in the folder browser.
 */
data class RecentAlbum(
    val path: String,
    val name: String,
    /** Null when the new songs credit several artists (see [variousArtists]) or none. */
    val artist: String?,
    val variousArtists: Boolean,
    val coverArt: String?,
    /** A song of the album, to look a cover up from when [coverArt] is missing. */
    val sampleSong: String,
    val newSongs: Int,
)

/** A song with how often, and when last, this user played it. */
data class PlayedSong(val song: EntryDto, val plays: Int, val lastPlayedMs: Long)

/** What this user played on an earlier day (see [VelvetRepository.homeSummary]). */
data class HomeDay(val key: String, val songs: List<EntryDto>)

data class HomeSummary(
    val todayCount: Int,
    val weekCount: Int,
    val streak: Int,
    val days: List<HomeDay>,
)

/**
 * Picture of an artist: a [file] of the server's artist pictures, or when it has none the
 * album art of one of their songs ([isCover]).
 */
data class ArtistPicture(val file: String, val isCover: Boolean)

/** Lyrics of a track. [synced]: every line has its time. */
data class SongLyrics(val synced: Boolean, val lines: List<LyricsLine>)

data class LyricsLine(val timeMs: Long?, val text: String)

class VelvetRepository(private val api: VelvetApiService) {

    companion object {
        private const val TAG = "VelvetRepository"

        /** HTTP status Velvet answers when a playlist name is already in use. */
        const val NAME_TAKEN = 400

        /** The same for an automatic playlist. */
        const val SMART_NAME_TAKEN = 409

        /** Max tracks materialized for a folder shuffle (see [collectSongsFast]). Bigger
         *  folders are randomly sampled down to this — a 100k-track queue is infeasible. */
        private const val SHUFFLE_MAX = 5000

        /** Filepaths per /db/metadata/batch request, to bound each payload. */
        private const val METADATA_CHUNK = 2000

        /** Folders looked into for the cover of a folder (see [folderArt]). */
        private const val FOLDER_ART_LOOKUPS = 5

        /** Sub-folder of one disc of a set ("/CD1", "/Disc 2"), dropped to get the album folder. */
        private val DISC_FOLDER = Regex("/(CD|Disc|Disk|Side)\\s*\\d+\\s*$", RegexOption.IGNORE_CASE)
    }

    /** Used only by [rateSong] — see the comment there for why null serialization is needed. */
    private val rateSongGson = GsonBuilder().serializeNulls().create()

    /**
     * Authenticate and return both the JWT token and the server's vpaths.
     * Used by [com.tiritibambix.sharesonic.ui.settings.SettingsViewModel.testConnection]
     * to persist vpaths for Auto-DJ source-folder selection.
     */
    suspend fun loginFull(username: String, password: String): Result<Pair<String, List<String>>> {
        return try {
            val resp = api.login(VelvetLoginRequest(username, password))
            val token = resp.token
            if (!token.isNullOrEmpty()) Result.Success(Pair(token, resp.vpaths))
            else Result.Error(resp.err ?: "Login failed")
        } catch (e: Exception) {
            Result.Error(friendlyNetworkErrorMessage(e))
        }
    }

    /**
     * Start a cross-device pairing. Returns the code to show and the id to poll
     * with. Codes are single-use and expire after five minutes.
     */
    suspend fun pairStart(): Result<Pair<String, String>> {
        return try {
            val resp = api.pairStart()
            val id = resp.pairId
            val code = resp.code
            if (!id.isNullOrEmpty() && !code.isNullOrEmpty()) Result.Success(Pair(id, code))
            else Result.Error("Pairing is not available on this server")
        } catch (e: Exception) {
            Result.Error(friendlyNetworkErrorMessage(e))
        }
    }

    /**
     * Poll a pairing. [PairPoll.Approved] arrives exactly once — the server
     * consumes the pairing when it answers, so the caller must persist the
     * session it carries.
     */
    suspend fun pairStatus(pairId: String): Result<PairPoll> {
        return try {
            val resp = api.pairStatus(pairId)
            when (resp.status) {
                "approved" -> {
                    val token = resp.token
                    if (token.isNullOrEmpty()) Result.Error("Pairing returned no session")
                    else Result.Success(PairPoll.Approved(token, resp.vpaths, resp.username.orEmpty()))
                }
                "expired" -> Result.Success(PairPoll.Expired)
                else -> Result.Success(PairPoll.Pending)
            }
        } catch (e: Exception) {
            Result.Error(friendlyNetworkErrorMessage(e))
        }
    }

    // ── Cross-device session ──────────────────────────────────────────────────

    /**
     * The queue this user last saved from any device, or null when there is
     * none. Failures are reported as null: a handoff is a convenience and must
     * never block startup.
     */
    suspend fun getRemoteQueue(token: String): VelvetSavedQueue? =
        try {
            api.getUserSettings(token).queue?.takeIf { it.queue.isNotEmpty() }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("VelvetRepository", "Could not read the remote queue", e)
            null
        }

    /**
     * Publish the current queue so another device can pick it up. Only `queue` is
     * sent, so the web player's own preferences are left untouched.
     */
    suspend fun saveRemoteQueue(token: String, queue: VelvetSavedQueue) {
        try {
            api.saveUserSettings(token, VelvetUserSettingsRequest(queue)).close()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("VelvetRepository", "Could not publish the queue", e)
        }
    }

    /** The preferences this user has on the server, mostly the web player's. */
    suspend fun getUserPrefs(token: String): Result<JsonObject> = loggedCall("user/settings") {
        api.getUserSettings(token).prefs ?: JsonObject()
    }

    /** Change some of them; the others keep their value. */
    suspend fun saveUserPrefs(token: String, prefs: Map<String, String>): Result<Unit> =
        loggedCall("user/settings (prefs)") {
            api.saveUserPrefs(token, VelvetUserPrefsRequest(prefs)).close()
        }

    /**
     * Turn filepaths into full entries (title, artist, album, art, BPM…) with one
     * batched metadata call, so a queue picked up from another device shows the
     * same detail as one built in the app. Unknown files stay playable.
     */
    suspend fun entriesForFilepaths(token: String, filepaths: List<String>): List<EntryDto> {
        if (filepaths.isEmpty()) return emptyList()
        val meta = HashMap<String, VelvetFileMetaWrapper>(filepaths.size)
        for (chunk in filepaths.chunked(METADATA_CHUNK)) {
            val part: Map<String, VelvetFileMetaWrapper> = try {
                api.metadataBatch(token, chunk)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyMap()
            }
            meta.putAll(part)
        }
        return filepaths.map { fp ->
            meta[fp]?.let { fileMetaWrapperToEntryDto(it) }
                ?: EntryDto(id = fp, title = fp.substringAfterLast('/'), isDir = false, path = fp)
        }
    }

    /**
     * Browse a directory.
     *
     * @param token          JWT bearer token
     * @param path           Velvet directory path; empty string for root
     * @param pullMetadata   when true, file entries include filepath + audio tags
     */
    suspend fun fileExplorer(
        token: String,
        path: String,
        pullMetadata: Boolean = false
    ): Result<FileExplorerResponse> {
        return try {
            val resp = api.fileExplorer(
                token,
                FileExplorerRequest(directory = path, sort = true, pullMetadata = pullMetadata)
            )
            Result.Success(resp)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e // never swallow cancellation — structured concurrency depends on it
        } catch (e: Exception) {
            Result.Error(e.message ?: "Network error")
        }
    }

    /**
     * Map a FileExplorerResponse to a list of EntryDto for the browser UI.
     *
     * Directory entry.id = Velvet path      (for navigation)
     * File entry.id      = Velvet filepath  (for native /media/<filepath>?token= streaming)
     *
     * Only audio files with a known filepath (pullMetadata=true) are included.
     */
    fun toEntries(response: FileExplorerResponse, currentPath: String): List<EntryDto> {
        val dirs: List<EntryDto> = response.directories.map { dir ->
            val dirPath: String = dir.path
                ?: if (currentPath.isEmpty()) "/${dir.name}" else "$currentPath/${dir.name}"
            EntryDto(id = dirPath, title = dir.name, isDir = true, path = dirPath)
        }

        val files: List<EntryDto> = response.files
            .filter { it.isAudio }
            .mapNotNull { file: VelvetFile -> fileToEntryDto(file) }

        return dirs + files
    }

    /**
     * Recursively collect all playable tracks under [path] for shuffle.
     * Uses pullMetadata=true so every file has a filepath for native streaming.
     */
    suspend fun collectSongs(token: String, path: String): List<EntryDto> {
        val result = fileExplorer(token, path, pullMetadata = true)
        if (result !is Result.Success) return emptyList()

        val resp: FileExplorerResponse = result.data
        val files: List<EntryDto> = resp.files
            .filter { it.isAudio }
            .mapNotNull { file: VelvetFile -> fileToEntryDto(file) }

        val nested: List<EntryDto> = resp.directories.flatMap { dir ->
            val dirPath: String = dir.path
                ?: if (path.isEmpty()) "/${dir.name}" else "$path/${dir.name}"
            collectSongs(token, dirPath)
        }

        return files + nested
    }

    /**
     * Playable tracks under [path] for shuffle, gathered with server-side requests instead
     * of [collectSongs]' recursive per-subfolder client walk — so it scales to very large
     * folders (tens of thousands of files) that would otherwise hang the client:
     *
     *  1. `/api/v1/file-explorer/recursive` → every filepath in the subtree (one request),
     *  2. `/api/v1/db/metadata/batch`       → their metadata (chunked into a few requests).
     *
     * A folder can hold 100k+ files (e.g. a whole-genre library); materializing that many
     * queue entries + their metadata is infeasible on-device, so the result is capped at
     * [SHUFFLE_MAX]. For shuffle (default) it's sampled randomly across the *whole* folder
     * (shuffle filepaths, then take the cap). With [ordered] = true ("play all") the
     * filepaths are sorted and the cap taken as a prefix instead — the recursive endpoint
     * has no sort field, so this is what makes the order deterministic. Folders under the
     * cap are returned in full. Unindexed files fall back to a minimal EntryDto (filepath
     * only) so they stay playable.
     *
     * Build the repo with [com.tiritibambix.sharesonic.data.api.VelvetClient.buildLongTimeout]
     * when calling this — the server-side recursive walk can exceed the normal read timeout.
     */
    suspend fun collectSongsFast(token: String, path: String, ordered: Boolean = false): List<EntryDto> {
        val filepaths = try {
            api.recursiveScan(token, RecursiveScanRequest(path))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return emptyList()
        }
        if (filepaths.isEmpty()) return emptyList()

        val selected = when {
            ordered -> filepaths.sorted().take(SHUFFLE_MAX)
            filepaths.size > SHUFFLE_MAX -> filepaths.shuffled().take(SHUFFLE_MAX)
            else -> filepaths
        }

        val meta = HashMap<String, VelvetFileMetaWrapper>(selected.size)
        for (chunk in selected.chunked(METADATA_CHUNK)) {
            val part: Map<String, VelvetFileMetaWrapper> = try {
                api.metadataBatch(token, chunk)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyMap()
            }
            meta.putAll(part)
        }

        return selected.map { fp ->
            meta[fp]?.let { fileMetaWrapperToEntryDto(it) }
                ?: EntryDto(id = fp, title = fp.substringAfterLast('/'), isDir = false, path = fp)
        }
    }

    /**
     * Cover art for a "leaf" folder — i.e. one containing only audio files, no
     * subdirectories. Used by the browser to show album art instead of a generic
     * folder icon for album-like folders.
     *
     * Returns the album-art cache filename of the first track that has one, or
     * null if [path] has subdirectories, has no files, or none of its files carry
     * embedded art.
     */
    suspend fun leafFolderArt(token: String, path: String): String? {
        val result = fileExplorer(token, path, pullMetadata = true)
        if (result !is Result.Success) return null

        val resp = result.data
        if (resp.directories.isNotEmpty()) return null

        return resp.files.firstNotNullOfOrNull { it.metadata?.metadata?.albumArt }
    }

    /**
     * Create a public share link for a single track.
     *
     * @param token      JWT bearer token
     * @param filepath   Full Velvet filepath (e.g. "library/Artist/Album/track.mp3")
     * @param expiryDays Number of days until the link expires; null/omit → permanent link
     *                   (mirrors the "days until expiration" field in Velvet's share UI)
     * @return the playlistId — caller builds URL as <serverUrl>/shared/<playlistId>
     */
    suspend fun share(token: String, filepath: String, expiryDays: Int? = null): Result<String> =
        shareFilepaths(token, listOf(filepath), expiryDays)

    /**
     * Create a public share link for all audio tracks under [path].
     * Recursively collects every track and creates a single shared playlist.
     *
     * @param token      JWT bearer token
     * @param path       Velvet directory path (e.g. "/library/Artist")
     * @param expiryDays Number of days until the link expires; null/omit → permanent link
     * @return the playlistId — caller builds URL as <serverUrl>/shared/<playlistId>
     */
    suspend fun shareFolder(token: String, path: String, expiryDays: Int? = null): Result<String> {
        val songs = collectSongs(token, path)
        if (songs.isEmpty()) return Result.Error("No audio files found in folder")
        return shareFilepaths(token, songs.map { it.id }, expiryDays)
    }

    /**
     * Create a public share link for an explicit list of filepaths — used to share
     * the current playback queue as a single shared playlist (mirrors Velvet
     * Velvet's "share queue" behaviour). Pass only native filepath IDs; Subsonic
     * numeric-ID songs aren't shareable through this endpoint (filter them out first).
     *
     * @return the playlistId — caller builds URL as <serverUrl>/shared/<playlistId>
     */
    suspend fun shareQueue(token: String, filepaths: List<String>, expiryDays: Int? = null): Result<String> {
        if (filepaths.isEmpty()) return Result.Error("Queue is empty")
        return shareFilepaths(token, filepaths, expiryDays)
    }

    /**
     * Create a public share link for a saved playlist. Fetches the playlist's
     * entries via [loadPlaylist] and reuses the same share endpoint as
     * [shareFolder] / [shareQueue] — a single native share request with the
     * playlist's filepaths.
     */
    suspend fun sharePlaylist(token: String, playlistName: String, expiryDays: Int? = null): Result<String> {
        val entries = when (val r = loadPlaylist(token, playlistName)) {
            is Result.Success -> r.data
            is Result.Error   -> return Result.Error(r.message)
        }
        val filepaths = entries.map { it.filepath }.filter { it.isNotBlank() }
        if (filepaths.isEmpty()) return Result.Error("Playlist is empty")
        return shareFilepaths(token, filepaths, expiryDays)
    }

    private suspend fun shareFilepaths(
        token: String,
        filepaths: List<String>,
        expiryDays: Int? = null
    ): Result<String> {
        return try {
            // Velvet interprets `time` as a number of days (expiresIn: '${time}d')
            val resp = api.share(token, VelvetShareRequest(playlist = filepaths, time = expiryDays))
            val shareId = resp.playlistId
            if (!shareId.isNullOrBlank()) Result.Success(shareId)
            else Result.Error("Share failed: no shareId returned")
        } catch (e: HttpException) {
            // Extract the server error body so the user sees the actual Velvet error message
            // (e.g. {"error":"Server Error"}) rather than the generic HTTP status line.
            val body = try { e.response()?.errorBody()?.string()?.take(300) } catch (_: Exception) { null }
            val detail = if (!body.isNullOrBlank()) " — $body" else ""
            Log.e(TAG, "share HTTP ${e.code()}$detail")
            Result.Error("HTTP ${e.code()}$detail")
        } catch (e: Exception) {
            Result.Error(e.message ?: "Network error")
        }
    }

    // ── Native search ─────────────────────────────────────────────────────────

    /**
     * Full-text search using the native Velvet API (JWT auth — no Subsonic password needed).
     * Maps results to [SearchResult3] so the SearchScreen can consume them unchanged.
     *
     * `noFolders = false`: with the default `true`, Velvet omits real folder
     * paths from `albums` results (filepath comes back as the JSON boolean
     * `false`, coerced by Gson to the string `"false"`), which made the Albums
     * section of search results always empty AND made it impossible to derive
     * a folder path for an artist-only query. Passing `false` makes Velvet
     * include real album filepaths.
     *
     * Songs come back with filepath IDs → stream and share via native endpoints.
     * Artists have no folder path of their own in the native search response
     * (`NativeSearchArtist` only carries a `name`) — `id = name` is kept as a
     * stable row identifier. SearchScreen derives a navigable folder path (if
     * any) from the song/album results in this same response when an artist
     * row is tapped; if none can be derived, the tap is a no-op rather than
     * sending an invalid `directory` to file-explorer (which used to 500).
     */
    suspend fun search(token: String, query: String): Result<SearchResult3> {
        return try {
            val resp = api.nativeSearch(token, NativeSearchRequest(search = query, noFolders = false))

            val songs = resp.title.mapNotNull { item ->
                val fp = item.filepath?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                // name is "Artist - Title"; split on first " - " if present
                val name     = item.name.orEmpty()
                val dashIdx  = name.indexOf(" - ")
                val title    = if (dashIdx >= 0) name.substring(dashIdx + 3) else name
                val artist   = if (dashIdx >= 0) name.substring(0, dashIdx).takeIf { it.isNotBlank() } else null
                EntryDto(
                    id       = fp,
                    title    = title.takeIf { it.isNotBlank() } ?: fp.substringAfterLast('/').substringBeforeLast('.'),
                    artist   = artist,
                    coverArt = item.albumArtFile,
                    duration = item.duration?.toInt(),
                    isDir    = false,
                    path     = fp
                )
            }
            // Filename-only matches, folded into the tracks like the Velvet webapp
            // does (de-duplicated against the tag-title hits above).
            val seen = songs.mapTo(HashSet()) { it.id }
            val fileSongs = resp.files.mapNotNull { item ->
                val fp = item.filepath?.takeIf { it.isNotBlank() && seen.add(it) } ?: return@mapNotNull null
                EntryDto(
                    id       = fp,
                    title    = fp.substringAfterLast('/').substringBeforeLast('.'),
                    coverArt = item.albumArtFile,
                    duration = item.duration?.toInt(),
                    isDir    = false,
                    path     = fp
                )
            }

            val albums = resp.albums.mapNotNull { item ->
                // With noFolders=false Velvet should send a real folder filepath for
                // albums, but keep the defensive guard: if it ever sends the JSON
                // boolean `false` (Gson-coerced to the string "false"), that's
                // non-blank but not a valid path. A real Velvet filepath always
                // contains at least one '/' (e.g. "library/Artist/Album").
                val fp = item.filepath?.takeIf { it.isNotBlank() && it.contains('/') }
                    ?: return@mapNotNull null
                EntryDto(
                    id       = fp,
                    title    = item.name?.takeIf { it.isNotBlank() } ?: fp.substringAfterLast('/'),
                    coverArt = item.albumArtFile,
                    isDir    = true,
                    path     = fp
                )
            }

            val artists = resp.artists.mapNotNull { a ->
                val n = a.name?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                TopLevelDir(id = n, name = n, variants = a.variants.orEmpty())
            }

            // Real folders matched by name — the precise, server-provided way to
            // reach an artist/album folder (browsePath is a valid file-explorer
            // directory), no client-side path guessing needed.
            val folders = resp.folders.mapNotNull { f ->
                val bp = f.browsePath?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                EntryDto(
                    id    = bp,
                    title = f.folderName?.takeIf { it.isNotBlank() } ?: bp.trimEnd('/').substringAfterLast('/'),
                    isDir = true,
                    path  = bp
                )
            }

            Result.Success(SearchResult3(song = songs + fileSongs, album = albums, artist = artists, folder = folders))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e // never swallow cancellation — structured concurrency depends on it
        } catch (e: Exception) {
            Result.Error(e.message ?: "Network error")
        }
    }

    /**
     * Every song whose artist/album_artist tag exactly matches one of [artistNames] —
     * pass a search-result artist's normalized name PLUS all of its raw tag
     * [com.tiritibambix.sharesonic.data.api.models.NativeSearchArtist.variants], since
     * the server match is exact-string against the raw tag, not the normalized name.
     *
     * Used to resolve an artist tapped in search to its real on-disk folder: every
     * returned entry's [EntryDto.path] is a server-verified filepath, so the caller
     * can derive a real containing folder without any client-side path guessing.
     */
    suspend fun artistFolderSongs(token: String, artistNames: List<String>): Result<List<EntryDto>> {
        return try {
            val rows = api.artistFolderSongs(token, ArtistFolderSongsRequest(artists = artistNames))
            Result.Success(rows.mapNotNull { fileMetaWrapperToEntryDto(it) })
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.Error(e.message ?: "Network error")
        }
    }

    /**
     * Lyrics of a track, with no lines when the server has none (`notFound`). The
     * server has already parsed the LRC timing into each line. In timed lyrics an empty
     * line is an instrumental break: it is kept as a note, so that the line sung before
     * it doesn't stay lit.
     */
    suspend fun getLyrics(
        token: String,
        artist: String,
        title: String,
        filepath: String,
        durationSeconds: Int
    ): Result<SongLyrics> {
        return try {
            val resp = api.getLyrics(token, artist, title, filepath, durationSeconds)
            val lines = resp.lines.orEmpty()
            val words = lines.filter { !it.text.isNullOrBlank() }
            val synced = resp.synced == true && words.isNotEmpty() && words.all { it.time != null }
            Result.Success(
                SongLyrics(
                    synced = synced,
                    lines = (if (synced) lines.filter { it.time != null } else words).map {
                        LyricsLine(
                            timeMs = it.time?.let { s -> (s * 1000).toLong() },
                            text = it.text?.takeIf { t -> t.isNotBlank() } ?: "♪",
                        )
                    },
                )
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.Error(e.message ?: "Network error")
        }
    }

    /** Loudness of a track over time: 600 levels, 0-255. [prefetch]: behind other requests. */
    suspend fun getWaveform(token: String, filepath: String, prefetch: Boolean): Result<List<Int>> =
        loggedCall("waveform") {
            api.getWaveform(token, filepath, if (prefetch) 1 else null).waveform.orEmpty()
        }

    /**
     * Fresh, full metadata for a single track (bpm / musical-key / genres included)
     * via POST /api/v1/db/metadata. Used to populate the Now Playing info dialog
     * regardless of how the current song was queued — search-origin entries, for
     * instance, carry no bpm/key. Returns the inner metadata, or null on failure.
     */
    suspend fun getTrackMetadata(token: String, filepath: String): Result<VelvetInnerMetadata?> {
        return try {
            Result.Success(api.trackMetadata(token, MetadataRequest(filepath)).metadata)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.Error(e.message ?: "Network error")
        }
    }

    // ── Native playlists ──────────────────────────────────────────────────────

    /** List all playlists for the authenticated user (metadata only — no song entries). */
    suspend fun getPlaylists(token: String): Result<List<NativePlaylist>> = try {
        Result.Success(api.getPlaylists(token))
    } catch (e: Exception) { Result.Error(e.message ?: "Network error") }

    /**
     * Fetch the full song list for [name].
     * Each entry contains the database row ID (for remove-song) and the filepath (for streaming).
     */
    suspend fun loadPlaylist(token: String, name: String): Result<List<NativePlaylistEntry>> = try {
        Result.Success(api.loadPlaylist(token, NativePlaylistLoadRequest(name)))
    } catch (e: Exception) { Result.Error(e.message ?: "Network error") }

    /** The song of a playlist entry, with everything the server knows about it. */
    fun songOf(entry: NativePlaylistEntry): EntryDto =
        fileMetaWrapperToEntryDto(VelvetFileMetaWrapper(entry.filepath, entry.metadata))
            ?: EntryDto(id = entry.filepath)

    /** A failed call, with its HTTP status. A cancelled one (screen closed) is not a failure to report. */
    private fun callError(e: Exception): Result.Error {
        if (e is CancellationException) throw e
        return Result.Error(friendlyNetworkErrorMessage(e), (e as? HttpException)?.code())
    }

    /** Create a new empty playlist. Fails with code [NAME_TAKEN] if the name is in use. */
    suspend fun createPlaylist(token: String, title: String): Result<Unit> = try {
        api.createPlaylist(token, NativePlaylistNewRequest(title))
        Result.Success(Unit)
    } catch (e: Exception) { callError(e) }

    /**
     * Create playlist [name] and put one song in it. If the name is already in use, the
     * song goes into that existing playlist.
     */
    suspend fun createPlaylistAndAddSong(token: String, name: String, filepath: String): Result<Unit> {
        val created = createPlaylist(token, name)
        if (created is Result.Error && created.code != NAME_TAKEN) return created
        return addSongToPlaylist(token, filepath, name)
    }

    /**
     * Create a new playlist [name] and set its songs to [filepaths] in a single
     * bulk save — used by "Save queue as playlist". Far cheaper than N add-song
     * calls. The empty create first refuses a name already in use ([NAME_TAKEN]),
     * which `save` alone would silently overwrite.
     */
    suspend fun createPlaylistWithSongs(token: String, name: String, filepaths: List<String>): Result<Unit> {
        val created = createPlaylist(token, name)
        if (created is Result.Error) return created
        return try {
            api.savePlaylist(token, NativePlaylistSaveRequest(title = name, songs = filepaths))
            Result.Success(Unit)
        } catch (e: Exception) {
            val error = callError(e)
            // Don't leave the empty playlist behind: its name would block a second try.
            deletePlaylist(token, name)
            Result.Error(error.message)
        }
    }

    /** Delete a playlist by name. */
    suspend fun deletePlaylist(token: String, name: String): Result<Unit> = try {
        api.deletePlaylist(token, NativePlaylistDeleteRequest(name))
        Result.Success(Unit)
    } catch (e: Exception) { callError(e) }

    /** Rename a playlist. Fails with code [NAME_TAKEN] if the new name is in use. */
    suspend fun renamePlaylist(token: String, oldName: String, newName: String): Result<Unit> = try {
        api.renamePlaylist(token, NativePlaylistRenameRequest(oldName, newName))
        Result.Success(Unit)
    } catch (e: Exception) { callError(e) }

    /**
     * Append a single song (by filepath) to an existing playlist.
     *
     * One atomic insert on the server. Don't follow it with a load + save: that used to
     * be done to refresh the song count, and it lost a song when two adds overlapped
     * (the first one's save rewrote the list as it was before the second). The server
     * counts the songs itself when listing the playlists.
     */
    suspend fun addSongToPlaylist(token: String, filepath: String, playlistName: String): Result<Unit> = try {
        api.addSongToPlaylist(token, NativePlaylistAddSongRequest(filepath, playlistName))
        Result.Success(Unit)
    } catch (e: Exception) { callError(e) }

    /**
     * Remove a song from a playlist by its database entry ID.
     * The other entries keep their IDs, so several removals in a row are safe.
     */
    suspend fun removeSongFromPlaylist(token: String, entryId: Int): Result<Unit> = try {
        api.removeSongFromPlaylist(token, NativePlaylistRemoveSongRequest(entryId))
        Result.Success(Unit)
    } catch (e: Exception) { callError(e) }

    /**
     * Replace the playlist's entire song list with [filepaths] in the given
     * order. Used by drag-to-reorder in PlaylistDetailScreen: rebuilding the
     * list locally then calling savePlaylist is atomic on the server side, so
     * a failed reorder doesn't leave the playlist in a half-mutated state.
     */
    suspend fun reorderPlaylist(token: String, playlistName: String, filepaths: List<String>): Result<Unit> = try {
        api.savePlaylist(token, NativePlaylistSaveRequest(title = playlistName, songs = filepaths))
        Result.Success(Unit)
    } catch (e: Exception) { callError(e) }

    // ── Auth ──────────────────────────────────────────────────────────────────

    /**
     * Refresh the JWT token. Call on app boot when a stored token exists.
     * On success, the caller should persist the new token via SettingsRepository.saveSession().
     */
    suspend fun refreshToken(token: String): Result<String> = try {
        val resp = api.refreshToken(token)
        if (!resp.token.isNullOrEmpty()) Result.Success(resp.token)
        else Result.Error("Token refresh failed")
    } catch (e: Exception) { Result.Error(e.message ?: "Network error") }

    // ── Random songs ──────────────────────────────────────────────────────────

    /**
     * Fetch [count] random songs from the library using the native Velvet endpoint.
     * Makes [count] sequential calls, each passing the server's updated ignore list
     * so every song is unique. Replaces Subsonic getRandomSongs for shuffle-all.
     *
     * Performance: ~30 calls on a LAN ≈ 1.5–2 s.
     */
    suspend fun getRandomSongs(token: String, count: Int = 30): Result<List<EntryDto>> {
        val results = mutableListOf<EntryDto>()
        var ignoreList = emptyList<Int>()
        repeat(count) {
            try {
                val resp = api.randomSong(token, VelvetRandomSongsRequest(ignoreList = ignoreList))
                ignoreList = resp.ignoreList
                val wrapper = resp.songs.firstOrNull() ?: return@repeat
                fileMetaWrapperToEntryDto(wrapper)?.let { results.add(it) }
            } catch (_: Exception) { return@repeat }
        }
        return if (results.isNotEmpty()) Result.Success(results)
        else Result.Error("No songs returned")
    }

    // ── Home screen ───────────────────────────────────────────────────────────

    /**
     * Albums that received files lately, newest first, built from the [limit] latest
     * files. Same grouping as Velvet's own Home: one album per folder, the discs of a set
     * (CD1, Disc 2…) merged, and only the files added on the folder's latest day counted
     * as new.
     */
    suspend fun recentAlbums(token: String, limit: Int): Result<List<RecentAlbum>> = loggedCall("recent/added") {
        val zone = ZoneId.systemDefault()
        api.recentlyAdded(token, SongLimitRequest(limit))
            .mapNotNull { row -> fileMetaWrapperToEntryDto(row)?.let { it to row.ts } }
            .groupBy { (song, _) -> song.id.substringBeforeLast('/', "").replace(DISC_FOLDER, "") }
            .filterKeys { it.isNotBlank() }
            .map { (dir, files) ->
                val days = files.map { (_, ts) ->
                    ts?.let { Instant.ofEpochSecond(it.toLong()).atZone(zone).toLocalDate() }
                }
                // Files come newest first, so the first one carries the latest day.
                val new = files.filterIndexed { i, _ -> days[i] == days[0] }
                    .map { (song, _) -> song }
                    .distinctBy { it.id }
                val artists = new.mapNotNull { it.artist?.takeIf(String::isNotBlank) }.distinct()
                RecentAlbum(
                    path = "/" + dir.trimStart('/'),
                    name = dir.substringAfterLast('/'),
                    artist = artists.singleOrNull(),
                    variousArtists = artists.size > 1,
                    coverArt = files.firstNotNullOfOrNull { (song, _) -> song.coverArt },
                    sampleSong = files.first().first.id,
                    newSongs = new.size,
                )
            }
    }

    /** Latest songs this user played, newest first. */
    suspend fun recentlyPlayed(token: String, limit: Int): Result<List<EntryDto>> = loggedCall("recently-played") {
        homeSongs(api.recentlyPlayed(token, SongLimitRequest(limit)))
    }

    /** Songs this user played the most, most played first. */
    suspend fun mostPlayed(token: String, limit: Int): Result<List<EntryDto>> = loggedCall("most-played") {
        homeSongs(api.mostPlayed(token, SongLimitRequest(limit)))
    }

    /** The most played songs with their play counts, most played first. */
    suspend fun playCounts(token: String, limit: Int): Result<List<PlayedSong>> = loggedCall("play-counts") {
        api.mostPlayed(token, SongLimitRequest(limit)).mapNotNull { row ->
            fileMetaWrapperToEntryDto(row)?.let { song ->
                PlayedSong(song, row.metadata?.playCount ?: 0, row.metadata?.lastPlayed?.toLong() ?: 0L)
            }
        }.distinctBy { it.song.id }
    }

    /** Every song this user played between two dates, the latest first. */
    suspend fun history(token: String, fromMs: Long, toMs: Long): Result<List<HistoryEvent>> = loggedCall("history") {
        api.getHistory(token, fromMs, toMs).events
    }

    /** Random songs of [artists] (50 at most, by their exact tags), two each at most. */
    suspend fun songsByArtists(token: String, artists: List<String>, limit: Int): Result<List<EntryDto>> =
        loggedCall("songs-by-artists") {
            homeSongs(api.songsByArtists(token, SongsByArtistsRequest(artists, limit)))
        }

    /** [limit] songs this user never played, at random. */
    suspend fun neverPlayed(token: String, limit: Int): Result<List<EntryDto>> = loggedCall("never-played") {
        homeSongs(api.filterSongs(token, SongFilterRequest(SongFilters(playedStatus = "never"), "random", limit)).songs)
    }

    /** Listening counters, and the songs played yesterday / a week / a month / a year ago. */
    suspend fun homeSummary(token: String): Result<HomeSummary> = loggedCall("home-summary") {
        val r: HomeSummaryResponse = api.homeSummary(token)
        HomeSummary(
            todayCount = r.todayCount,
            weekCount = r.weekCount,
            streak = r.streak,
            days = r.sections.mapNotNull { section ->
                val songs = homeSongs(section.songs)
                section.key?.takeIf { songs.isNotEmpty() }?.let { HomeDay(it, songs) }
            },
        )
    }

    private fun homeSongs(rows: List<VelvetFileMetaWrapper>): List<EntryDto> =
        rows.mapNotNull { fileMetaWrapperToEntryDto(it) }.distinctBy { it.id }

    // ── Share list / revoke ───────────────────────────────────────────────────

    /** Fetch the authenticated user's share links. */
    suspend fun getShareList(token: String): Result<List<VelvetShareListItem>> = try {
        Result.Success(api.getShareList(token))
    } catch (e: Exception) { Result.Error(e.message ?: "Network error") }

    // ── Listening statistics ──────────────────────────────────────────────────

    suspend fun getStats(token: String, period: String, offset: Int): Result<StatsResponse> = try {
        Result.Success(api.getStats(token, period, offset))
    } catch (e: Exception) { callError(e) }

    /**
     * The song with this content [hash], looked up among those of [artist] (its raw tag):
     * the statistics name a song by its hash only, and no endpoint resolves one.
     */
    suspend fun findSongByHash(token: String, artist: String, hash: String): Result<EntryDto?> = try {
        val row = trackArtistRows(token, artist).firstOrNull { it.metadata?.hash == hash }
        Result.Success(row?.let { fileMetaWrapperToEntryDto(it) })
    } catch (e: Exception) { callError(e) }

    /**
     * Songs of an [artist] of the statistics (a raw tag), the ones on compilations included,
     * then the rest of the albums under that name ("feat." credits).
     */
    suspend fun songsOfArtist(token: String, artist: String): Result<List<EntryDto>> = try {
        val rows = trackArtistRows(token, artist) +
            api.artistFolderSongs(token, ArtistFolderSongsRequest(artists = listOf(artist)))
        Result.Success(rows.distinctBy { it.filepath }.mapNotNull { fileMetaWrapperToEntryDto(it) })
    } catch (e: Exception) { callError(e) }

    /**
     * Songs whose own artist tag is [artist], the one the statistics count.
     * [artistFolderSongs] matches the album artist first, so it misses compilations.
     */
    private suspend fun trackArtistRows(token: String, artist: String): List<VelvetFileMetaWrapper> =
        api.filterSongs(token, SongFilterRequest(SongFilters(artistSearch = artist.take(200))))
            .songs.filter { it.metadata?.artist == artist }

    // ── Automatic playlists ───────────────────────────────────────────────────

    suspend fun getSmartPlaylists(token: String): Result<List<SmartPlaylist>> = try {
        Result.Success(api.getSmartPlaylists(token).playlists)
    } catch (e: Exception) { callError(e) }

    /** The songs matching the rules of [playlist] right now. */
    suspend fun runSmartPlaylist(token: String, playlist: SmartPlaylist): Result<List<EntryDto>> = try {
        val request = SongFilterRequest(playlist.filters, playlist.effectiveSort, playlist.limit.coerceIn(1, 1000))
        Result.Success(api.filterSongs(token, request).songs.mapNotNull { fileMetaWrapperToEntryDto(it) })
    } catch (e: Exception) { callError(e) }

    /** How many songs match [filters], whatever the size of the playlist. */
    suspend fun countSongs(token: String, filters: SongFilters): Result<Int> = try {
        Result.Success(api.countSongs(token, SongCountRequest(filters)).count)
    } catch (e: Exception) { callError(e) }

    /**
     * Create [playlist] when its id is 0, else replace the saved one. Returns the id.
     * Fails with code [SMART_NAME_TAKEN] if the name is in use.
     */
    suspend fun saveSmartPlaylist(token: String, playlist: SmartPlaylist): Result<Int> = try {
        val request = SmartPlaylistSaveRequest(playlist.name, playlist.filters, playlist.sort, playlist.limit)
        if (playlist.id == 0) {
            Result.Success(api.createSmartPlaylist(token, request).id)
        } else {
            api.updateSmartPlaylist(token, playlist.id, request)
            Result.Success(playlist.id)
        }
    } catch (e: Exception) { callError(e) }

    suspend fun deleteSmartPlaylist(token: String, id: Int): Result<Unit> = try {
        api.deleteSmartPlaylist(token, id)
        Result.Success(Unit)
    } catch (e: Exception) { callError(e) }

    /** Public link to the songs [playlist] holds at this moment: the link doesn't follow the rules. */
    suspend fun shareSmartPlaylist(token: String, playlist: SmartPlaylist, expiryDays: Int?): Result<String> =
        when (val r = runSmartPlaylist(token, playlist)) {
            is Result.Error -> r
            is Result.Success ->
                if (r.data.isEmpty()) Result.Error("Playlist is empty")
                else shareFilepaths(token, r.data.map { it.id }, expiryDays)
        }

    /** Genres of the library with their number of songs, the most frequent first. */
    suspend fun getGenres(token: String): Result<List<GenreCount>> = try {
        Result.Success(api.getGenres(token).genres)
    } catch (e: Exception) { callError(e) }

    /** Genres of each of the server's groups, by group name. */
    suspend fun getGenreGroups(token: String): Result<Map<String, List<String>>> = try {
        Result.Success(
            api.getGenreGroups(token).groups.orEmpty().associate { g -> g.name to g.genres.map { it.genre } }
        )
    } catch (e: Exception) { callError(e) }

    // ── Auto-DJ: learned from skips ───────────────────────────────────────────

    /** Fails with code 404 on a Velvet too old to have it. */
    suspend fun getLearnedSkips(token: String): Result<LearnedSkipsResponse> = try {
        Result.Success(api.getLearnedSkips(token))
    } catch (e: Exception) { callError(e) }

    suspend fun forgetLearnedSkip(token: String, kind: LearnedKind, key: String): Result<Unit> = try {
        api.forgetLearnedSkip(token, ForgetLearnedRequest(kind.apiName, key))
        Result.Success(Unit)
    } catch (e: Exception) { callError(e) }

    suspend fun forgetAllLearnedSkips(token: String): Result<Unit> = try {
        api.resetLearnedSkips(token)
        Result.Success(Unit)
    } catch (e: Exception) { callError(e) }

    // ── Ratings ───────────────────────────────────────────────────────────────

    /**
     * Rate a track via POST /api/v1/db/rate-song.
     * @param stars 0–5 (Sharesonic UI scale); converted to Velvet's native 0–10
     *              half-star scale (`stars * 2`) before sending. Pass `null` to clear the rating.
     */
    suspend fun rateSong(token: String, filepath: String, stars: Int?): Result<Unit> = try {
        // The shared Retrofit Gson omits null fields by default (other endpoints rely on
        // that to mean "omit this optional field"), so a clear request needs its own
        // Gson with serializeNulls() to actually send "rating": null instead of dropping
        // the key — the server treats a missing key as a no-op, not as "clear".
        val json = rateSongGson.toJson(VelvetRateSongRequest(filepath = filepath, rating = stars?.times(2)))
        api.rateSong(token, json.toRequestBody("application/json".toMediaType()))
        Result.Success(Unit)
    } catch (e: Exception) { Result.Error(friendlyNetworkErrorMessage(e)) }

    /** Revoke (delete) a public share link by its playlistId. */
    suspend fun deleteShare(token: String, playlistId: String): Result<Unit> = try {
        api.deleteShare(token, playlistId)
        Result.Success(Unit)
    } catch (e: Exception) { Result.Error(e.message ?: "Network error") }

    /**
     * Delete every share link whose expiry timestamp is in the past.
     * Silently ignores network and parse errors — best-effort cleanup only.
     */
    suspend fun cleanupExpiredShares(token: String) {
        try {
            val shares = api.getShareList(token)
            val nowSeconds = System.currentTimeMillis() / 1000L
            shares.forEach { share ->
                val exp = share.expires ?: return@forEach
                if (exp < nowSeconds) {
                    try { api.deleteShare(token, share.playlistId) } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {}
    }

    // ── On-demand art ─────────────────────────────────────────────────────────

    /**
     * Cache filename of a song's cover: the one embedded in the file, else a picture lying
     * in its folder. Null when it has neither.
     * The art URL is: <serverUrl>/album-art/<aaFile>?token=<jwt>
     */
    suspend fun getArtFilename(token: String, filepath: String): Result<String?> = try {
        Result.Success(api.getArt(token, filepath).aaFile)
    } catch (e: Exception) { callError(e) }

    /**
     * Cover for the folder [path]: of one of its songs, else of the first album found below
     * it. Null when the few folders looked into have none.
     */
    suspend fun folderArt(token: String, path: String): Result<String?> {
        val pending = ArrayDeque(listOf(path))
        repeat(FOLDER_ART_LOOKUPS) {
            val dir = pending.removeFirstOrNull() ?: return Result.Success(null)
            val listing = when (val r = fileExplorer(token, dir, pullMetadata = true)) {
                is Result.Error -> return r
                is Result.Success -> r.data
            }
            val songs = listing.files.filter { it.isAudio }
            songs.firstNotNullOfOrNull { it.metadata?.metadata?.albumArt }?.let { return Result.Success(it) }
            songs.firstOrNull()?.velvetFilepath?.let { song ->
                val art = getArtFilename(token, song)
                if (art is Result.Success && art.data != null) return art
            }
            // The first ones first, each with what it contains before the next.
            pending.addAll(0, toEntries(listing, dir).filter { it.isDir }.take(3).map { it.id })
        }
        return Result.Success(null)
    }

    /** The server's picture of [artist], else the cover of their latest song. */
    suspend fun artistPicture(token: String, artist: String): Result<ArtistPicture?> = try {
        val image = api.getArtistImage(token, artist).imageFile
        if (image != null) {
            Result.Success(ArtistPicture(image, isCover = false))
        } else {
            val rules = SongFilters(artistSearch = artist.take(200))
            val cover = api.filterSongs(token, SongFilterRequest(rules, "year_desc", 10)).songs
                .firstNotNullOfOrNull { it.metadata?.albumArt }
            Result.Success(cover?.let { ArtistPicture(it, isCover = true) })
        }
    } catch (e: Exception) { callError(e) }

    // ── Scrobble ──────────────────────────────────────────────────────────────

    /**
     * Send a "now playing" ping to ListenBrainz.
     * Fire-and-forget — silently ignored if ListenBrainz is not configured in Velvet.
     */
    suspend fun listenBrainzNowPlaying(token: String, filepath: String) {
        try { api.listenBrainzNowPlaying(token, ScrobbleFilepathRequest(filepath)) }
        catch (e: Exception) { Log.w(TAG, "listenBrainzNowPlaying failed: ${e.message}") }
    }

    /**
     * Scrobble to Last.fm and ListenBrainz by filepath.
     * Fire-and-forget — silently ignored if the services are not configured in Velvet.
     * Call after 50% of track duration has elapsed.
     */
    suspend fun scrobble(token: String, filepath: String) {
        try { api.lastfmScrobble(token, ScrobbleFilepathRequest(filepath)) }
        catch (e: Exception) { Log.w(TAG, "lastfm scrobble failed: ${e.message}") }
        try { api.listenBrainzScrobble(token, ScrobbleFilepathRequest(filepath)) }
        catch (e: Exception) { Log.w(TAG, "listenbrainz scrobble failed: ${e.message}") }
    }

    // ── Play statistics (Wrapped) ─────────────────────────────────────────────
    //
    // Errors are returned (not swallowed like the scrobbles) so the caller knows whether
    // the server opened a play event. A refused token is renewed by VelvetClient.

    private inline fun <T> loggedCall(what: String, block: () -> T): Result<T> = try {
        Result.Success(block())
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: HttpException) {
        Log.w(TAG, "$what failed: HTTP ${e.code()}")
        Result.Error("HTTP ${e.code()}")
    } catch (e: Exception) {
        Log.w(TAG, "$what failed: ${e.message}")
        Result.Error(e.message ?: "Network error")
    }

    suspend fun playStart(token: String, request: PlayStartRequest): Result<PlayStartResponse> =
        loggedCall("play-start") { api.playStart(token, request) }

    suspend fun playEnd(token: String, eventId: Long, playedMs: Long): Result<Unit> =
        loggedCall("play-end") { api.playEnd(token, PlayEventRequest(eventId, playedMs)); Unit }

    suspend fun playSkip(token: String, eventId: Long, playedMs: Long): Result<Unit> =
        loggedCall("play-skip") { api.playSkip(token, PlayEventRequest(eventId, playedMs)); Unit }

    suspend fun playStop(token: String, eventId: Long, playedMs: Long): Result<Unit> =
        loggedCall("play-stop") { api.playStop(token, PlayEventRequest(eventId, playedMs)); Unit }

    suspend fun playPause(token: String, eventId: Long): Result<Unit> =
        loggedCall("pause") { api.playPause(token, PlayPauseRequest(eventId)); Unit }

    suspend fun sessionEnd(token: String, sessionId: String): Result<Unit> =
        loggedCall("session-end") { api.sessionEnd(token, SessionEndRequest(sessionId)); Unit }

    suspend fun logPlay(token: String, filepath: String): Result<Unit> =
        loggedCall("log-play") { api.logPlay(token, ScrobbleFilepathRequest(filepath)); Unit }

    // ── Auto-DJ helpers ───────────────────────────────────────────────────────

    /**
     * Fetch similar artists for [artist] from whichever source the Velvet admin
     * selected (ListenBrainz, TIDAL, Last.fm or Off).
     * Returns a list of artist names, or an error when the lookup itself failed.
     */
    suspend fun getSimilarArtists(token: String, artist: String): Result<List<String>> = try {
        val resp = api.getSimilarArtists(token, artist)
        Result.Success(resp.artists)
    } catch (e: Exception) { Result.Error(e.message ?: "Network error") }

    /**
     * Fetch similar artists WITH their similarity ranks — the shape the
     * soft-scoring Auto-DJ needs. [SimilarArtistsResponse.artists] is the DB
     * variant list (the server-side `artists` filter), and
     * [SimilarArtistsResponse.variantRankMap] maps each variant to its 1-indexed
     * rank (lower = more similar) for client-side scoring.
     */
    suspend fun getSimilarArtistsRanked(token: String, artist: String): Result<SimilarArtistsResponse> = try {
        Result.Success(api.getSimilarArtists(token, artist))
    } catch (e: Exception) { Result.Error(e.message ?: "Network error") }

    /**
     * Whether the server's similar-artists source can currently answer
     * (`GET /api/v1/lastfm/status` → `similarArtists`). False when the admin set the
     * source to Off or it is not configured, so the Auto-DJ screen can say so instead
     * of offering a switch that does nothing. Null when it can't be determined
     * (offline, or an older server without the field) — callers treat that as available.
     */
    suspend fun isSimilarArtistsAvailable(token: String): Boolean? = try {
        api.getSimilarStatus(token).similarArtists
    } catch (e: Exception) { null }

    /**
     * Fetch exactly one random song for Auto-DJ (legacy single-song path).
     * Returns the [EntryDto] together with the updated ignoreList.
     */
    suspend fun fetchAutoDjSong(
        token: String,
        request: VelvetRandomSongsRequest
    ): Result<Pair<EntryDto, List<Int>>> {
        return try {
            val resp = api.randomSong(token, request)
            val wrapper = resp.songs.firstOrNull()
                ?: return Result.Error("No song returned")
            val entry = fileMetaWrapperToEntryDto(wrapper)
                ?: return Result.Error("Could not parse song")
            Result.Success(Pair(entry, resp.ignoreList))
        } catch (e: Exception) {
            Result.Error(e.message ?: "Network error")
        }
    }

    /**
     * Fetch a broad Auto-DJ candidate batch (`returnAll = true`) and return every
     * parsed candidate together with the updated ignoreList. The caller
     * ([com.tiritibambix.sharesonic.playback.AutoDjOrchestrator]) scores the whole
     * batch client-side and keeps the best. [request] should carry only the hard
     * scope filters (rating, similar-artist list, cooldown, vpath scope, duration
     * window) — never BPM/key/genre, which are scored client-side.
     */
    suspend fun fetchAutoDjBatch(
        token: String,
        request: VelvetRandomSongsRequest
    ): Result<Pair<List<EntryDto>, List<Int>>> {
        return try {
            val resp = api.randomSong(token, request.copy(returnAll = true))
            val entries = resp.songs.mapNotNull { fileMetaWrapperToEntryDto(it) }
            if (entries.isEmpty()) return Result.Error("No songs returned")
            Result.Success(Pair(entries, resp.ignoreList))
        } catch (e: Exception) {
            Result.Error(e.message ?: "Network error")
        }
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    private fun fileToEntryDto(file: VelvetFile): EntryDto? {
        // The full Velvet filepath (library + relative path) is our stable identifier.
        // It is used to build the native stream URL: /media/<filepath>?token=<jwt>
        val filepath = file.velvetFilepath ?: return null
        val meta = file.metadata?.metadata
        return EntryDto(
            id = filepath,
            title = meta?.title?.takeIf { it.isNotBlank() } ?: file.name,
            artist = meta?.artist,
            album = meta?.album,
            coverArt = meta?.albumArt,
            isDir = false,
            path = filepath,
            // Album view of the browser: header and track order.
            track = meta?.track,
            disc = meta?.disc,
            albumArtist = meta?.albumArtist,
            year = meta?.year,
            // File format (mp3, flac, ogg…) — derived from the filename extension and
            // shown on the Now Playing screen alongside the live audio bitrate.
            suffix = filepath.substringAfterLast('.', "").takeIf { it.isNotBlank() }?.uppercase(),
            // Track length, when the server's pullMetadata response carries it: it
            // lets the seek bar show the real total from the first frame instead of
            // a placeholder while ExoPlayer still reports TIME_UNSET. Null-safe —
            // the field is simply absent on servers that don't send it.
            duration = meta?.duration?.toInt(),
            bpm = meta?.bpm,
            musicalKey = meta?.musicalKey,
            genres = meta?.genres,
            rating = meta?.rating
        )
    }

    /**
     * Map a [VelvetFileMetaWrapper] (from /api/v1/db/random-songs) to an [EntryDto].
     * Uses [VelvetFileMetaWrapper.filepath] as the entry ID — same native filepath
     * format as file-explorer pullMetadata=true, so streaming and sharing work identically.
     * BPM, musical key and genres are propagated for Auto-DJ use.
     */
    private fun fileMetaWrapperToEntryDto(wrapper: VelvetFileMetaWrapper): EntryDto? {
        val filepath = wrapper.filepath?.takeIf { it.isNotBlank() } ?: return null
        val meta = wrapper.metadata
        return EntryDto(
            id = filepath,
            title = meta?.title?.takeIf { it.isNotBlank() } ?: filepath.substringAfterLast('/').substringBeforeLast('.'),
            artist = meta?.artist,
            album = meta?.album,
            coverArt = meta?.albumArt,
            isDir = false,
            path = filepath,
            suffix = filepath.substringAfterLast('.', "").takeIf { it.isNotBlank() }?.uppercase(),
            bpm = meta?.bpm,
            musicalKey = meta?.musicalKey,
            genres = meta?.genres,
            // Only present when the server has approved genre-family rules; Auto-DJ
            // falls back to deriving the family from the genre tag.
            genreFamily = meta?.genreFamily,
            skipPenalty = meta?.skipPenalty,
            // year/duration power Auto-DJ year-continuity scoring and the track-info
            // dialog; the random-songs response carries both.
            year = meta?.year,
            duration = meta?.duration?.toInt(),
            rating = meta?.rating
        )
    }
}
