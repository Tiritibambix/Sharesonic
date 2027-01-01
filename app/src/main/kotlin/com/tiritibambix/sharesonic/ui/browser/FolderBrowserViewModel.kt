package com.tiritibambix.sharesonic.ui.browser

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.data.VelvetRepository
import com.tiritibambix.sharesonic.data.VelvetSession
import com.tiritibambix.sharesonic.data.Result
import com.tiritibambix.sharesonic.data.SubsonicRepository
import com.tiritibambix.sharesonic.data.api.VelvetClient
import com.tiritibambix.sharesonic.data.api.SubsonicClient
import com.tiritibambix.sharesonic.data.api.models.EntryDto
import com.tiritibambix.sharesonic.data.api.models.NativePlaylist
import com.tiritibambix.sharesonic.data.settings.ServerSettings
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import com.tiritibambix.sharesonic.ui.navigation.Screen
import com.tiritibambix.sharesonic.utils.UserMessages
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

sealed interface BrowserState {
    data object Loading : BrowserState
    data class Ready(val entries: List<EntryDto>) : BrowserState
    data class Error(val message: String) : BrowserState
}

sealed interface ShareState {
    data object Idle : ShareState
    data object Loading : ShareState
    data class Done(val url: String) : ShareState
    data class Error(val message: String) : ShareState
}

/**
 * Browsing model:
 *
 *   folderId == "root"  → POST /api/v1/file-explorer  { directory: "" }
 *                         shows top-level directories
 *   folderId == path    → POST /api/v1/file-explorer  { directory: path, pullMetadata: true }
 *                         shows subdirectories + audio files with native filepaths
 *
 * Directory entry.id  = Velvet path     (for navigation → next file-explorer call)
 * File entry.id       = Velvet filepath (for /media/<filepath>?token= streaming)
 *                     OR numeric string  (Subsonic integer ID from search3 results only)
 */
class FolderBrowserViewModel(
    private val settingsRepo: SettingsRepository,
    val folderId: String   // already decoded (Base64 path decoded in AppNavGraph)
) : ViewModel() {

    private val _state = MutableStateFlow<BrowserState>(BrowserState.Loading)
    val state: StateFlow<BrowserState> = _state

    private val _shareState = MutableStateFlow<ShareState>(ShareState.Idle)
    val shareState: StateFlow<ShareState> = _shareState

    private var _settings: ServerSettings? = null

    /**
     * Build a cover art URL.
     * - Subsonic IDs ("al-N", "ar-N", numeric) → Subsonic getCoverArt endpoint
     * - Velvet album-art filenames → native /album-art/<file>?token=<jwt>
     */
    fun coverArtUrl(coverArtId: String, size: Int = 64): String? {
        val s = _settings ?: return null
        return if (coverArtId.startsWith("al-") || coverArtId.startsWith("ar-") || coverArtId.all { it.isDigit() }) {
            SubsonicClient.coverArtUrl(s, coverArtId, size)
        } else {
            val base = s.serverUrl.trimEnd('/')
            "$base/album-art/$coverArtId?token=${s.jwtToken}"
        }
    }

    init {
        load()
        // Fire-and-forget: delete expired native share links on each browser open
        viewModelScope.launch {
            val settings = settingsRepo.settings.first()
            if (!settings.isConfigured) return@launch
            val token = VelvetSession.ensureToken(settings) ?: return@launch
            VelvetRepository(VelvetClient.build(settings.serverUrl)).cleanupExpiredShares(token)
        }
    }

    private fun load() {
        viewModelScope.launch {
            _state.update { BrowserState.Loading }
            val settings = settingsRepo.settings.first()
            if (!settings.isConfigured) {
                _state.update { BrowserState.Error("Server not configured") }
                return@launch
            }
            _settings = settings

            val token = VelvetSession.ensureToken(settings) ?: run {
                _state.update { BrowserState.Error("Authentication failed — open Settings to reconnect") }
                return@launch
            }
            // The token may be brand new: cover URLs are built from this copy.
            _settings = settings.copy(jwtToken = token)

            val velvet = VelvetRepository(VelvetClient.build(settings.serverUrl))
            val path = if (folderId == Screen.Browser.ROOT) "" else folderId
            // pullMetadata=true only for non-root so files get filepaths for native streaming
            val pullMeta = path.isNotEmpty()

            when (val r = velvet.fileExplorer(token, path, pullMeta)) {
                is Result.Success -> {
                    val entries = inDisplayOrder(velvet.toEntries(r.data, path))
                    _state.update { BrowserState.Ready(entries) }
                }
                is Result.Error -> _state.update { BrowserState.Error(r.message) }
            }
        }
    }

    fun refresh() = load()

    // ── Leaf folder cover art ────────────────────────────────────────────────

    /**
     * Album-art filename per leaf-folder path (or null if the folder isn't a leaf,
     * or has no embedded art). Populated lazily by [loadFolderArt] as rows appear,
     * and cached for the lifetime of this ViewModel to avoid repeat lookups.
     */
    private val _folderArt = MutableStateFlow<Map<String, String?>>(emptyMap())
    val folderArt: StateFlow<Map<String, String?>> = _folderArt

    private val folderArtInFlight = mutableSetOf<String>()

    /** Caps concurrent /file-explorer lookups triggered by scrolling the browser. */
    private val folderArtSemaphore = Semaphore(4)

    /**
     * Resolve and cache the leaf-folder cover art for [path], if not already known.
     * Safe to call repeatedly (e.g. from a per-row LaunchedEffect) — no-ops once
     * cached or while a lookup for [path] is already in flight.
     */
    fun loadFolderArt(path: String) {
        if (_folderArt.value.containsKey(path) || !folderArtInFlight.add(path)) return
        viewModelScope.launch {
            val settings = settingsRepo.settings.first()
            val token = VelvetSession.ensureToken(settings)
            val art = if (token != null) {
                val velvet = VelvetRepository(VelvetClient.build(settings.serverUrl))
                folderArtSemaphore.withPermit { velvet.leafFolderArt(token, path) }
            } else {
                null
            }
            _folderArt.update { it + (path to art) }
            folderArtInFlight.remove(path)
        }
    }

    // ── Shuffle ───────────────────────────────────────────────────────────────

    /**
     * The songs to shuffle under [path] — defaults to the folder currently being browsed.
     * They are handed over in order, for [com.tiritibambix.sharesonic.ui.player.PlayerViewModel.playShuffled].
     *
     * The long-press context menu passes the *pressed* folder's id here; it used
     * to call this with no target and shuffle [folderId], i.e. the parent folder
     * being displayed rather than the folder the user actually long-pressed.
     */
    fun shuffleCurrent(
        path: String = folderId,
        onReady: (List<EntryDto>) -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            val settings = settingsRepo.settings.first()
            if (path == Screen.Browser.ROOT) {
                // Shuffle whole library via native Velvet random-songs endpoint
                val token = VelvetSession.ensureToken(settings) ?: run { onError("Authentication failed"); return@launch }
                val velvet = VelvetRepository(VelvetClient.build(settings.serverUrl))
                when (val r = velvet.getRandomSongs(token, count = 30)) {
                    is Result.Success -> {
                        if (r.data.isEmpty()) onError("No songs found")
                        else onReady(r.data)
                    }
                    is Result.Error -> onError(r.message)
                }
            } else {
                // Collect audio files under this folder via server-side requests
                // (recursive scan + batch metadata) instead of a recursive client-side
                // walk — scales to very large folders that used to hang forever.
                // Long-timeout client: the server-side recursive walk of a huge folder
                // can take well over the normal 60 s read timeout.
                val token = VelvetSession.ensureToken(settings) ?: run { onError("Authentication failed"); return@launch }
                val velvet = VelvetRepository(VelvetClient.buildLongTimeout(settings.serverUrl))
                val songs = velvet.collectSongsFast(token, path)
                if (songs.isEmpty()) onError("No songs found")
                else onReady(songs.sortedBy { it.id })
            }
        }
    }

    /**
     * Play every track under [path] (default: the folder being browsed) in
     * deterministic order — the ordered counterpart of [shuffleCurrent]. Same
     * server-side recursive collect and the same 5000-track cap, but taken as a
     * path-sorted prefix rather than a random sample, and never shuffled. Not
     * offered at the library root (a whole-library "play all" is meaningless).
     */
    fun playAllFolder(
        path: String = folderId,
        onReady: (List<EntryDto>) -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            if (path == Screen.Browser.ROOT) { onError("Not available for the whole library"); return@launch }
            val settings = settingsRepo.settings.first()
            val token = VelvetSession.ensureToken(settings) ?: run { onError("Authentication failed"); return@launch }
            val velvet = VelvetRepository(VelvetClient.buildLongTimeout(settings.serverUrl))
            val songs = velvet.collectSongsFast(token, path, ordered = true)
            if (songs.isEmpty()) onError("No songs found")
            else onReady(songs)
        }
    }

    // ── Share ─────────────────────────────────────────────────────────────────

    /**
     * @param expiryDays Number of days until the link expires (from the share dialog's
     *                   "days until expiration" field); null → permanent link.
     */
    fun shareEntry(entry: EntryDto, expiryDays: Int? = null) {
        _shareState.update { ShareState.Loading }
        viewModelScope.launch {
            val settings = settingsRepo.settings.first()
            when {
                entry.isDir -> {
                    // Folder → collect all tracks, share as a single playlist
                    val jwt = VelvetSession.ensureToken(settings) ?: run {
                        _shareState.update { ShareState.Error("Authentication failed") }
                        return@launch
                    }
                    val velvet = VelvetRepository(VelvetClient.build(settings.serverUrl))
                    when (val r = velvet.shareFolder(jwt, entry.id, expiryDays)) {
                        is Result.Success -> {
                            val url = settings.serverUrl.trimEnd('/') + "/shared/${r.data}"
                            _shareState.update { ShareState.Done(url) }
                        }
                        is Result.Error -> _shareState.update { ShareState.Error(r.message) }
                    }
                }
                entry.id.all { it.isDigit() } -> {
                    // Song from Subsonic search3 — has an integer ID, share via Subsonic createShare
                    val subsonicRepo = SubsonicRepository(
                        SubsonicClient.build(settings.serverUrl, settings.username, settings.password)
                    )
                    when (val r = subsonicRepo.createShare(entry.id, expiryDays)) {
                        is Result.Success -> _shareState.update { ShareState.Done(r.data.url) }
                        is Result.Error   -> _shareState.update { ShareState.Error(r.message) }
                    }
                }
                else -> {
                    // Velvet native song — use filepath with native share endpoint
                    val jwt = VelvetSession.ensureToken(settings) ?: run {
                        _shareState.update { ShareState.Error("Authentication failed") }
                        return@launch
                    }
                    val velvet = VelvetRepository(VelvetClient.build(settings.serverUrl))
                    when (val r = velvet.share(jwt, entry.id, expiryDays)) {
                        is Result.Success -> {
                            val url = settings.serverUrl.trimEnd('/') + "/shared/${r.data}"
                            _shareState.update { ShareState.Done(url) }
                        }
                        is Result.Error -> _shareState.update { ShareState.Error(r.message) }
                    }
                }
            }
        }
    }

    fun clearShareState() = _shareState.update { ShareState.Idle }

    // ── Add to playlist ───────────────────────────────────────────────────────

    /** Playlists for the swipe-to-add picker, kept while they are asked for again. */
    private val _playlists = MutableStateFlow<List<NativePlaylist>>(emptyList())
    val playlists: StateFlow<List<NativePlaylist>> = _playlists

    private var playlistsJob: Job? = null

    /**
     * Load the user's playlists into [playlists] for the picker dialog. Asked again each
     * time it opens, as playlists can be created, renamed or deleted elsewhere.
     */
    fun loadPlaylists() {
        playlistsJob?.cancel()
        playlistsJob = viewModelScope.launch {
            val settings = settingsRepo.settings.first()
            if (!settings.isConfigured) return@launch
            val token = VelvetSession.ensureToken(settings) ?: return@launch
            val velvet = VelvetRepository(VelvetClient.build(settings.serverUrl))
            val r = velvet.getPlaylists(token)
            // The repository turns a cancellation into an ordinary error.
            ensureActive()
            when (r) {
                is Result.Error -> {}  // silently ignored — picker keeps what it had
                is Result.Success -> {
                    val counts = _playlists.value.associate { it.name to it.songCount }
                    _playlists.update { r.data.map { it.copy(songCount = counts[it.name] ?: it.songCount) } }
                    // Velvet's getall songCount is denormalized and not updated by add-song.
                    // Refresh each playlist's real count in parallel.
                    val refreshed = r.data.map { playlist ->
                        async {
                            val loaded = velvet.loadPlaylist(token, playlist.name)
                            if (loaded is Result.Success)
                                playlist.copy(songCount = loaded.data.size)
                            else
                                playlist
                        }
                    }.awaitAll()
                    _playlists.update { refreshed }
                }
            }
        }
    }

    /** Append [filepath] to the named playlist; the user is told if it fails. */
    fun addToPlaylist(filepath: String, playlistName: String) {
        viewModelScope.launch {
            val settings = settingsRepo.settings.first()
            val token = VelvetSession.ensureToken(settings)
            val result = token?.let {
                VelvetRepository(VelvetClient.build(settings.serverUrl))
                    .addSongToPlaylist(it, filepath, playlistName)
            }
            if (result !is Result.Success) UserMessages.show(R.string.playlist_error_add, playlistName)
        }
    }

    /** Create a new playlist, add [filepath] to it, then refresh the cached list. */
    fun createPlaylistAndAdd(playlistName: String, filepath: String) {
        viewModelScope.launch {
            val settings = settingsRepo.settings.first()
            val token = VelvetSession.ensureToken(settings)
            val result = token?.let {
                VelvetRepository(VelvetClient.build(settings.serverUrl))
                    .createPlaylistAndAddSong(it, playlistName, filepath)
            }
            if (result !is Result.Success) UserMessages.show(R.string.playlist_error_add, playlistName)
            loadPlaylists()
        }
    }
}

class FolderBrowserViewModelFactory(
    private val repo: SettingsRepository,
    private val folderId: String
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return FolderBrowserViewModel(repo, folderId) as T
    }
}
