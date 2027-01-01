package com.tiritibambix.sharesonic.ui.playlists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.data.VelvetRepository
import com.tiritibambix.sharesonic.data.VelvetSession
import com.tiritibambix.sharesonic.data.Result
import com.tiritibambix.sharesonic.data.api.VelvetClient
import com.tiritibambix.sharesonic.data.api.models.EntryDto
import com.tiritibambix.sharesonic.data.api.models.NativePlaylistEntry
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import com.tiritibambix.sharesonic.utils.UserMessages
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * A playlist song entry bundling the display [dto] with the database [entryId]
 * needed by the remove-song endpoint.
 */
data class PlaylistEntry(
    val entryId: Int,
    val dto: EntryDto
)

sealed interface PlaylistDetailState {
    data object Loading : PlaylistDetailState
    data class Ready(
        val name: String,
        val entries: List<PlaylistEntry>,
    ) : PlaylistDetailState
    data class Error(val message: String) : PlaylistDetailState
}

sealed interface AddSongsState {
    data object Idle : AddSongsState
    data object Loading : AddSongsState
    data class Results(val songs: List<EntryDto>) : AddSongsState
    data class Error(val message: String) : AddSongsState
}

class PlaylistDetailViewModel(
    private val settingsRepo: SettingsRepository,
    /** The playlist NAME — used as the identifier for all Velvet playlist endpoints. */
    val playlistName: String
) : ViewModel() {

    private val _state = MutableStateFlow<PlaylistDetailState>(PlaylistDetailState.Loading)
    val state: StateFlow<PlaylistDetailState> = _state

    private val _addSongsState = MutableStateFlow<AddSongsState>(AddSongsState.Idle)
    val addSongsState: StateFlow<AddSongsState> = _addSongsState

    /** True once the server has renamed the playlist: this screen is about a name that no
     *  longer exists, so it closes. */
    private val _renamed = MutableStateFlow(false)
    val renamed: StateFlow<Boolean> = _renamed

    private var searchJob: Job? = null
    private var loadJob: Job? = null

    /** Changes go to the server one after the other, in the order they were made. */
    private val changes = Mutex()
    /** Changes not answered yet: the list is read again after the last one only. */
    private var pendingChanges = 0
    /** Rows are being moved on screen, and the result is not being saved yet. */
    private var orderChanged = false
    /** The order on screen has to be written by the next save. */
    private var orderToSave = false
    /** The entry ids on screen are not the server's any more, until the next load: saving an
     *  order writes the whole list again, under new ids. */
    private var idsOutdated = false
    /** Ids of the entries added here, until the next load gives their real ones. */
    private var temporaryId = 0

    init { load() }

    fun load() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            // Skip the Loading transition when we already have entries: the
            // drag-reorder commit path calls load() to refresh entryIds after
            // savePlaylist re-inserts rows, and blanking the list makes the
            // whole screen flash + the LazyColumn snap back to offset 0.
            if (_state.value !is PlaylistDetailState.Ready) {
                _state.update { PlaylistDetailState.Loading }
            }
            val settings = settingsRepo.settings.first()
            if (!settings.isConfigured) {
                _state.update { PlaylistDetailState.Error("Server not configured") }
                return@launch
            }
            val token = VelvetSession.ensureToken(settings) ?: run {
                _state.update { PlaylistDetailState.Error("Not authenticated — open Settings") }
                return@launch
            }
            val repo = VelvetRepository(VelvetClient.build(settings.serverUrl))
            val r = repo.loadPlaylist(token, playlistName)
            // Cancelled because something changed since: the repository turns that into an
            // ordinary error.
            ensureActive()
            when (r) {
                is Result.Success -> {
                    idsOutdated = false
                    _state.update {
                        PlaylistDetailState.Ready(
                            name    = playlistName,
                            entries = r.data.map { PlaylistEntry(entryId = it.id, dto = repo.songOf(it)) }
                        )
                    }
                }
                is Result.Error -> _state.update { PlaylistDetailState.Error(r.message) }
            }
        }
    }

    /** Remove an entry, at once on screen; it comes back if the server refuses. */
    fun removeSong(entryId: Int) {
        val current = _state.value as? PlaylistDetailState.Ready ?: return
        // Already gone: a swipe can report twice.
        if (current.entries.none { it.entryId == entryId }) return
        _state.update { current.copy(entries = current.entries.filterNot { it.entryId == entryId }) }
        if (orderChanged || idsOutdated) {
            // Its id means nothing any more: save the list as it is now instead.
            saveOrder()
            return
        }
        submit(onFailure = { UserMessages.show(R.string.playlist_error_update) }) { repo, token ->
            repo.removeSongFromPlaylist(token, entryId)
        }
    }

    fun addSong(filepath: String) {
        submit(onFailure = { UserMessages.show(R.string.playlist_error_add, playlistName) }) { repo, token ->
            val result = repo.addSongToPlaylist(token, filepath, playlistName)
            val current = _state.value
            if (result is Result.Success && current is PlaylistDetailState.Ready) {
                // On screen at once: an order saved right after this would leave it out.
                val added = PlaylistEntry(--temporaryId, repo.songOf(NativePlaylistEntry(filepath = filepath)))
                idsOutdated = true
                _state.update { current.copy(entries = current.entries + added) }
            }
            result
        }
    }

    /**
     * Send a change to the server once the ones before it are done, then read the list again
     * if it was the last. It goes through even if the screen is closed meanwhile.
     */
    private fun submit(
        onFailure: () -> Unit,
        call: suspend (VelvetRepository, String) -> Result<Unit>,
    ) {
        // A list read before this change would undo it on screen.
        loadJob?.cancel()
        pendingChanges++
        viewModelScope.launch {
            val result = withContext(NonCancellable) {
                changes.withLock {
                    val settings = settingsRepo.settings.first()
                    VelvetSession.ensureToken(settings)
                        ?.let { call(VelvetRepository(VelvetClient.build(settings.serverUrl)), it) }
                }
            }
            pendingChanges--
            if (result !is Result.Success) onFailure()
            // Rows being moved right now are saved, then read again, when they are dropped.
            if (pendingChanges == 0 && !orderChanged) load()
        }
    }

    /**
     * Move an entry from index [from] to index [to], on screen only: the user sees the row
     * jump under their finger. [commitReorder] saves the result once they let go.
     */
    fun moveEntry(from: Int, to: Int) {
        val current = _state.value as? PlaylistDetailState.Ready ?: return
        if (from == to || from !in current.entries.indices || to !in current.entries.indices) return
        // A list read before this move would undo it.
        loadJob?.cancel()
        orderChanged = true
        val reordered = current.entries.toMutableList().apply { add(to, removeAt(from)) }
        _state.update { current.copy(entries = reordered) }
    }

    /** Save the order on screen, if [moveEntry] changed it. */
    fun commitReorder() {
        if (orderChanged) saveOrder()
    }

    private fun saveOrder() {
        orderChanged = false
        orderToSave = true
        idsOutdated = true
        submit(onFailure = { UserMessages.show(R.string.playlist_error_update) }) { repo, token ->
            val current = _state.value
            // Nothing left to do when the save before this one already took this order.
            if (!orderToSave || current !is PlaylistDetailState.Ready) {
                Result.Success(Unit)
            } else {
                orderToSave = false
                repo.reorderPlaylist(token, playlistName, current.entries.map { it.dto.id })
            }
        }
    }

    fun rename(newName: String) {
        if (newName == playlistName) return
        viewModelScope.launch {
            // After the changes before it, which are made under the old name.
            val result = changes.withLock {
                val settings = settingsRepo.settings.first()
                VelvetSession.ensureToken(settings)?.let {
                    VelvetRepository(VelvetClient.build(settings.serverUrl))
                        .renamePlaylist(it, playlistName, newName)
                }
            }
            when {
                result is Result.Success -> _renamed.update { true }
                result is Result.Error && result.code == VelvetRepository.NAME_TAKEN ->
                    UserMessages.show(R.string.playlist_name_taken, newName)
                else -> UserMessages.show(R.string.playlist_error_rename)
            }
        }
    }

    // ── Search for songs to add (native Velvet search — returns filepaths) ───

    fun searchSongsToAdd(query: String) {
        searchJob?.cancel()
        if (query.isBlank()) { _addSongsState.update { AddSongsState.Idle }; return }
        searchJob = viewModelScope.launch {
            delay(350)
            _addSongsState.update { AddSongsState.Loading }
            val settings = settingsRepo.settings.first()
            if (!settings.isConfigured) {
                _addSongsState.update { AddSongsState.Error("Server not configured") }
                return@launch
            }
            val token = VelvetSession.ensureToken(settings) ?: run {
                _addSongsState.update { AddSongsState.Error("Not authenticated") }
                return@launch
            }
            val repo = VelvetRepository(VelvetClient.build(settings.serverUrl))
            when (val r = repo.search(token, query.trim())) {
                is Result.Success -> _addSongsState.update { AddSongsState.Results(r.data.song) }
                is Result.Error   -> _addSongsState.update { AddSongsState.Error(r.message) }
            }
        }
    }

    fun clearAddSongsSearch() {
        searchJob?.cancel()
        _addSongsState.update { AddSongsState.Idle }
    }
}

class PlaylistDetailViewModelFactory(
    private val settingsRepo: SettingsRepository,
    private val playlistName: String
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return PlaylistDetailViewModel(settingsRepo, playlistName) as T
    }
}
