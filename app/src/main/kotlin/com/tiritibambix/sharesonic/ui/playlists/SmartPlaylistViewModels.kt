package com.tiritibambix.sharesonic.ui.playlists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.data.Result
import com.tiritibambix.sharesonic.data.VelvetRepository
import com.tiritibambix.sharesonic.data.VelvetSession
import com.tiritibambix.sharesonic.data.api.VelvetClient
import com.tiritibambix.sharesonic.data.api.models.EntryDto
import com.tiritibambix.sharesonic.data.api.models.GenreCount
import com.tiritibambix.sharesonic.data.api.models.SmartPlaylist
import com.tiritibambix.sharesonic.data.api.models.SongFilters
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import com.tiritibambix.sharesonic.utils.UserMessages
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private suspend fun <T> SettingsRepository.withVelvet(
    call: suspend (VelvetRepository, String) -> Result<T>
): Result<T> {
    val account = settings.first()
    val token = VelvetSession.ensureToken(account) ?: return Result.Error("Authentication failed")
    return call(VelvetRepository(VelvetClient.build(account.serverUrl)), token)
}

/** The automatic playlist [id], as saved on the server. */
private suspend fun VelvetRepository.smartPlaylist(token: String, id: Int): Result<SmartPlaylist> =
    when (val r = getSmartPlaylists(token)) {
        is Result.Error -> r
        is Result.Success -> r.data.firstOrNull { it.id == id }?.let { Result.Success(it) }
            ?: Result.Error("This playlist no longer exists")
    }

// ── Songs of a playlist ───────────────────────────────────────────────────────

data class SmartPlaylistState(
    val name: String = "",
    /** Null until they are loaded. */
    val songs: List<EntryDto>? = null,
    val error: String? = null,
)

/** Songs matching an automatic playlist right now: the server looks them up on every [load]. */
class SmartPlaylistViewModel(
    private val settingsRepo: SettingsRepository,
    private val id: Int,
) : ViewModel() {

    private val _state = MutableStateFlow(SmartPlaylistState())
    val state: StateFlow<SmartPlaylistState> = _state

    private var loadJob: Job? = null

    /** Called each time the screen shows. Songs already on screen stay there meanwhile. */
    fun load() {
        loadJob?.cancel()
        _state.update { it.copy(error = null) }
        loadJob = viewModelScope.launch {
            val result = settingsRepo.withVelvet { velvet, token ->
                when (val found = velvet.smartPlaylist(token, id)) {
                    is Result.Error -> found
                    is Result.Success -> {
                        _state.update { it.copy(name = found.data.name) }
                        velvet.runSmartPlaylist(token, found.data)
                    }
                }
            }
            _state.update {
                when (result) {
                    is Result.Success -> it.copy(songs = result.data)
                    is Result.Error -> it.copy(error = result.message)
                }
            }
        }
    }
}

class SmartPlaylistViewModelFactory(
    private val repo: SettingsRepository,
    private val id: Int,
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return SmartPlaylistViewModel(repo, id) as T
    }
}

// ── Rules of a playlist ───────────────────────────────────────────────────────

data class SmartPlaylistEditState(
    val playlist: SmartPlaylist = SmartPlaylist(),
    /** The year fields as typed: a year counts once it has its four digits. */
    val yearFrom: String = "",
    val yearTo: String = "",
    /** The playlist being changed is on its way. */
    val loading: Boolean = false,
    val error: String? = null,
    /** Every genre of the library, the most frequent first. Null until loaded. */
    val genres: List<GenreCount>? = null,
    val genresError: String? = null,
    /** Songs matching the rules, null while counting. */
    val matches: Int? = null,
    val saving: Boolean = false,
    /** Set once saved: the id of the playlist. */
    val savedId: Int? = null,
)

/** Creates an automatic playlist ([id] = 0) or changes the rules of an existing one. */
class SmartPlaylistEditViewModel(
    private val settingsRepo: SettingsRepository,
    private val id: Int,
) : ViewModel() {

    private val _state = MutableStateFlow(SmartPlaylistEditState(loading = id != 0))
    val state: StateFlow<SmartPlaylistEditState> = _state

    private var countJob: Job? = null
    private var genresJob: Job? = null

    init {
        if (id == 0) count() else load()
        loadGenres()
    }

    fun load() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            when (val r = settingsRepo.withVelvet { velvet, token -> velvet.smartPlaylist(token, id) }) {
                is Result.Error -> _state.update { it.copy(loading = false, error = r.message) }
                is Result.Success -> {
                    val filters = r.data.filters
                    _state.update {
                        it.copy(
                            playlist = r.data,
                            yearFrom = filters.yearFrom?.toString().orEmpty(),
                            yearTo = filters.yearTo?.toString().orEmpty(),
                            loading = false,
                        )
                    }
                    count()
                }
            }
        }
    }

    /** Does nothing once the genres are there. */
    fun loadGenres() {
        if (_state.value.genres != null || genresJob?.isActive == true) return
        _state.update { it.copy(genresError = null) }
        genresJob = viewModelScope.launch {
            val r = settingsRepo.withVelvet { velvet, token -> velvet.getGenres(token) }
            _state.update {
                when (r) {
                    is Result.Success -> it.copy(genres = r.data)
                    is Result.Error -> it.copy(genresError = r.message)
                }
            }
        }
    }

    fun setName(name: String) = _state.update { it.copy(playlist = it.playlist.copy(name = name)) }

    fun setLimit(limit: Int) = _state.update { it.copy(playlist = it.playlist.copy(limit = limit)) }

    fun setSort(sort: String) = _state.update {
        // "Fresh picks" of the web player means a random order whatever the sort says.
        it.copy(playlist = it.playlist.copy(sort = sort, filters = it.playlist.filters.copy(freshPicks = false)))
    }

    fun setGenres(genres: List<String>) = changeFilters { it.copy(genres = genres) }

    /** [stars] from 0 (any) to 5. */
    fun setMinRating(stars: Int) = changeFilters { it.copy(minRating = stars * 2) }

    fun setArtist(text: String) = changeFilters { it.copy(artistSearch = text.take(200)) }

    fun setPlayedStatus(status: String) = changeFilters { it.copy(playedStatus = status, minPlayCount = 0) }

    fun setYears(from: String, to: String) {
        val typedFrom = from.filter(Char::isDigit).take(4)
        val typedTo = to.filter(Char::isDigit).take(4)
        _state.update { it.copy(yearFrom = typedFrom, yearTo = typedTo) }
        val first = typedFrom.toYear()
        val last = typedTo.toYear()
        val swapped = first != null && last != null && first > last
        changeFilters { it.copy(yearFrom = if (swapped) last else first, yearTo = if (swapped) first else last) }
    }

    private fun String.toYear(): Int? = toIntOrNull()?.takeIf { it in 1000..9999 }

    private fun changeFilters(change: (SongFilters) -> SongFilters) {
        val before = _state.value.playlist.filters
        _state.update { it.copy(playlist = it.playlist.copy(filters = change(it.playlist.filters))) }
        if (_state.value.playlist.filters != before) count()
    }

    /** Count the matching songs, once the user stops changing the rules. */
    private fun count() {
        countJob?.cancel()
        _state.update { it.copy(matches = null) }
        countJob = viewModelScope.launch {
            delay(COUNT_DELAY_MS)
            val filters = _state.value.playlist.filters
            val r = settingsRepo.withVelvet { velvet, token -> velvet.countSongs(token, filters) }
            if (r is Result.Success) _state.update { it.copy(matches = r.data) }
        }
    }

    fun save() {
        val playlist = _state.value.playlist.let { it.copy(name = it.name.trim()) }
        if (_state.value.saving) return
        if (playlist.name.isEmpty()) {
            UserMessages.show(R.string.smart_name_needed)
            return
        }
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            val r = settingsRepo.withVelvet { velvet, token -> velvet.saveSmartPlaylist(token, playlist) }
            when {
                r is Result.Success -> _state.update { it.copy(savedId = r.data) }
                r is Result.Error && r.code == VelvetRepository.SMART_NAME_TAKEN ->
                    UserMessages.show(R.string.playlist_name_taken, playlist.name)
                else -> UserMessages.show(
                    if (id == 0) R.string.playlist_error_create else R.string.playlist_error_update
                )
            }
            _state.update { it.copy(saving = false) }
        }
    }

    private companion object {
        const val COUNT_DELAY_MS = 400L
    }
}

class SmartPlaylistEditViewModelFactory(
    private val repo: SettingsRepository,
    private val id: Int,
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return SmartPlaylistEditViewModel(repo, id) as T
    }
}
