package com.tiritibambix.sharesonic.ui.stats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tiritibambix.sharesonic.data.Result
import com.tiritibambix.sharesonic.data.VelvetRepository
import com.tiritibambix.sharesonic.data.VelvetSession
import com.tiritibambix.sharesonic.data.api.VelvetClient
import com.tiritibambix.sharesonic.data.api.models.EntryDto
import com.tiritibambix.sharesonic.data.api.models.StatsSong
import com.tiritibambix.sharesonic.data.api.models.StatsResponse
import com.tiritibambix.sharesonic.data.settings.ServerSettings
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** [apiName] is the server's name for the period. */
enum class StatsPeriod(val apiName: String) { WEEK("weekly"), MONTH("monthly"), YEAR("yearly") }

data class StatsState(
    val period: StatsPeriod = StatsPeriod.MONTH,
    /** 0 = the current week / month / year, -1 = the one before, and so on. */
    val offset: Int = 0,
    val loading: Boolean = true,
    val stats: StatsResponse? = null,
    val error: String? = null,
    /** Off: what is played in this app isn't counted. */
    val reportPlays: Boolean = true,
) {
    /**
     * First day of the period. The server's answer decides once it is there (its clock may
     * be in another time zone): noon of its first day falls on the same date here.
     */
    val start: LocalDate
        get() = stats?.fromMs?.takeIf { it > 0 }
            ?.let { Instant.ofEpochMilli(it + 12 * 3_600_000L).atZone(ZoneId.systemDefault()).toLocalDate() }
            ?: LocalDate.now().let {
                when (period) {
                    StatsPeriod.WEEK -> it.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusWeeks(offset.toLong())
                    StatsPeriod.MONTH -> it.withDayOfMonth(1).plusMonths(offset.toLong())
                    StatsPeriod.YEAR -> it.withDayOfYear(1).plusYears(offset.toLong())
                }
            }
}

/** The user's listening statistics, computed by Velvet from every play reported to it. */
class StatsViewModel(private val settingsRepo: SettingsRepository) : ViewModel() {

    private val _state = MutableStateFlow(StatsState())
    val state: StateFlow<StatsState> = _state

    /** Server and token the cover URLs are built with. */
    private val _session = MutableStateFlow<ServerSettings?>(null)
    val session: StateFlow<ServerSettings?> = _session

    /** Songs of the artist opened from the page, for the track list shown on top of it. */
    private val _artistSongs = MutableStateFlow<List<EntryDto>>(emptyList())
    val artistSongs: StateFlow<List<EntryDto>> = _artistSongs

    private var loadJob: Job? = null

    init {
        load()
    }

    fun setPeriod(period: StatsPeriod) {
        if (period == _state.value.period) return
        _state.update { it.copy(period = period, offset = 0) }
        load()
    }

    /** Move by [step] periods; never past the current one, nor further back than the server goes. */
    fun move(step: Int) {
        val offset = (_state.value.offset + step).coerceIn(OLDEST, 0)
        if (offset == _state.value.offset) return
        _state.update { it.copy(offset = offset) }
        load()
    }

    fun load() {
        loadJob?.cancel()
        _state.update { it.copy(loading = true, stats = null, error = null) }
        loadJob = viewModelScope.launch {
            val reportPlays = settingsRepo.autoDjSettings.first().reportPlays
            val asked = _state.value
            val result = withVelvet { velvet, token ->
                velvet.getStats(token, asked.period.apiName, asked.offset)
            }
            _state.update {
                it.copy(
                    loading = false,
                    stats = (result as? Result.Success)?.data,
                    error = (result as? Result.Error)?.message,
                    reportPlays = reportPlays,
                )
            }
        }
    }

    /** Fetch the songs of [artist] into [artistSongs]. False when there are none to show. */
    suspend fun openArtist(artist: String): Boolean {
        val result = withVelvet { velvet, token -> velvet.songsOfArtist(token, artist) }
        val songs = (result as? Result.Success)?.data.orEmpty()
        if (songs.isNotEmpty()) _artistSongs.value = songs
        return songs.isNotEmpty()
    }

    /** The playable track behind a line of the statistics, null if it can't be found. */
    suspend fun findSong(song: StatsSong): EntryDto? {
        val artist = song.artist ?: return null
        val result = withVelvet { velvet, token -> velvet.findSongByHash(token, artist, song.hash) }
        return (result as? Result.Success)?.data
    }

    private suspend fun <T> withVelvet(call: suspend (VelvetRepository, String) -> Result<T>): Result<T> {
        val settings = settingsRepo.settings.first()
        val token = VelvetSession.ensureToken(settings) ?: return Result.Error("Authentication failed")
        _session.value = settings.copy(jwtToken = token)
        return call(VelvetRepository(VelvetClient.build(settings.serverUrl)), token)
    }

    private companion object {
        /** Furthest offset the server accepts. */
        const val OLDEST = -260
    }
}

class StatsViewModelFactory(private val repo: SettingsRepository) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return StatsViewModel(repo) as T
    }
}
