package com.tiritibambix.sharesonic.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.tiritibambix.sharesonic.MainActivity
import com.tiritibambix.sharesonic.data.api.models.EntryDto
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import com.tiritibambix.sharesonic.widget.pushWidgetState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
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

    // Current track, mirrored for Auto-DJ: the orchestrator reads it off the main
    // thread, where ExoPlayer must not be touched.
    @Volatile private var currentTrack: EntryDto? = null

    // Media ids for which the early / near-end Auto-DJ prefetch has already run.
    private var prefetchedFor: String? = null
    private var prefetchBackstopFor: String? = null

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(VelvetDataSource.Factory(this)))
            .build()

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
                    // The queue may have changed while the pick was being fetched:
                    // cleared, Auto-DJ switched off, or a next track already there
                    // (from the UI, or the user) — then this pick isn't needed.
                    if (player.mediaItemCount == 0 || !autoDjOn) {
                        pendingSkip = false
                        return@launch
                    }
                    if (player.hasNextMediaItem()) {
                        if (pendingSkip) {
                            pendingSkip = false
                            player.seekToNextMediaItem()
                            player.play()
                        }
                        return@launch
                    }
                    QueueSongs.put(song)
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
            getCurrentTrack = { currentTrack },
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
                        autoDj.fetchNext(serviceScope, onUnavailable = { pendingSkip = false })
                    }
                    "PREV" -> if (player.hasPreviousMediaItem()) player.seekToPreviousMediaItem()
                }
            }
        }

        // Player events → widget snapshot + Auto-DJ trigger on track end.
        player.addListener(object : Player.Listener {
            private var itemCount = 0

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                publishSnapshot(player)
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                // The crossfade is driven by the UI: closed mid-fade, it would leave
                // every following track quiet.
                player.volume = 1f
                prefetchedFor = null
                prefetchBackstopFor = null
                currentTrack = mediaItem?.let { QueueSongs.resolve(it) }
                currentTrack?.let { autoDj.onTrackChanged(it, cooldownSize = 0) }
                publishSnapshot(player)
            }
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (reason != Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) return
                val grew = timeline.windowCount > itemCount
                itemCount = timeline.windowCount
                // ExoPlayer stays ENDED when a track is appended after the last one
                // finished: with Auto-DJ on, move on to it, whoever added it.
                if (grew && autoDjOn && player.playWhenReady &&
                    player.playbackState == Player.STATE_ENDED && player.hasNextMediaItem()
                ) {
                    player.seekToNextMediaItem()
                }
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

        // Auto-DJ while the app is closed: queue the next pick during the last track,
        // with the ViewModel's own timing (startPositionPolling). Waiting for
        // STATE_ENDED would leave a gap and let the service drop out of the foreground
        // while it fetches; that path stays as the last resort.
        serviceScope.launch {
            while (true) {
                delay(1_000)
                if (!autoDjOn || PlayerUi.isAlive) continue
                if (!player.isPlaying || player.hasNextMediaItem()) continue
                val id = player.currentMediaItem?.mediaId?.takeIf { it.isNotBlank() } ?: continue
                val pos = player.currentPosition
                val dur = player.duration
                if (prefetchedFor != id) {
                    if (pos >= EARLY_PREFETCH_MS) {
                        prefetchedFor = id
                        autoDj.fetchNext(serviceScope)
                    }
                } else if (prefetchBackstopFor != id && dur != C.TIME_UNSET &&
                    dur - pos <= BACKSTOP_PREFETCH_MS
                ) {
                    prefetchBackstopFor = id
                    autoDj.fetchNext(serviceScope)
                }
            }
        }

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

    private companion object {
        /** How far into the last track the next pick is fetched (same as the UI). */
        const val EARLY_PREFETCH_MS = 2_000L
        /** Second attempt this close to the end, if the first one returned nothing. */
        const val BACKSTOP_PREFETCH_MS = 25_000L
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
