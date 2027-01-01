package com.tiritibambix.sharesonic.ui.playlists

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.data.VelvetRepository
import com.tiritibambix.sharesonic.data.VelvetSession
import com.tiritibambix.sharesonic.data.Result
import com.tiritibambix.sharesonic.data.api.VelvetClient
import com.tiritibambix.sharesonic.data.api.models.NativePlaylist
import com.tiritibambix.sharesonic.data.api.models.SmartPlaylist
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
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

sealed interface PlaylistsState {
    data object Loading : PlaylistsState
    data class Ready(
        val playlists: List<NativePlaylist>,
        /** Automatic playlists: rules saved on the server, no fixed songs. */
        val smart: List<SmartPlaylist> = emptyList(),
        /** Current number of songs of each automatic playlist, by id. */
        val smartCounts: Map<Int, Int> = emptyMap(),
    ) : PlaylistsState
    data class Error(val message: String) : PlaylistsState
}

sealed interface PlaylistShareState {
    data object Idle : PlaylistShareState
    data object Loading : PlaylistShareState
    data class Done(val url: String) : PlaylistShareState
    data class Error(val message: String) : PlaylistShareState
}

class PlaylistsViewModel(private val settingsRepo: SettingsRepository) : ViewModel() {

    private val _state = MutableStateFlow<PlaylistsState>(PlaylistsState.Loading)
    val state: StateFlow<PlaylistsState> = _state

    private val _shareState = MutableStateFlow<PlaylistShareState>(PlaylistShareState.Idle)
    val shareState: StateFlow<PlaylistShareState> = _shareState

    /** The load in progress. A newer one replaces it: finishing late, it would put back a
     *  playlist deleted since. */
    private var loadJob: Job? = null

    init { load() }

    /**
     * Back from a playlist, which may have been renamed or have gained songs. [silent]
     * keeps the current list on screen meanwhile. Does nothing on first entry: [load] is
     * already running then.
     */
    fun refreshOnReturn(silent: Boolean) {
        if (_state.value is PlaylistsState.Ready) load(silent)
    }

    fun load(silent: Boolean = false) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (!silent) _state.update { PlaylistsState.Loading }
            val settings = settingsRepo.settings.first()
            if (!settings.isConfigured) {
                _state.update { PlaylistsState.Error("Server not configured") }
                return@launch
            }
            val token = VelvetSession.ensureToken(settings) ?: run {
                _state.update { PlaylistsState.Error("Not authenticated — open Settings") }
                return@launch
            }
            val repo = VelvetRepository(VelvetClient.build(settings.serverUrl))
            val r = repo.getPlaylists(token)
            // The repository turns a cancellation into an ordinary error.
            ensureActive()
            when (r) {
                is Result.Error -> if (_state.value !is PlaylistsState.Ready) _state.update { PlaylistsState.Error(r.message) }
                is Result.Success -> {
                    val before = _state.value as? PlaylistsState.Ready
                    val smart = when (val s = repo.getSmartPlaylists(token)) {
                        is Result.Success -> s.data
                        is Result.Error -> before?.smart.orEmpty()
                    }
                    ensureActive()
                    // Show list immediately with whatever getall returns
                    _state.update { PlaylistsState.Ready(r.data, smart, before?.smartCounts.orEmpty()) }
                    val counting = smart.map { playlist ->
                        async {
                            val count = repo.countSongs(token, playlist.filters)
                            if (count is Result.Success) playlist.id to minOf(count.data, playlist.limit) else null
                        }
                    }
                    // Velvet's getall stores a denormalized songCount that is NOT updated
                    // by add-song / remove-song — load each playlist in parallel to get the real count.
                    val refreshed = r.data.map { playlist ->
                        async {
                            val loaded = repo.loadPlaylist(token, playlist.name)
                            if (loaded is Result.Success)
                                playlist.copy(songCount = loaded.data.size)
                            else
                                playlist
                        }
                    }.awaitAll()
                    _state.update { PlaylistsState.Ready(refreshed, smart, counting.awaitAll().filterNotNull().toMap()) }
                }
            }
        }
    }

    fun createPlaylist(title: String) = change(R.string.playlist_error_create, newName = title) { repo, token ->
        repo.createPlaylist(token, title)
    }

    fun renamePlaylist(oldName: String, newName: String) {
        if (newName == oldName) return
        change(R.string.playlist_error_rename, newName) { repo, token ->
            repo.renamePlaylist(token, oldName, newName)
        }
    }

    fun deletePlaylist(name: String) = change(R.string.playlist_error_update) { repo, token ->
        repo.deletePlaylist(token, name)
    }

    fun deleteSmartPlaylist(id: Int) = change(R.string.playlist_error_update) { repo, token ->
        repo.deleteSmartPlaylist(token, id)
    }

    /** Run [action], tell the user if the server refuses it ([errorRes], or that [newName]
     *  is already in use), then reload the list. */
    private fun change(
        @StringRes errorRes: Int,
        newName: String? = null,
        action: suspend (VelvetRepository, String) -> Result<Unit>,
    ) {
        viewModelScope.launch {
            val settings = settingsRepo.settings.first()
            val token = VelvetSession.ensureToken(settings)
            val result = token?.let { action(VelvetRepository(VelvetClient.build(settings.serverUrl)), it) }
            if (result is Result.Error && result.code == VelvetRepository.NAME_TAKEN && newName != null) {
                UserMessages.show(R.string.playlist_name_taken, newName)
            } else if (result !is Result.Success) {
                UserMessages.show(errorRes)
            }
            load()
        }
    }

    fun sharePlaylist(name: String, expiryDays: Int?) = share { repo, token ->
        repo.sharePlaylist(token, name, expiryDays)
    }

    fun shareSmartPlaylist(playlist: SmartPlaylist, expiryDays: Int?) = share { repo, token ->
        repo.shareSmartPlaylist(token, playlist, expiryDays)
    }

    private fun share(action: suspend (VelvetRepository, String) -> Result<String>) {
        viewModelScope.launch {
            _shareState.update { PlaylistShareState.Loading }
            val settings = settingsRepo.settings.first()
            if (!settings.isConfigured) {
                _shareState.update { PlaylistShareState.Error("Server not configured") }
                return@launch
            }
            val token = VelvetSession.ensureToken(settings) ?: run {
                _shareState.update { PlaylistShareState.Error("Not authenticated") }
                return@launch
            }
            val repo = VelvetRepository(VelvetClient.build(settings.serverUrl))
            when (val r = action(repo, token)) {
                is Result.Success -> {
                    val url = "${settings.serverUrl.trimEnd('/')}/shared/${r.data}"
                    _shareState.update { PlaylistShareState.Done(url) }
                }
                is Result.Error -> _shareState.update { PlaylistShareState.Error(r.message) }
            }
        }
    }

    fun clearShareState() { _shareState.update { PlaylistShareState.Idle } }
}

class PlaylistsViewModelFactory(
    private val settingsRepo: SettingsRepository
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return PlaylistsViewModel(settingsRepo) as T
    }
}
