package com.tiritibambix.sharesonic.ui.autodj

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.data.AutoDjSync
import com.tiritibambix.sharesonic.data.VelvetRepository
import com.tiritibambix.sharesonic.data.Result
import com.tiritibambix.sharesonic.data.api.VelvetClient
import com.tiritibambix.sharesonic.data.settings.AutoDjSettings
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import com.tiritibambix.sharesonic.utils.UserMessages
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class AutoDjSettingsViewModel(
    private val settingsRepo: SettingsRepository
) : ViewModel() {

    private val _settings = MutableStateFlow(AutoDjSettings())
    val settings: StateFlow<AutoDjSettings> = _settings

    /**
     * Available library virtual paths (vpaths) from the last successful connection test.
     * Populated immediately from DataStore; falls back to a live file-explorer query
     * if not yet stored.
     */
    private val _availableVpaths = MutableStateFlow<List<String>>(emptyList())
    val availableVpaths: StateFlow<List<String>> = _availableVpaths

    /**
     * False only when the server says its similar-artists source (ListenBrainz /
     * TIDAL / Last.fm, chosen by the admin) is Off or unconfigured. Unknown (offline,
     * older server) counts as available so the switch is never disabled by a guess.
     */
    private val _similarAvailable = MutableStateFlow(true)
    val similarAvailable: StateFlow<Boolean> = _similarAvailable

    init {
        viewModelScope.launch {
            val s = settingsRepo.settings.first()
            if (s.isConfigured && s.jwtToken.isNotEmpty()) {
                val available = VelvetRepository(VelvetClient.build(s.serverUrl))
                    .isSimilarArtistsAvailable(s.jwtToken)
                _similarAvailable.update { available != false }
            }
        }
        viewModelScope.launch {
            settingsRepo.autoDjSettings.collect { s -> _settings.update { s } }
        }
        viewModelScope.launch {
            settingsRepo.vpaths.collect { stored ->
                if (stored.isNotEmpty()) {
                    _availableVpaths.update { stored }
                } else {
                    // Vpaths not yet stored — fetch from the server and persist them
                    val s = settingsRepo.settings.first()
                    if (s.isConfigured && s.jwtToken.isNotEmpty()) {
                        val velvet = VelvetRepository(VelvetClient.build(s.serverUrl))
                        val resp = velvet.fileExplorer(s.jwtToken, "")
                        if (resp is Result.Success && resp.data.directories.isNotEmpty()) {
                            val vpaths = resp.data.directories.map { it.name }
                            _availableVpaths.update { vpaths }
                            settingsRepo.saveVpaths(vpaths)
                        }
                    }
                }
            }
        }
    }

    // ── Shared with the server ────────────────────────────────────────────────

    /** The settings are the same as on the server rather than this device's own. */
    val synced: StateFlow<Boolean> =
        settingsRepo.autoDjSync.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** The server's settings, when they differ from the ones here and the user has to say
     *  which to keep before sharing starts. */
    private val _serverChoice = MutableStateFlow<AutoDjSettings?>(null)
    val serverChoice: StateFlow<AutoDjSettings?> = _serverChoice

    private var syncJob: Job? = null

    /** Called each time the settings are shown: take what was changed on another device. */
    fun refreshFromServer() {
        viewModelScope.launch { AutoDjSync.sync(settingsRepo) }
    }

    fun setSynced(on: Boolean) {
        syncJob?.cancel()
        syncJob = viewModelScope.launch {
            if (!on) {
                settingsRepo.stopAutoDjSync()
                return@launch
            }
            val there = AutoDjSync.serverSettings(settingsRepo)
            when (there) {
                null -> UserMessages.show(R.string.autodj_sync_failed)
                settingsRepo.autoDjSettings.first() -> AutoDjSync.start(settingsRepo, null)
                else -> _serverChoice.value = there
            }
        }
    }

    /** Start sharing with the server's settings, or with the ones here. */
    fun startSync(useServer: Boolean) {
        val there = _serverChoice.value ?: return
        _serverChoice.value = null
        viewModelScope.launch { AutoDjSync.start(settingsRepo, there.takeIf { useServer }) }
    }

    /** Neither: the settings stay this device's own. */
    fun dismissServerChoice() {
        _serverChoice.value = null
    }

    // ── Individual setters — each one persists immediately ────────────────────

    fun setUseBpm(value: Boolean) = update { it.copy(useBpm = value) }
    fun setBpmTightRange(value: Int) = update { it.copy(bpmTightRange = value) }
    fun setUseHarmonicMixing(value: Boolean) = update { it.copy(useHarmonicMixing = value) }
    fun setUseSimilarArtists(value: Boolean) = update { it.copy(useSimilarArtists = value) }
    fun setArtistCooldown(value: Int) = update { it.copy(artistCooldown = value.coerceIn(1, 10)) }
    fun setGenreMode(value: String) = update { it.copy(genreMode = value) }
    fun setGenres(value: List<String>) = update { it.copy(genres = value) }
    fun setMinRating(value: Int) = update { it.copy(minRating = value.coerceIn(0, 5)) }
    fun setCrossfadeDuration(value: Int) = update { it.copy(crossfadeDurationSec = value.coerceIn(0, 12)) }
    fun setSourceFolders(value: List<String>) = update { it.copy(sourceFolders = value) }
    fun setKeywordFilterEnabled(value: Boolean) = update { it.copy(keywordFilterEnabled = value) }
    fun setKeywordFilterWords(value: List<String>) = update { it.copy(keywordFilterWords = value) }

    fun setDurationFilterEnabled(value: Boolean) = update { it.copy(durationFilterEnabled = value) }
    fun setMinDurationSec(value: Int) = update { it.copy(minDurationSec = value.coerceAtLeast(0)) }
    fun setMaxDurationSec(value: Int) = update { it.copy(maxDurationSec = value.coerceAtLeast(0)) }
    fun setAllowUnknownDuration(value: Boolean) = update { it.copy(allowUnknownDuration = value) }
    fun setReportPlays(value: Boolean) = update { it.copy(reportPlays = value) }

    private fun update(transform: (AutoDjSettings) -> AutoDjSettings) {
        _settings.update(transform)
        viewModelScope.launch {
            settingsRepo.saveAutoDjSettings(_settings.first())
            AutoDjSync.settingsChanged(settingsRepo)
        }
    }
}

class AutoDjSettingsViewModelFactory(
    private val context: Context
) : ViewModelProvider.Factory {
    private val settingsRepo = SettingsRepository(context)
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return AutoDjSettingsViewModel(settingsRepo) as T
    }
}
