package com.tiritibambix.sharesonic.data

import com.tiritibambix.sharesonic.data.api.VelvetClient
import com.tiritibambix.sharesonic.data.settings.AutoDjSettings
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import com.tiritibambix.sharesonic.data.settings.toServerPrefs
import com.tiritibambix.sharesonic.data.settings.withServerPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps the Auto-DJ settings the same here and on the Velvet server, when the user asked for
 * it ([SettingsRepository.autoDjSync]). The last change wins. One made here is marked until
 * the server has it, so a change made offline is sent later rather than replaced.
 *
 * Process-wide: a change must reach the server even if its screen was closed right after.
 */
object AutoDjSync {

    /** A few changes in a row (a slider, a list being typed) make one request. */
    private const val PUSH_DELAY_MS = 1_500L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lock = Mutex()
    private var pushJob: Job? = null

    private val _revision = MutableStateFlow(0)

    /** Goes up each time the server's settings replaced the ones here. */
    val revision: StateFlow<Int> = _revision

    /** The settings here were changed and saved. Main thread. */
    fun settingsChanged(repo: SettingsRepository) {
        pushJob?.cancel()
        pushJob = scope.launch {
            delay(PUSH_DELAY_MS)
            sync(repo)
        }
    }

    /** Send what was changed here, or else take what was changed elsewhere. Does nothing
     *  while the option is off; a failure is made up for the next time. */
    suspend fun sync(repo: SettingsRepository) {
        lock.withLock { sendOrTake(repo) }
    }

    private suspend fun sendOrTake(repo: SettingsRepository) {
        if (!repo.autoDjSync.first()) return
        val (velvet, token) = connect(repo) ?: return
        val libraries = repo.vpaths.first()
        if (repo.autoDjSyncPending()) {
            val settings = repo.autoDjSettings.first()
            val r = velvet.saveUserPrefs(token, settings.toServerPrefs(libraries))
            if (r is Result.Success) repo.autoDjSent(settings)
            return
        }
        val r = velvet.getUserPrefs(token)
        if (r !is Result.Success) return
        val changed = repo.takeServerAutoDj { it.withServerPrefs(r.data, libraries) }
        if (changed) _revision.update { it + 1 }
    }

    /** What the settings here would become with the server's. Null when it can't be reached. */
    suspend fun serverSettings(repo: SettingsRepository): AutoDjSettings? {
        val (velvet, token) = connect(repo) ?: return null
        val r = velvet.getUserPrefs(token)
        if (r !is Result.Success) return null
        return repo.autoDjSettings.first().withServerPrefs(r.data, repo.vpaths.first())
    }

    /** Turn the option on, with [settings] in place of the ones here unless null. */
    suspend fun start(repo: SettingsRepository, settings: AutoDjSettings?) {
        repo.startAutoDjSync(settings)
        if (settings != null) _revision.update { it + 1 }
        settingsChanged(repo)
    }

    private suspend fun connect(repo: SettingsRepository): Pair<VelvetRepository, String>? {
        val settings = repo.settings.first()
        if (!settings.isConfigured) return null
        val token = VelvetSession.ensureToken(settings) ?: return null
        return VelvetRepository(VelvetClient.build(settings.serverUrl)) to token
    }
}
