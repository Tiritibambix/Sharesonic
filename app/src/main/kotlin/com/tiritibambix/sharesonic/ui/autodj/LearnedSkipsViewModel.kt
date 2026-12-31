package com.tiritibambix.sharesonic.ui.autodj

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.data.Result
import com.tiritibambix.sharesonic.data.VelvetRepository
import com.tiritibambix.sharesonic.data.VelvetSession
import com.tiritibambix.sharesonic.data.api.VelvetClient
import com.tiritibambix.sharesonic.data.api.models.LearnedItem
import com.tiritibambix.sharesonic.data.api.models.LearnedKind
import com.tiritibambix.sharesonic.data.api.models.LearnedSkipsResponse
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import com.tiritibambix.sharesonic.utils.UserMessages
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface LearnedSkipsState {
    data object Loading : LearnedSkipsState

    /** [reportPlays] off: Velvet isn't told about the skips made in this app. */
    data class Ready(val learned: LearnedSkipsResponse, val reportPlays: Boolean) : LearnedSkipsState

    /** [message] null: this version of Velvet doesn't offer the list. */
    data class Error(val message: String?) : LearnedSkipsState
}

/** What Velvet learned from the user's quick skips of Auto-DJ picks, and how to make it forget. */
class LearnedSkipsViewModel(private val settingsRepo: SettingsRepository) : ViewModel() {

    private val _state = MutableStateFlow<LearnedSkipsState>(LearnedSkipsState.Loading)
    val state: StateFlow<LearnedSkipsState> = _state

    init {
        load()
    }

    fun load() {
        _state.update { LearnedSkipsState.Loading }
        viewModelScope.launch {
            val result = withVelvet { velvet, token -> velvet.getLearnedSkips(token) }
            val reportPlays = settingsRepo.autoDjSettings.first().reportPlays
            _state.update {
                when (result) {
                    is Result.Success -> LearnedSkipsState.Ready(result.data, reportPlays)
                    is Result.Error -> LearnedSkipsState.Error(result.message.takeIf { result.code != 404 })
                }
            }
        }
    }

    /** Forget one entry. It leaves the list at once; if the server refuses, the list is reloaded. */
    fun forget(kind: LearnedKind, item: LearnedItem) {
        _state.update {
            if (it is LearnedSkipsState.Ready) it.copy(learned = it.learned.without(kind, item.key)) else it
        }
        change { velvet, token -> velvet.forgetLearnedSkip(token, kind, item.key) }
    }

    fun forgetAll() {
        _state.update {
            if (it is LearnedSkipsState.Ready) it.copy(learned = LearnedSkipsResponse()) else it
        }
        change { velvet, token -> velvet.forgetAllLearnedSkips(token) }
    }

    private fun change(call: suspend (VelvetRepository, String) -> Result<Unit>) {
        viewModelScope.launch {
            if (withVelvet(call) is Result.Error) {
                UserMessages.show(R.string.autodj_learned_error)
                load()
            }
        }
    }

    private suspend fun <T> withVelvet(call: suspend (VelvetRepository, String) -> Result<T>): Result<T> {
        val settings = settingsRepo.settings.first()
        val token = VelvetSession.ensureToken(settings) ?: return Result.Error("Authentication failed")
        return call(VelvetRepository(VelvetClient.build(settings.serverUrl)), token)
    }
}

private fun LearnedSkipsResponse.without(kind: LearnedKind, key: String): LearnedSkipsResponse = when (kind) {
    LearnedKind.SONG -> copy(songs = songs.filterNot { it.key == key })
    LearnedKind.ARTIST -> copy(artists = artists.filterNot { it.key == key })
    LearnedKind.GENRE -> copy(genres = genres.filterNot { it.key == key })
}

class LearnedSkipsViewModelFactory(private val repo: SettingsRepository) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return LearnedSkipsViewModel(repo) as T
    }
}
