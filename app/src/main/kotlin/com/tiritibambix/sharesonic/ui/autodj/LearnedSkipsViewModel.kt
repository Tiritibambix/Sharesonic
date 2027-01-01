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
import com.tiritibambix.sharesonic.data.settings.SkipLearning
import com.tiritibambix.sharesonic.utils.UserMessages
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface LearnedSkipsState {
    data object Loading : LearnedSkipsState

    /** [reportPlays] off: Velvet isn't told about the skips made in this app. */
    data class Ready(
        val learned: LearnedSkipsResponse,
        val reportPlays: Boolean,
        val learning: SkipLearning,
    ) : LearnedSkipsState

    /** [message] null: this version of Velvet doesn't offer the list. */
    data class Error(val message: String?) : LearnedSkipsState
}

/** What Velvet learned from the user's quick skips of Auto-DJ picks, and how to make it forget. */
class LearnedSkipsViewModel(private val settingsRepo: SettingsRepository) : ViewModel() {

    private val _state = MutableStateFlow<LearnedSkipsState>(LearnedSkipsState.Loading)
    val state: StateFlow<LearnedSkipsState> = _state

    /** One change of the switches at a time, in the order they were made. */
    private val learningLock = Mutex()

    init {
        load()
    }

    fun load() {
        _state.update { LearnedSkipsState.Loading }
        viewModelScope.launch {
            val result = withVelvet { velvet, token -> velvet.getLearnedSkips(token) }
            // The switches must show what the server has: without them, no screen.
            val prefs = withVelvet { velvet, token -> velvet.getUserPrefs(token) }
            val reportPlays = settingsRepo.autoDjSettings.first().reportPlays
            _state.update {
                when {
                    result is Result.Error ->
                        LearnedSkipsState.Error(result.message.takeIf { result.code != 404 })
                    prefs is Result.Error -> LearnedSkipsState.Error(prefs.message)
                    result is Result.Success && prefs is Result.Success ->
                        LearnedSkipsState.Ready(result.data, reportPlays, SkipLearning.from(prefs.data))
                    else -> it
                }
            }
        }
    }

    /** Choose what skips count against. The list then only holds what is still learned from. */
    fun setLearning(learning: SkipLearning) {
        _state.update { if (it is LearnedSkipsState.Ready) it.copy(learning = learning) else it }
        viewModelScope.launch {
            learningLock.withLock {
                val saved = withVelvet { velvet, token -> velvet.saveUserPrefs(token, learning.toServerPrefs()) }
                if (saved is Result.Error) {
                    UserMessages.show(R.string.autodj_learn_error)
                    load()
                    return@withLock
                }
                val learned = withVelvet { velvet, token -> velvet.getLearnedSkips(token) }
                if (learned is Result.Success) _state.update {
                    if (it is LearnedSkipsState.Ready) it.copy(learned = learned.data) else it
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
