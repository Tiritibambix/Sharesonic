package com.tiritibambix.sharesonic.data.settings

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.media3.common.Player
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(
    name = "server_settings", // this file is the only one backed up, see xml/backup_rules.xml
    produceMigrations = { listOf(SealSecrets) },
)

/** A value encrypted by [SecretBox] under [sealed]. [clear] is where versions before the
 *  encryption kept it, and the fallback on a device whose Keystore doesn't work. */
private class SecretKeyPair(name: String) {
    val clear = stringPreferencesKey(name)
    val sealed = stringPreferencesKey("${name}_sealed")
}

private val PASSWORD = SecretKeyPair("password")
private val JWT_TOKEN = SecretKeyPair("jwt_token")

private fun Preferences.readSecret(key: SecretKeyPair): String =
    this[key.sealed]?.let { SecretBox.open(it) } ?: this[key.clear] ?: ""

private fun MutablePreferences.writeSecret(key: SecretKeyPair, value: String) {
    val sealed = if (value.isEmpty()) null else SecretBox.seal(value)
    remove(key.sealed)
    remove(key.clear)
    when {
        sealed != null -> this[key.sealed] = sealed
        value.isNotEmpty() -> this[key.clear] = value
    }
}

/** Encrypts what an earlier version stored in clear. Runs before the first read. */
private object SealSecrets : DataMigration<Preferences> {
    private val keys = listOf(PASSWORD, JWT_TOKEN)

    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        keys.any { currentData[it.clear] != null }

    override suspend fun migrate(currentData: Preferences): Preferences {
        val prefs = currentData.toMutablePreferences()
        keys.forEach { key -> prefs[key.clear]?.let { prefs.writeSecret(key, it) } }
        return prefs.toPreferences()
    }

    override suspend fun cleanUp() = Unit
}

data class ServerSettings(
    val serverUrl: String = "",
    val username: String = "",
    val password: String = "",
    val jwtToken: String = ""
) {
    /** A server plus a way to authenticate: credentials, or a session token alone —
     *  pairing from another device hands over a token and never a password. */
    val isConfigured: Boolean
        get() = ((username.isNotBlank() && password.isNotBlank()) || jwtToken.isNotBlank()) &&
                serverUrl.trim().let { url ->
                    (url.startsWith("http://") || url.startsWith("https://")) &&
                    url.removePrefix("https://").removePrefix("http://").isNotBlank()
                }

    /** Same server, user and password: a token obtained for one is valid for the other. */
    fun sameAccount(other: ServerSettings): Boolean =
        serverUrl.trim().trimEnd('/') == other.serverUrl.trim().trimEnd('/') &&
            username == other.username && password == other.password
}

/**
 * Persisted equalizer state. [bandsMb] holds one gain per band in millibels,
 * in band order; empty until the user first adjusts the EQ. The device band
 * count can differ, so callers apply `min(bandsMb.size, deviceBandCount)`.
 */
data class EqSettings(
    val enabled: Boolean = false,
    val bandsMb: List<Short> = emptyList()
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val SERVER_URL = stringPreferencesKey("server_url")
        val USERNAME   = stringPreferencesKey("username")
        /** Library vpaths stored after the last successful connection test. */
        val VPATHS     = stringPreferencesKey("vpaths")
        /** Selected visual theme — see [AppTheme]. Stored as the enum's [Enum.name]. */
        val APP_THEME  = stringPreferencesKey("app_theme")
        /** User-picked accent colour override as an ARGB int, or absent to use the
         *  current theme's built-in primary. */
        val ACCENT_COLOR = intPreferencesKey("accent_color")
        /** When true, the accent follows the current track's artwork (the same
         *  seed the Now Playing fireflies use), overriding [ACCENT_COLOR]. */
        val ACCENT_DYNAMIC = booleanPreferencesKey("accent_dynamic")
        /** Equalizer on/off. */
        val EQ_ENABLED = booleanPreferencesKey("eq_enabled")
        /** Equalizer band gains in millibels, comma-joined in band order. */
        val EQ_BANDS   = stringPreferencesKey("eq_bands")
        /** Play again when the Bluetooth device that paused the music comes back. */
        val RESUME_ON_BLUETOOTH = booleanPreferencesKey("resume_on_bluetooth")
        /** Repeat mode, one of the player's `REPEAT_MODE_*` values. */
        val REPEAT_MODE = intPreferencesKey("repeat_mode")
        /** BCP-47 language tag ("en", "fr", …). Empty string = follow the system locale. */
        val APP_LANGUAGE = stringPreferencesKey("app_language")
        /** Auto-DJ toggle flag — persisted so the home-screen widget (and the
         *  playback service after an Activity kill) share the same on/off state
         *  with the app UI. */
        val AUTO_DJ_ENABLED = booleanPreferencesKey("auto_dj_enabled")
        /** Transport command channel for the home-screen widget. Stored as
         *  "<CMD>@<nonce>" so repeated identical commands still change the value
         *  and re-trigger the service's collector. The service executes the
         *  command on the ExoPlayer directly — the one widget→playback path
         *  that works reliably (same DataStore-observed mechanism as Auto-DJ),
         *  avoiding MediaController-from-a-background-callback entirely. */
        val WIDGET_COMMAND = stringPreferencesKey("widget_command")
    }

    // Off the main thread: the first read after a start decrypts the password and token.
    val settings: Flow<ServerSettings> = context.dataStore.data
        .map { prefs -> readSettings(prefs) }
        .flowOn(Dispatchers.IO)

    private fun readSettings(prefs: Preferences) = ServerSettings(
        serverUrl = prefs[Keys.SERVER_URL] ?: "",
        username  = prefs[Keys.USERNAME]   ?: "",
        password  = prefs.readSecret(PASSWORD),
        jwtToken  = prefs.readSecret(JWT_TOKEN)
    )

    /** Store the account. [vpaths] replaces the known libraries; null keeps them. */
    suspend fun save(settings: ServerSettings, vpaths: List<String>? = null) {
        context.dataStore.edit { prefs ->
            // A change meant for one account must not be sent to another.
            if (!readSettings(prefs).sameAccount(settings)) prefs.remove(AutoDjKeys.SYNC_PENDING)
            prefs[Keys.SERVER_URL] = settings.serverUrl
            prefs[Keys.USERNAME]   = settings.username
            prefs.writeSecret(PASSWORD, settings.password)
            prefs.writeSecret(JWT_TOKEN, settings.jwtToken)
            if (vpaths != null) prefs[Keys.VPATHS] = vpaths.joinToString("|")
        }
    }

    /**
     * Store a token obtained for [account], and the libraries that came with it. Does
     * nothing (returns false) when the stored account is no longer that one: an answer
     * that arrives after the user switched servers must not overwrite the new session.
     */
    suspend fun saveSession(
        account: ServerSettings,
        token: String,
        vpaths: List<String> = emptyList()
    ): Boolean {
        var saved = false
        context.dataStore.edit { prefs ->
            saved = readSettings(prefs).sameAccount(account)
            if (saved) {
                prefs.writeSecret(JWT_TOKEN, token)
                if (vpaths.isNotEmpty()) prefs[Keys.VPATHS] = vpaths.joinToString("|")
            }
        }
        return saved
    }

    /** Library virtual paths returned by the last successful connection test. */
    val vpaths: Flow<List<String>> = context.dataStore.data.map { prefs ->
        prefs[Keys.VPATHS]?.split("|")?.filter { it.isNotBlank() } ?: emptyList()
    }

    suspend fun saveVpaths(vpaths: List<String>) {
        context.dataStore.edit { prefs ->
            prefs[Keys.VPATHS] = vpaths.joinToString("|")
        }
    }

    /** Selected visual theme — defaults to [AppTheme.VELVET] if never set. */
    val appTheme: Flow<AppTheme> = context.dataStore.data.map { prefs ->
        AppTheme.fromKey(prefs[Keys.APP_THEME])
    }

    suspend fun saveAppTheme(theme: AppTheme) {
        context.dataStore.edit { prefs ->
            prefs[Keys.APP_THEME] = theme.name
        }
    }

    /** User-picked accent override; null = use the current theme's built-in primary. */
    val accentColor: Flow<Int?> = context.dataStore.data.map { it[Keys.ACCENT_COLOR] }

    suspend fun saveAccentColor(argb: Int?) {
        context.dataStore.edit { prefs ->
            if (argb == null) prefs.remove(Keys.ACCENT_COLOR)
            else prefs[Keys.ACCENT_COLOR] = argb
        }
    }

    /** Dynamic (artwork-driven) accent flag; when true it overrides [accentColor]. */
    val accentDynamic: Flow<Boolean> = context.dataStore.data.map { it[Keys.ACCENT_DYNAMIC] ?: false }

    suspend fun saveAccentDynamic(enabled: Boolean) {
        context.dataStore.edit { prefs -> prefs[Keys.ACCENT_DYNAMIC] = enabled }
    }

    /** Selected UI language as a BCP-47 tag; "" means follow the system locale. */
    val appLanguage: Flow<String> = context.dataStore.data.map { it[Keys.APP_LANGUAGE] ?: "" }

    suspend fun saveAppLanguage(tag: String) {
        context.dataStore.edit { prefs -> prefs[Keys.APP_LANGUAGE] = tag }
    }

    /** Auto-DJ toggle flag. Read by the ViewModel to drive the in-app UI and by
     *  the widget action to write from outside. Persisted so the state survives
     *  the Activity being destroyed while the playback service keeps running. */
    val autoDjEnabled: Flow<Boolean> = context.dataStore.data.map { it[Keys.AUTO_DJ_ENABLED] ?: false }

    suspend fun saveAutoDjEnabled(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            // Turning it on ends the repeat of the queue, to which it would add nothing. The
            // playback service does it on the player, but it may not be running (widget).
            if (enabled && prefs[Keys.AUTO_DJ_ENABLED] != true &&
                prefs[Keys.REPEAT_MODE] == Player.REPEAT_MODE_ALL
            ) prefs.remove(Keys.REPEAT_MODE)
            prefs[Keys.AUTO_DJ_ENABLED] = enabled
        }
    }

    /** Widget transport command channel. Emits "<CMD>@<nonce>"; the playback
     *  service observes this and runs the command on its ExoPlayer. */
    val widgetCommand: Flow<String> = context.dataStore.data.map { it[Keys.WIDGET_COMMAND] ?: "" }

    /** Send a widget transport command ("PLAY_PAUSE" / "NEXT" / "PREV"). The
     *  nanoTime nonce makes every send a distinct value so the service's
     *  collector fires even for the same command twice in a row. */
    suspend fun sendWidgetCommand(cmd: String) {
        context.dataStore.edit { prefs -> prefs[Keys.WIDGET_COMMAND] = "$cmd@${System.nanoTime()}" }
    }

    /** Persisted equalizer state; applied by [com.tiritibambix.sharesonic.playback.PlaybackService] on start. */
    val eqSettings: Flow<EqSettings> = context.dataStore.data.map { prefs ->
        EqSettings(
            enabled = prefs[Keys.EQ_ENABLED] ?: false,
            bandsMb = prefs[Keys.EQ_BANDS]
                ?.split(",")
                ?.mapNotNull { it.trim().toShortOrNull() }
                ?: emptyList()
        )
    }

    suspend fun saveEqSettings(enabled: Boolean, bandsMb: List<Short>) {
        context.dataStore.edit { prefs ->
            prefs[Keys.EQ_ENABLED] = enabled
            prefs[Keys.EQ_BANDS] = bandsMb.joinToString(",")
        }
    }

    /** See [com.tiritibambix.sharesonic.playback.BluetoothResume]. */
    val resumeOnBluetooth: Flow<Boolean> =
        context.dataStore.data.map { it[Keys.RESUME_ON_BLUETOOTH] ?: false }

    suspend fun saveResumeOnBluetooth(enabled: Boolean) {
        context.dataStore.edit { prefs -> prefs[Keys.RESUME_ON_BLUETOOTH] = enabled }
    }

    /** One of `Player.REPEAT_MODE_*`. Written by the playback service, whoever changed it. */
    val repeatMode: Flow<Int> = context.dataStore.data.map { it[Keys.REPEAT_MODE] ?: 0 }

    suspend fun saveRepeatMode(mode: Int) {
        context.dataStore.edit { prefs -> prefs[Keys.REPEAT_MODE] = mode }
    }

    // ── Auto-DJ settings ──────────────────────────────────────────────────────

    private object AutoDjKeys {
        val USE_BPM              = booleanPreferencesKey("autodj_use_bpm")
        val BPM_TIGHT_RANGE      = intPreferencesKey("autodj_bpm_tight")
        val BPM_WIDE_RANGE       = intPreferencesKey("autodj_bpm_wide")
        val REQUIRE_BPM          = booleanPreferencesKey("autodj_require_bpm")
        val USE_HARMONIC         = booleanPreferencesKey("autodj_use_harmonic")
        val REQUIRE_KEY          = booleanPreferencesKey("autodj_require_key")
        val USE_SIMILAR_ARTISTS  = booleanPreferencesKey("autodj_use_similar")
        val ARTIST_COOLDOWN      = intPreferencesKey("autodj_artist_cooldown")
        val GENRE_MODE             = stringPreferencesKey("autodj_genre_mode")
        val GENRES                 = stringPreferencesKey("autodj_genres")
        val MIN_RATING             = intPreferencesKey("autodj_min_rating")
        val CROSSFADE_DURATION_SEC = intPreferencesKey("autodj_crossfade_sec")
        val SOURCE_FOLDERS         = stringPreferencesKey("autodj_source_folders")
        val KEYWORD_FILTER_ENABLED = booleanPreferencesKey("autodj_keyword_filter_enabled")
        val KEYWORD_FILTER_WORDS   = stringPreferencesKey("autodj_keyword_filter_words")
        val DURATION_FILTER_ENABLED = booleanPreferencesKey("autodj_duration_filter_enabled")
        val MIN_DURATION_SEC        = intPreferencesKey("autodj_min_duration_sec")
        val MAX_DURATION_SEC        = intPreferencesKey("autodj_max_duration_sec")
        val ALLOW_UNKNOWN_DURATION  = booleanPreferencesKey("autodj_allow_unknown_duration")
        val REPORT_PLAYS            = booleanPreferencesKey("autodj_report_plays")
        /** The settings above are shared with the Velvet server, see AutoDjSync. */
        val SYNC                    = booleanPreferencesKey("autodj_sync")
        /** They were changed here and the server doesn't have the change yet. */
        val SYNC_PENDING            = booleanPreferencesKey("autodj_sync_pending")
    }

    val autoDjSettings: Flow<AutoDjSettings> = context.dataStore.data.map { readAutoDj(it) }

    private fun readAutoDj(prefs: Preferences) =
        AutoDjSettings(
            useBpm             = prefs[AutoDjKeys.USE_BPM]              ?: true,
            bpmTightRange      = prefs[AutoDjKeys.BPM_TIGHT_RANGE]      ?: 10,
            bpmWideRange       = prefs[AutoDjKeys.BPM_WIDE_RANGE]       ?: 20,
            requireBpm         = prefs[AutoDjKeys.REQUIRE_BPM]          ?: false,
            useHarmonicMixing  = prefs[AutoDjKeys.USE_HARMONIC]         ?: true,
            requireKey         = prefs[AutoDjKeys.REQUIRE_KEY]          ?: false,
            useSimilarArtists  = prefs[AutoDjKeys.USE_SIMILAR_ARTISTS]  ?: true,
            artistCooldown     = prefs[AutoDjKeys.ARTIST_COOLDOWN]      ?: 5,
            genreMode          = prefs[AutoDjKeys.GENRE_MODE]           ?: "off",
            genres             = prefs[AutoDjKeys.GENRES]
                                     ?.split("|")
                                     ?.filter { it.isNotBlank() }
                                 ?: emptyList(),
            minRating          = (prefs[AutoDjKeys.MIN_RATING] ?: 0).coerceIn(0, 5),
            crossfadeDurationSec = (prefs[AutoDjKeys.CROSSFADE_DURATION_SEC] ?: 0).coerceIn(0, 12),
            sourceFolders      = prefs[AutoDjKeys.SOURCE_FOLDERS]
                                     ?.split("|")
                                     ?.filter { it.isNotBlank() }
                                 ?: emptyList(),
            keywordFilterEnabled = prefs[AutoDjKeys.KEYWORD_FILTER_ENABLED] ?: false,
            keywordFilterWords   = prefs[AutoDjKeys.KEYWORD_FILTER_WORDS]
                                       ?.split("|")
                                       ?.filter { it.isNotBlank() }
                                   ?: emptyList(),
            durationFilterEnabled = prefs[AutoDjKeys.DURATION_FILTER_ENABLED] ?: false,
            minDurationSec        = (prefs[AutoDjKeys.MIN_DURATION_SEC] ?: 0).coerceAtLeast(0),
            maxDurationSec        = (prefs[AutoDjKeys.MAX_DURATION_SEC] ?: 0).coerceAtLeast(0),
            allowUnknownDuration  = prefs[AutoDjKeys.ALLOW_UNKNOWN_DURATION] ?: false,
            reportPlays           = prefs[AutoDjKeys.REPORT_PLAYS] ?: true
        )

    suspend fun saveAutoDjSettings(settings: AutoDjSettings) {
        context.dataStore.edit { prefs ->
            writeAutoDj(prefs, settings)
            if (prefs[AutoDjKeys.SYNC] == true) prefs[AutoDjKeys.SYNC_PENDING] = true
        }
    }

    /** The Auto-DJ settings are shared with the server rather than kept on this device. */
    val autoDjSync: Flow<Boolean> = context.dataStore.data.map { it[AutoDjKeys.SYNC] ?: false }

    suspend fun autoDjSyncPending(): Boolean =
        context.dataStore.data.first()[AutoDjKeys.SYNC_PENDING] ?: false

    /** Share the settings from now on, after replacing them by [settings] unless null. */
    suspend fun startAutoDjSync(settings: AutoDjSettings?) {
        context.dataStore.edit { prefs ->
            if (settings != null) writeAutoDj(prefs, settings)
            prefs[AutoDjKeys.SYNC] = true
            prefs[AutoDjKeys.SYNC_PENDING] = true
        }
    }

    /** Stop sharing. The settings stay as they are. */
    suspend fun stopAutoDjSync() {
        context.dataStore.edit { prefs ->
            prefs[AutoDjKeys.SYNC] = false
            prefs.remove(AutoDjKeys.SYNC_PENDING)
        }
    }

    /** The server has [sent]: nothing is pending, unless they changed again meanwhile. */
    suspend fun autoDjSent(sent: AutoDjSettings) {
        context.dataStore.edit { prefs ->
            if (readAutoDj(prefs) == sent) prefs.remove(AutoDjKeys.SYNC_PENDING)
        }
    }

    /** Apply the server's settings, unless some were changed here or sharing was turned off
     *  while they were on their way. True when that changed something. */
    suspend fun takeServerAutoDj(merge: (AutoDjSettings) -> AutoDjSettings): Boolean {
        var changed = false
        context.dataStore.edit { prefs ->
            if (prefs[AutoDjKeys.SYNC] == true && prefs[AutoDjKeys.SYNC_PENDING] != true) {
                val here = readAutoDj(prefs)
                val merged = merge(here)
                changed = merged != here
                if (changed) writeAutoDj(prefs, merged)
            }
        }
        return changed
    }

    private fun writeAutoDj(prefs: MutablePreferences, settings: AutoDjSettings) {
        prefs[AutoDjKeys.USE_BPM]             = settings.useBpm
        prefs[AutoDjKeys.BPM_TIGHT_RANGE]     = settings.bpmTightRange
        prefs[AutoDjKeys.BPM_WIDE_RANGE]      = settings.bpmWideRange
        prefs[AutoDjKeys.REQUIRE_BPM]         = settings.requireBpm
        prefs[AutoDjKeys.USE_HARMONIC]        = settings.useHarmonicMixing
        prefs[AutoDjKeys.REQUIRE_KEY]         = settings.requireKey
        prefs[AutoDjKeys.USE_SIMILAR_ARTISTS] = settings.useSimilarArtists
        prefs[AutoDjKeys.ARTIST_COOLDOWN]     = settings.artistCooldown
        prefs[AutoDjKeys.GENRE_MODE]              = settings.genreMode
        prefs[AutoDjKeys.GENRES]                  = settings.genres.joinToString("|")
        prefs[AutoDjKeys.MIN_RATING]              = settings.minRating
        prefs[AutoDjKeys.CROSSFADE_DURATION_SEC]  = settings.crossfadeDurationSec
        prefs[AutoDjKeys.SOURCE_FOLDERS]          = settings.sourceFolders.joinToString("|")
        prefs[AutoDjKeys.KEYWORD_FILTER_ENABLED]  = settings.keywordFilterEnabled
        prefs[AutoDjKeys.KEYWORD_FILTER_WORDS]    = settings.keywordFilterWords.joinToString("|")
        prefs[AutoDjKeys.DURATION_FILTER_ENABLED] = settings.durationFilterEnabled
        prefs[AutoDjKeys.MIN_DURATION_SEC]        = settings.minDurationSec
        prefs[AutoDjKeys.MAX_DURATION_SEC]        = settings.maxDurationSec
        prefs[AutoDjKeys.ALLOW_UNKNOWN_DURATION]  = settings.allowUnknownDuration
        prefs[AutoDjKeys.REPORT_PLAYS]            = settings.reportPlays
    }
}
