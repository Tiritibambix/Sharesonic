package com.tiritibambix.sharesonic.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.tiritibambix.sharesonic.MainActivity
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import com.tiritibambix.sharesonic.widget.pushWidgetState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    // Populated in onCreate; kept as fields so Player.Listener callbacks can
    // reach them without holding the whole player.
    private lateinit var settingsRepo: SettingsRepository
    private lateinit var autoDj: AutoDjOrchestrator
    private lateinit var playStats: PlayStatsReporter
    private var playStatsListener: PlayStatsListener? = null

    // Mirror of the Auto-DJ switch for the play-stats listener, which asks from the player thread.
    @Volatile private var autoDjOn = false

    // Cached vpaths for the Auto-DJ source-folder filter. Refreshed from
    // DataStore in onCreate (the ConnectionTest step of settings populates it).
    private var cachedVpaths: List<String> = emptyList()

    // Set when a widget NEXT arrives with nothing queued and Auto-DJ on: the
    // fetched pick is played immediately instead of just appended. Only touched
    // on serviceScope (Main).
    private var pendingSkip = false

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this).build()

        // Bind a stable audio session id to the player, then attach a platform
        // Equalizer to it so the EQ settings screen can control playback EQ.
        val audioSessionId =
            (getSystemService(Context.AUDIO_SERVICE) as AudioManager).generateAudioSessionId()
        player.setAudioSessionId(audioSessionId)
        EqualizerController.attach(audioSessionId)
        applySavedEqualizer()

        settingsRepo = SettingsRepository(applicationContext)
        autoDj = AutoDjOrchestrator(
            context = applicationContext,
            settingsRepo = settingsRepo,
            addTrackToQueue = { song ->
                // Marshalling to the service scope keeps ExoPlayer touched on
                // the main thread. Auto-DJ delivers filepath-only EntryDtos —
                // we build the same /media URL the ViewModel uses.
                serviceScope.launch {
                    val settings = settingsRepo.settings.first()
                    val base = settings.serverUrl.trimEnd('/')
                    val uri = buildStreamUrl(
                        base = base,
                        filepath = song.path ?: song.id,
                        token = settings.jwtToken,
                    )
                    // Carry title/artist/artwork so the media notification shows
                    // the track instead of "Sharesonic is running".
                    val metadata = MediaMetadata.Builder()
                        .setTitle(song.displayName)
                        .setArtist(song.artist)
                        .setAlbumTitle(song.album)
                        .setArtworkUri(song.coverArt?.let {
                            Uri.parse("$base/album-art/$it?token=${settings.jwtToken}")
                        })
                        .build()
                    player.addMediaItem(
                        MediaItem.Builder()
                            .setUri(uri)
                            .setMediaId(song.id)
                            .setMediaMetadata(metadata)
                            .build()
                    )
                    // On-demand widget skip: advance to the pick we just appended.
                    if (pendingSkip) {
                        pendingSkip = false
                        if (player.hasNextMediaItem()) player.seekToNextMediaItem()
                        player.play()
                    }
                }
            },
            // The service doesn't have direct access to the EntryDto queue the
            // ViewModel keeps — but it CAN read the currently playing track's
            // metadata from ExoPlayer. For Auto-DJ seeding (BPM / key / artist)
            // this is a limitation: the fetch will fall through to the
            // no-seed random path when the app UI is dead. Acceptable — the
            // service's job is to keep the queue flowing, not to replicate the
            // full VM state.
            getCurrentTrack = { null },
            getCachedVpaths = { cachedVpaths },
        )

        // Report plays and skips to Velvet like the web player does (Wrapped, play
        // counts, Auto-DJ skip learning). The listener lives here rather than in the
        // ViewModel so it keeps working after the activity is gone, and sees every
        // ExoPlayer transition. Gated by the "Report plays to Velvet" switch.
        playStats = PlayStatsReporter(settingsRepo)
        playStatsListener = PlayStatsListener(player, playStats) { autoDjOn }.also { player.addListener(it) }
        serviceScope.launch {
            settingsRepo.autoDjEnabled.collect { autoDjOn = it }
        }
        serviceScope.launch {
            settingsRepo.autoDjSettings.collect { playStats.enabled = it.reportPlays }
        }

        // Keep vpaths in sync for Auto-DJ source-folder filtering.
        serviceScope.launch {
            settingsRepo.vpaths.collect { cachedVpaths = it }
        }

        // Widget transport command channel. The widget writes "<CMD>@<nonce>"
        // to DataStore; we execute it on the ExoPlayer directly here — the
        // reliable widget→playback path (same DataStore-observed mechanism as
        // Auto-DJ, no MediaController IPC). serviceScope is Main, so ExoPlayer
        // is touched on the right thread. We ignore the value replayed on
        // subscription (baseline nonce) so a stale command isn't re-run on
        // service start.
        serviceScope.launch {
            var lastNonce: String? = null
            settingsRepo.widgetCommand.collect { raw ->
                if (raw.isBlank()) return@collect
                val parts = raw.split("@")
                val cmd = parts.getOrNull(0) ?: return@collect
                val nonce = parts.getOrNull(1)
                if (lastNonce == null) { lastNonce = nonce; return@collect }
                if (nonce == lastNonce) return@collect
                lastNonce = nonce
                when (cmd) {
                    "PLAY_PAUSE" -> player.playWhenReady = !player.playWhenReady
                    "NEXT" -> if (player.hasNextMediaItem()) {
                        player.seekToNextMediaItem()
                    } else if (settingsRepo.autoDjEnabled.first()) {
                        // Nothing queued — the early prefetch either hasn't run yet
                        // or came back empty. Generate the next pick on demand and
                        // advance to it when it lands — same as the in-app skip.
                        pendingSkip = true
                        autoDj.fetchNext(serviceScope)
                    }
                    "PREV" -> if (player.hasPreviousMediaItem()) player.seekToPreviousMediaItem()
                }
            }
        }

        // Player events → widget snapshot + Auto-DJ trigger on track end.
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                publishSnapshot(player)
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                publishSnapshot(player)
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    serviceScope.launch {
                        val enabled = settingsRepo.autoDjEnabled.first()
                        if (enabled) autoDj.fetchNext(serviceScope)
                    }
                }
                publishSnapshot(player)
            }
        })

        // Tapping the media notification / lock-screen / quick-settings "now playing"
        // overlay should bring Sharesonic to the foreground — Media3 wires this up
        // automatically via the session's PendingIntent (setSessionActivity). Without
        // it, the overlay has no launch target and taps on it do nothing.
        val sessionActivityIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivityIntent)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    /** Push isPlaying into the widget's Glance state. The ViewModel supplies the
     *  richer fields (title/artist/rating/coverArtUrl) when it's alive — this
     *  keeps isPlaying fresh even after the Activity is destroyed. */
    private fun publishSnapshot(player: Player) {
        val playing = player.isPlaying
        serviceScope.launch {
            pushWidgetState(applicationContext) { it.copy(isPlaying = playing) }
        }
    }

    /** Re-apply the user's saved equalizer gains + on/off once the effect is attached. */
    private fun applySavedEqualizer() {
        if (!EqualizerController.available) return
        serviceScope.launch {
            val eq = SettingsRepository(applicationContext).eqSettings.first()
            eq.bandsMb.forEachIndexed { index, level ->
                if (index < EqualizerController.bandCount) {
                    EqualizerController.setBandLevelMb(index, level)
                }
            }
            EqualizerController.enabled = eq.enabled
        }
    }

    /**
     * Mirror [com.tiritibambix.sharesonic.ui.player.PlayerViewModel.streamUrl] for
     * native (filepath) tracks. The service never sees Subsonic numeric-ID tracks —
     * the Auto-DJ endpoint returns filepath tracks only.
     */
    private fun buildStreamUrl(base: String, filepath: String, token: String): String {
        val encoded = filepath.trimStart('/')
            .split('/')
            .joinToString("/") { Uri.encode(it) }
        return "$base/media/$encoded?token=$token"
    }

    override fun onDestroy() {
        // Close the play that is open and the listening session before the player goes.
        playStatsListener?.release()
        EqualizerController.release()
        serviceScope.cancel()
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }
}
