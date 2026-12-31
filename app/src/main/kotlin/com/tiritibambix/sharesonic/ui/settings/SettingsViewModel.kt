package com.tiritibambix.sharesonic.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tiritibambix.sharesonic.data.PairPoll
import com.tiritibambix.sharesonic.data.VelvetRepository
import com.tiritibambix.sharesonic.data.VelvetSession
import com.tiritibambix.sharesonic.data.Result
import com.tiritibambix.sharesonic.data.api.VelvetClient
import com.tiritibambix.sharesonic.data.settings.AppTheme
import com.tiritibambix.sharesonic.data.settings.ServerSettings
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

sealed interface ConnectionState {
    data object Idle : ConnectionState
    data object Testing : ConnectionState
    data object Success : ConnectionState
    data class Failure(val message: String) : ConnectionState
}

/**
 * Cross-device sign-in: this device shows a short code, a device already signed
 * in approves it, and the session lands here. Spares anyone typing a password
 * with a TV remote.
 */
sealed interface PairingState {
    data object Idle : PairingState
    data object Starting : PairingState
    /** Showing [code] and polling. */
    data class Waiting(val code: String) : PairingState
    /** Approved and saved; the caller navigates on. */
    data object Approved : PairingState
    data class Failure(val message: String) : PairingState
}

class SettingsViewModel(private val repo: SettingsRepository) : ViewModel() {

    val settings: StateFlow<ServerSettings> = repo.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, ServerSettings())

    /** Selected visual theme — one of [AppTheme]'s five entries. */
    val appTheme: StateFlow<AppTheme> = repo.appTheme
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppTheme.VELVET)

    /** User-picked accent override as ARGB int; null = current theme's built-in primary. */
    val accentColor: StateFlow<Int?> = repo.accentColor
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** When true, the accent follows the current track's artwork (overrides [accentColor]). */
    val accentDynamic: StateFlow<Boolean> = repo.accentDynamic
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** UI language as a BCP-47 tag. "" means follow the system locale. */
    val appLanguage: StateFlow<String> = repo.appLanguage
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    init {
        // On boot, refresh the stored JWT so it stays signed by the current server secret.
        // Silently ignored on failure — a refused token is renewed on the next call (VelvetSession).
        viewModelScope.launch {
            val s = repo.settings.first()
            if (s.isConfigured && s.jwtToken.isNotEmpty()) {
                val mstr = VelvetRepository(VelvetClient.build(s.serverUrl))
                val result = mstr.refreshToken(s.jwtToken)
                if (result is Result.Success) repo.saveSession(s, result.data)
            }
        }
    }

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Idle)
    val connectionState: StateFlow<ConnectionState> = _connectionState

    /** Session of a successful test for an account that isn't saved yet: [save] uses it
     *  only if the saved account is exactly the tested one. */
    private class TestedSession(val account: ServerSettings, val vpaths: List<String>)
    private var tested: TestedSession? = null

    /**
     * Store the account. The current session is kept only if the account is unchanged;
     * otherwise the old token is dropped, the libraries are forgotten and the app logs
     * in to the new one (at once here, or from whichever screen asks first).
     *
     * @param onSaved Invoked once [repo.save] has actually finished writing to
     * DataStore — NOT just once this function returns (it's fire-and-forget by
     * itself, since it launches a coroutine). Callers that need to navigate
     * straight to a screen depending on the freshly-saved settings (e.g. the
     * folder browser, which reads `settingsRepo.settings.first()` on init) MUST
     * use this hook rather than navigating immediately after calling [save]:
     * doing the latter raced the DataStore write and surfaced as a
     * "Server not configured" error on the very first connection (the browser's
     * ViewModel was created and read the *old*, still-unconfigured snapshot).
     */
    fun save(serverUrl: String, username: String, password: String, onSaved: () -> Unit = {}) {
        viewModelScope.launch {
            val account = ServerSettings(
                serverUrl = serverUrl.trim(),
                username  = username.trim(),
                password  = password,
            )
            val stored = repo.settings.first()
            val test = tested?.takeIf { it.account.sameAccount(account) }
            when {
                test != null -> repo.save(account.copy(jwtToken = test.account.jwtToken), test.vpaths)
                stored.sameAccount(account) -> repo.save(account.copy(jwtToken = stored.jwtToken))
                else -> repo.save(account, vpaths = emptyList())
            }
            tested = null
            VelvetSession.forgetRefusal()
            _connectionState.update { ConnectionState.Idle }
            onSaved()
            VelvetSession.ensureToken(repo.settings.first())
        }
    }

    /** Persists the chosen visual theme — applied immediately app-wide via [appTheme]. */
    fun setAppTheme(theme: AppTheme) {
        viewModelScope.launch {
            repo.saveAppTheme(theme)
        }
    }

    /** Persists (or clears with [argb] = null) the user's accent override. Also
     *  leaves Dynamic mode — picking a fixed colour or Theme default is an
     *  explicit choice, so the two never conflict. */
    fun setAccentColor(argb: Int?) {
        viewModelScope.launch {
            repo.saveAccentColor(argb)
            repo.saveAccentDynamic(false)
        }
    }

    /** Turn on the artwork-driven accent (overrides the fixed [accentColor]). */
    fun setAccentDynamic() {
        viewModelScope.launch {
            repo.saveAccentDynamic(true)
        }
    }

    /**
     * Persist the UI language and invoke [onSaved] once DataStore has actually
     * written it. Callers use [onSaved] to trigger `activity.recreate()` — firing
     * recreate before the write would let [MainActivity.attachBaseContext]
     * re-read the old tag and undo the switch.
     */
    fun setAppLanguage(tag: String, onSaved: () -> Unit = {}) {
        viewModelScope.launch {
            repo.saveAppLanguage(tag)
            onSaved()
        }
    }

    // ── Cross-device pairing ──────────────────────────────────────────────────

    private val _pairingState = MutableStateFlow<PairingState>(PairingState.Idle)
    val pairingState: StateFlow<PairingState> = _pairingState

    /** The polling loop, so leaving the screen or cancelling stops it. */
    private var pairingJob: Job? = null

    /**
     * Ask the server for a pairing code and poll until it is approved. The
     * approved answer carries a full session, so it is saved exactly like a
     * successful sign-in; [serverUrl] is persisted with it because the user never
     * reaches the normal save button on this path.
     */
    fun startPairing(serverUrl: String) {
        pairingJob?.cancel()
        _pairingState.update { PairingState.Starting }
        pairingJob = viewModelScope.launch {
            val url = serverUrl.trim()
            val api = try {
                VelvetClient.build(url)
            } catch (e: IllegalArgumentException) {
                _pairingState.update { PairingState.Failure("Invalid URL — must start with http:// or https://") }
                return@launch
            }
            val velvet = VelvetRepository(api)
            val (pairId, code) = when (val r = velvet.pairStart()) {
                is Result.Success -> r.data
                is Result.Error -> {
                    _pairingState.update { PairingState.Failure(r.message) }
                    return@launch
                }
            }
            _pairingState.update { PairingState.Waiting(code) }

            // The server expires a code after five minutes; stop a little after
            // that rather than polling a dead pairing forever.
            val deadline = System.currentTimeMillis() + PAIRING_TIMEOUT_MS
            while (System.currentTimeMillis() < deadline) {
                delay(PAIRING_POLL_MS)
                when (val r = velvet.pairStatus(pairId)) {
                    is Result.Success -> when (val poll = r.data) {
                        is PairPoll.Approved -> {
                            repo.save(
                                ServerSettings(
                                    serverUrl = url,
                                    username  = poll.username,
                                    // Pairing never reveals a password; the stored
                                    // token is the credential from here on.
                                    password  = "",
                                    jwtToken  = poll.token,
                                ),
                                vpaths = poll.vpaths,
                            )
                            // A session left over from an earlier "Test" must not
                            // replace this one on the next save.
                            tested = null
                            _pairingState.update { PairingState.Approved }
                            return@launch
                        }
                        PairPoll.Expired -> {
                            _pairingState.update { PairingState.Failure("The code expired — start again") }
                            return@launch
                        }
                        PairPoll.Pending -> Unit
                    }
                    // A transient network blip must not kill a pairing the user is
                    // half way through approving; keep polling until the deadline.
                    is Result.Error -> Unit
                }
            }
            _pairingState.update { PairingState.Failure("The code expired — start again") }
        }
    }

    /** Stop polling and drop the code (user left the pairing box). */
    fun cancelPairing() {
        pairingJob?.cancel()
        pairingJob = null
        _pairingState.update { PairingState.Idle }
    }

    override fun onCleared() {
        pairingJob?.cancel()
        super.onCleared()
    }

    /**
     * POST /api/v1/auth/login. On success the session is stored right away when this is
     * the saved account, else kept aside for [save]: a token of the server being tried
     * must not be sent to the one still configured.
     */
    fun testConnection(serverUrl: String, username: String, password: String) {
        _connectionState.update { ConnectionState.Testing }
        viewModelScope.launch {
            val api = try {
                VelvetClient.build(serverUrl.trim())
            } catch (e: IllegalArgumentException) {
                _connectionState.update { ConnectionState.Failure("Invalid URL — must start with http:// or https://") }
                return@launch
            }
            val mstr = VelvetRepository(api)
            when (val result = mstr.loginFull(username.trim(), password)) {
                is Result.Success -> {
                    val (token, vpaths) = result.data
                    val account = ServerSettings(serverUrl.trim(), username.trim(), password, token)
                    tested = if (repo.saveSession(account, token, vpaths)) null
                             else TestedSession(account, vpaths)
                    _connectionState.update { ConnectionState.Success }
                }
                is Result.Error -> {
                    _connectionState.update { ConnectionState.Failure(result.message) }
                }
            }
        }
    }
}

private const val PAIRING_POLL_MS = 2_000L
private const val PAIRING_TIMEOUT_MS = 5 * 60_000L + 15_000L

class SettingsViewModelFactory(private val repo: SettingsRepository) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return SettingsViewModel(repo) as T
    }
}
