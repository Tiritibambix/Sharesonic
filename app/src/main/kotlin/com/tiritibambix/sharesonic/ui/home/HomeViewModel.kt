package com.tiritibambix.sharesonic.ui.home

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tiritibambix.sharesonic.data.HomeDay
import com.tiritibambix.sharesonic.data.RecentAlbum
import com.tiritibambix.sharesonic.data.Result
import com.tiritibambix.sharesonic.data.VelvetRepository
import com.tiritibambix.sharesonic.data.VelvetSession
import com.tiritibambix.sharesonic.data.api.VelvetClient
import com.tiritibambix.sharesonic.data.api.models.EntryDto
import com.tiritibambix.sharesonic.data.settings.ServerSettings
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

data class HomeState(
    /** Folder tiles, or null until they are known. */
    val folders: List<EntryDto>? = null,
    /** The library whose sub-folders are in [folders]; null when they are the libraries themselves. */
    val foldersParent: EntryDto? = null,
    val username: String = "",
    val todayCount: Int = 0,
    val weekCount: Int = 0,
    val streak: Int = 0,
    val recentAlbums: List<RecentAlbum> = emptyList(),
    val continueListening: List<EntryDto> = emptyList(),
    val days: List<HomeDay> = emptyList(),
    val nostalgia: List<EntryDto> = emptyList(),
    val favourites: List<EntryDto> = emptyList(),
    /** Shown instead of the two lists above when neither has enough songs. */
    val mostPlayed: List<EntryDto> = emptyList(),
    /** Songs never played, one per album. */
    val gems: List<EntryDto> = emptyList(),
    val mixes: List<HomeMix> = emptyList(),
    /** True until the first load of the shelves is over. */
    val loading: Boolean = true,
)

/**
 * The Home screen, modelled on Velvet's own: a row of folders, then what was added lately
 * and what this user listened to. Each shelf is one request and fills in on its own; a
 * shelf that fails keeps what it showed, or stays hidden.
 *
 * The library roots come from the screen's root [com.tiritibambix.sharesonic.ui.browser.FolderBrowserViewModel],
 * which also provides the folder actions (play all, shuffle, share).
 */
class HomeViewModel(private val settingsRepo: SettingsRepository) : ViewModel() {

    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state

    /** Server and token the cover URLs are built with. */
    private val _session = MutableStateFlow<ServerSettings?>(null)
    val session: StateFlow<ServerSettings?> = _session

    private var loadJob: Job? = null
    private var loadedAtMs = 0L

    private var picksJob: Job? = null
    private var picksAtMs = 0L

    /**
     * Reload the shelves unless they are recent. Called each time the screen shows, so
     * that coming back after listening to something brings "Continue listening" up to date.
     */
    fun refreshIfStale() {
        if (loadJob?.isActive == true) return
        if (loadedAtMs != 0L && SystemClock.elapsedRealtime() - loadedAtMs < STALE_MS) return
        refresh()
    }

    fun refresh() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val settings = settingsRepo.settings.first()
            _state.update { it.copy(username = settings.username) }
            val token = if (settings.isConfigured) VelvetSession.ensureToken(settings) else null
            if (token == null) {
                // The folder row reports the sign-in problem (root browser's state).
                _state.update { it.copy(loading = false) }
                return@launch
            }
            _session.value = settings.copy(jwtToken = token)
            val velvet = VelvetRepository(VelvetClient.build(settings.serverUrl))
            refreshPicks(velvet, token)
            coroutineScope {
                launch { loadRecentAlbums(velvet, token) }
                launch { loadContinueListening(velvet, token) }
                launch { loadSummary(velvet, token) }
                launch { loadMostPlayed(velvet, token) }
            }
            loadedAtMs = SystemClock.elapsedRealtime()
            _state.update { it.copy(loading = false) }
        }
    }

    private suspend fun loadRecentAlbums(velvet: VelvetRepository, token: String) {
        val r = velvet.recentAlbums(token, RECENT_FILES)
        if (r is Result.Success) _state.update { it.copy(recentAlbums = r.data.take(SHELF_SIZE)) }
    }

    /** The latest plays, one song per album. */
    private suspend fun loadContinueListening(velvet: VelvetRepository, token: String) {
        val r = velvet.recentlyPlayed(token, RECENT_PLAYS)
        if (r !is Result.Success) return
        val songs = r.data
            .distinctBy { it.artist.orEmpty() to (it.album?.takeIf(String::isNotBlank) ?: it.id.substringBeforeLast('/')) }
            .take(SHELF_SIZE)
        _state.update { it.copy(continueListening = songs) }
    }

    private suspend fun loadSummary(velvet: VelvetRepository, token: String) {
        val r = velvet.homeSummary(token)
        if (r !is Result.Success) return
        _state.update {
            it.copy(
                todayCount = r.data.todayCount,
                weekCount = r.data.weekCount,
                streak = r.data.streak,
                days = r.data.days,
            )
        }
    }

    /** The most played songs, split between older releases and the rest. */
    private suspend fun loadMostPlayed(velvet: VelvetRepository, token: String) {
        val r = velvet.mostPlayed(token, MOST_PLAYED)
        if (r !is Result.Success) return
        val cutoff = LocalDate.now().year - NOSTALGIA_YEARS
        val (old, recent) = r.data.partition { song -> (song.year ?: 0) in 1 until cutoff }
        val nostalgia = old.takeIf { it.size >= MIN_SPLIT }.orEmpty()
        val favourites = recent.takeIf { it.size >= MIN_SPLIT }.orEmpty()
        _state.update {
            it.copy(
                nostalgia = nostalgia.take(SHELF_SIZE),
                favourites = favourites.take(SHELF_SIZE),
                mostPlayed = if (nostalgia.isEmpty() && favourites.isEmpty()) r.data.take(SHELF_SIZE) else emptyList(),
            )
        }
    }

    // ── Random picks: never played, mixes ─────────────────────────────────────

    /**
     * Renewed every hour only: picked at random, they would otherwise be replaced under the
     * user's eyes each time the screen shows. On their own, not to hold up the other shelves
     * (similar artists can take the server several seconds).
     */
    private fun refreshPicks(velvet: VelvetRepository, token: String) {
        if (picksJob?.isActive == true) return
        if (picksAtMs != 0L && SystemClock.elapsedRealtime() - picksAtMs < PICKS_STALE_MS) return
        picksJob = viewModelScope.launch {
            val mixer = HomeMixer(velvet, token)
            val answered = listOf(
                async { loadGems(velvet, token) },
                async { mixer.thisHour()?.let { showMixes(MixKind.THIS_HOUR, it) } != null },
                async { loadPlayedMixes(mixer) },
            ).awaitAll()
            // After a failure, try again the next time the screen shows.
            if (answered.all { it }) picksAtMs = SystemClock.elapsedRealtime()
        }
    }

    private suspend fun loadGems(velvet: VelvetRepository, token: String): Boolean {
        val r = velvet.neverPlayed(token, GEMS_ASKED)
        if (r !is Result.Success) return false
        val songs = r.data.distinctBy { it.id.substringBeforeLast('/') }.take(SHELF_SIZE)
        _state.update { it.copy(gems = songs) }
        return true
    }

    private suspend fun loadPlayedMixes(mixer: HomeMixer): Boolean {
        val played = mixer.playCounts() ?: return false
        showMixes(MixKind.FORGOTTEN, mixer.forgotten(played))
        mixer.because(played) { showMixes(MixKind.BECAUSE, it) }
        return true
    }

    private fun showMixes(kind: MixKind, mixes: List<HomeMix>) {
        _state.update { s -> s.copy(mixes = (s.mixes.filter { it.kind != kind } + mixes).sortedBy { it.kind }) }
    }

    // ── Folder row ────────────────────────────────────────────────────────────

    private var folderJob: Job? = null

    /**
     * Fill the folder row from the library roots. With a single root the row would hold
     * one tile, so its sub-folders are shown instead.
     */
    fun setRoots(roots: List<EntryDto>) {
        folderJob?.cancel()
        folderJob = viewModelScope.launch {
            val only = roots.singleOrNull()
            val children = only?.let { subFolders(it) }.orEmpty()
            _state.update {
                if (children.isEmpty()) it.copy(folders = roots, foldersParent = null)
                else it.copy(folders = children, foldersParent = only)
            }
        }
    }

    private suspend fun subFolders(root: EntryDto): List<EntryDto> {
        val settings = settingsRepo.settings.first()
        val token = VelvetSession.ensureToken(settings) ?: return emptyList()
        val velvet = VelvetRepository(VelvetClient.build(settings.serverUrl))
        val r = velvet.fileExplorer(token, root.id)
        return if (r is Result.Success) velvet.toEntries(r.data, root.id).filter { it.isDir } else emptyList()
    }

    companion object {
        /** Longest shelf. */
        private const val SHELF_SIZE = 20
        /** Files asked for to build the recent albums (an album is often 10 to 20 files). */
        private const val RECENT_FILES = 300
        /** Plays asked for before keeping one per album. */
        private const val RECENT_PLAYS = 60
        private const val MOST_PLAYED = 40
        /** Songs older than this go to the nostalgia shelf. */
        private const val NOSTALGIA_YEARS = 10
        /** Below this many songs, a "most played" half is not worth a shelf. */
        private const val MIN_SPLIT = 3
        private const val STALE_MS = 60_000L
        private const val PICKS_STALE_MS = 3_600_000L
        /** Never-played songs asked for before keeping one per album. */
        private const val GEMS_ASKED = 60
    }
}

class HomeViewModelFactory(private val repo: SettingsRepository) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return HomeViewModel(repo) as T
    }
}
