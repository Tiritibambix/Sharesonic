package com.tiritibambix.sharesonic.data

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.tiritibambix.sharesonic.data.api.VelvetClient
import com.tiritibambix.sharesonic.data.api.models.VelvetLoginRequest
import com.tiritibambix.sharesonic.data.settings.ServerSettings
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import retrofit2.HttpException

/**
 * The one place that obtains a Velvet token.
 *
 * Velvet's tokens don't expire with time: the server refuses one (401) after a password
 * change or when its secret changes. [VelvetClient] (API calls) and the player's data
 * source (audio) then ask here for a valid one and replay the request.
 *
 * Every login goes through [lock], so a burst of refused calls costs a single one.
 */
object VelvetSession {

    private const val TAG = "VelvetSession"

    /** After the server refused the credentials, don't send them again for this long:
     *  each attempt is a failed login in the server's log. */
    private const val REFUSED_COOLDOWN_MS = 60_000L

    @Volatile private var settingsRepo: SettingsRepository? = null
    private val lock = Mutex()

    @Volatile private var refusedAccount: ServerSettings? = null
    @Volatile private var refusedAt = 0L

    /** Called once, from the Application. */
    fun init(context: Context) {
        settingsRepo = SettingsRepository(context.applicationContext)
    }

    /** The token of [settings], logging in first when there is none. Null if that fails. */
    suspend fun ensureToken(settings: ServerSettings): String? {
        if (settings.jwtToken.isNotEmpty()) return settings.jwtToken
        val repo = settingsRepo ?: return null
        return lock.withLock {
            // Another call may have logged in while this one was waiting.
            val stored = repo.settings.first()
            if (stored.sameAccount(settings) && stored.jwtToken.isNotEmpty()) stored.jwtToken
            else signIn(repo, settings)
        }
    }

    /**
     * A token to use instead of [refusedToken], which the server at [requestUrl] just
     * refused. Null when there is nothing better: another server, a paired session (it has
     * no password to log in with), or refused credentials.
     *
     * Blocks: only for OkHttp's and ExoPlayer's own threads. Never throws, because an
     * unexpected exception inside an OkHttp authenticator crashes the app.
     */
    fun renewBlocking(requestUrl: String, refusedToken: String): String? = try {
        runBlocking { renew(requestUrl, refusedToken) }
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        null
    } catch (e: Exception) {
        Log.w(TAG, "token renewal failed: ${e.message}")
        null
    }

    private suspend fun renew(requestUrl: String, refusedToken: String): String? {
        val repo = settingsRepo ?: return null
        return lock.withLock {
            val stored = repo.settings.first()
            when {
                // Never hand this server's token to another one.
                !sameServer(stored.serverUrl, requestUrl) -> null
                stored.jwtToken.isNotEmpty() && stored.jwtToken != refusedToken -> stored.jwtToken
                else -> signIn(repo, stored)
            }
        }
    }

    /** Let the next login go through at once — the user has just saved the settings. */
    fun forgetRefusal() {
        refusedAccount = null
    }

    private suspend fun signIn(repo: SettingsRepository, account: ServerSettings): String? {
        if (account.serverUrl.isBlank() || account.username.isBlank() || account.password.isBlank()) return null
        if (refusedAccount?.sameAccount(account) == true &&
            SystemClock.elapsedRealtime() - refusedAt < REFUSED_COOLDOWN_MS
        ) return null
        return try {
            val resp = VelvetClient.buildForSignIn(account.serverUrl)
                .login(VelvetLoginRequest(account.username, account.password))
            val token = resp.token?.takeIf { it.isNotEmpty() } ?: return null
            refusedAccount = null
            repo.saveSession(account, token, resp.vpaths)
            token
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is HttpException && e.code() == 401) {
                refusedAccount = account
                refusedAt = SystemClock.elapsedRealtime()
            }
            Log.w(TAG, "login failed: ${e.message}")
            null
        }
    }

    private fun sameServer(serverUrl: String, requestUrl: String): Boolean {
        val server = serverUrl.trim().toHttpUrlOrNull() ?: return false
        val request = requestUrl.toHttpUrlOrNull() ?: return false
        return server.scheme == request.scheme && server.host == request.host && server.port == request.port
    }
}
