package com.tiritibambix.sharesonic.playback

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.tiritibambix.sharesonic.MainActivity
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.data.api.models.EntryDto
import com.tiritibambix.sharesonic.data.playback.PlaybackStateStore
import com.tiritibambix.sharesonic.data.settings.ServerSettings
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import com.tiritibambix.sharesonic.widget.cacheWidgetCover
import com.tiritibambix.sharesonic.widget.deleteWidgetCover
import com.tiritibambix.sharesonic.widget.pushWidgetState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

    private lateinit var bluetoothResume: BluetoothResume

    /** Widget text + cover refresh in progress (see [publishTrack]). */
    private var widgetTrackJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(VelvetDataSource.Factory(this)))
            // Pause for a call or another app's sound and resume after it, lower the volume
            // under a short sound. Another music app taking over pauses for good.
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true
            )
            // Headphones unplugged or disconnected: pause instead of going on to the speaker.
            .setHandleAudioBecomingNoisy(true)
            // Keep the CPU and Wi-Fi awake while playing with the screen off.
            .setWakeMode(C.WAKE_MODE_NETWORK)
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
                    player.addMediaItem(mediaItem(settings, song))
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
            var known = false // the first value is the saved one, not a change
            settingsRepo.autoDjEnabled.collect {
                val turnedOn = known && it && !autoDjOn
                known = true
                autoDjOn = it
                // Auto-DJ adds nothing to a queue that repeats: turning it on ends the repeat.
                if (turnedOn && player.repeatMode == Player.REPEAT_MODE_ALL) {
                    player.repeatMode = Player.REPEAT_MODE_OFF
                }
            }
        }
        serviceScope.launch { player.repeatMode = settingsRepo.repeatMode.first() }
        serviceScope.launch {
            settingsRepo.autoDjSettings.collect { playStats.enabled = it.reportPlays }
        }

        // Before the session exists, so that it hears of a pause before Media3's own
        // notification update (see onUpdateNotification).
        bluetoothResume = BluetoothResume(this, player, serviceScope) {
            mediaSession?.let { onUpdateNotification(it, false) }
        }
        bluetoothResume.register()
        serviceScope.launch {
            settingsRepo.resumeOnBluetooth.collect { bluetoothResume.enabled = it }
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
                runWidgetCommand(player, cmd)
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
                currentTrack?.let {
                    if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                        autoDj.onTrackChanged(it, cooldownSize = 0)
                    }
                    publishTrack(it)
                }
                publishSnapshot(player)
            }
            override fun onRepeatModeChanged(repeatMode: Int) {
                // Auto-DJ may have a next track to find again.
                prefetchedFor = null
                prefetchBackstopFor = null
                serviceScope.launch { settingsRepo.saveRepeatMode(repeatMode) }
            }
            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                // A failed track leaves the player stopped, and a seek alone doesn't wake
                // it: without this, skipping to another track stayed silent. Done here so
                // it covers the app, the widget, the lock screen and headset buttons.
                if (reason == Player.DISCONTINUITY_REASON_SEEK &&
                    player.playbackState == Player.STATE_IDLE && player.playerError != null
                ) {
                    player.prepare()
                }
            }
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                hasQueue = !timeline.isEmpty
                if (timeline.isEmpty) {
                    // Queue cleared: the search in flight was for a track that is gone.
                    autoDj.cancelFetch()
                    pendingSkip = false
                }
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

    /** Paused by a Bluetooth disconnection: stay in the foreground until the device is back
     *  or the wait is over, see [BluetoothResume]. */
    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        super.onUpdateNotification(session, startInForegroundRequired || bluetoothResume.isWaiting)
    }

    // ── Widget ────────────────────────────────────────────────────────────────

    /**
     * Started by the widget while no queue is loaded (app and service gone): bring back
     * the saved session and run the command on it. See [startFromWidget].
     */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_WIDGET_COMMAND) {
            // Android kills an app whose service was started this way and doesn't show a
            // notification within seconds. Loading the queue comes after.
            showStartingNotification()
            val cmd = intent.getStringExtra(EXTRA_COMMAND).orEmpty()
            serviceScope.launch { resumeFromWidget(cmd) }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    private suspend fun resumeFromWidget(cmd: String) {
        val session = mediaSession ?: return
        val player = session.player
        if (player.mediaItemCount == 0 && !restoreSavedQueue(player)) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        // Next / previous move within the restored queue; every button starts playback.
        if (cmd != "PLAY_PAUSE") runWidgetCommand(player, cmd)
        if (!player.isPlaying) player.togglePlayPause()
        // Normally done when the app connects: hands the notification over to Media3.
        addSession(session)
    }

    /** Load the session the app saved last. False when there is none. */
    private suspend fun restoreSavedQueue(player: Player): Boolean {
        val saved = PlaybackStateStore(applicationContext).load()
        val settings = settingsRepo.settings.first()
        if (player.mediaItemCount > 0) return true // the app was opened in the meantime
        if (saved == null || saved.queue.isEmpty()) return false
        player.setMediaItems(
            saved.queue.map { mediaItem(settings, it) },
            saved.index.coerceIn(0, saved.queue.lastIndex),
            saved.positionMs,
        )
        player.prepare()
        return true
    }

    private suspend fun runWidgetCommand(player: Player, cmd: String) {
        when (cmd) {
            "PLAY_PAUSE" -> player.togglePlayPause()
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

    /** Placeholder on Media3's own notification id and channel, which it then replaces. */
    private fun showStartingNotification() {
        val channelId = DefaultMediaNotificationProvider.DEFAULT_CHANNEL_ID
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(channelId) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    channelId,
                    getString(DefaultMediaNotificationProvider.DEFAULT_CHANNEL_NAME_RESOURCE_ID),
                    NotificationManager.IMPORTANCE_LOW,
                )
            )
        }
        ServiceCompat.startForeground(
            this,
            DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID,
            NotificationCompat.Builder(this, channelId)
                .setSmallIcon(R.drawable.ic_widget_music)
                .setContentTitle(getString(R.string.app_name))
                .build(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
        )
    }

    /** Show [song] on the widget. The ViewModel does it while the app is open; without
     *  this the widget kept the old title once the app was closed. */
    private fun publishTrack(song: EntryDto) {
        if (PlayerUi.isAlive) return
        widgetTrackJob?.cancel()
        widgetTrackJob = serviceScope.launch {
            val cover = coverUrl(settingsRepo.settings.first(), song)
            deleteWidgetCover(applicationContext)
            pushWidgetState(applicationContext) {
                it.copy(
                    title = song.displayName,
                    artist = song.artist,
                    filepath = song.id,
                    coverArtUrl = cover,
                    rating = (song.rating ?: 0) / 2,
                )
            }
            if (cover == null) return@launch
            withContext(Dispatchers.IO) { cacheWidgetCover(applicationContext, cover) }
            val version = System.currentTimeMillis()
            pushWidgetState(applicationContext) { it.copy(coverVersion = version) }
        }
    }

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

    /** Player item for [song]. Carries title / artist / artwork so the media notification
     *  shows the track instead of "Sharesonic is running". */
    private fun mediaItem(settings: ServerSettings, song: EntryDto): MediaItem {
        QueueSongs.put(song)
        return MediaItem.Builder()
            .setUri(
                buildStreamUrl(
                    base = settings.serverUrl.trimEnd('/'),
                    filepath = song.path ?: song.id,
                    token = settings.jwtToken,
                )
            )
            .setMediaId(song.id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.displayName)
                    .setArtist(song.artist)
                    .setAlbumTitle(song.album)
                    .setArtworkUri(coverUrl(settings, song)?.let(Uri::parse))
                    .build()
            )
            .build()
    }

    private fun coverUrl(settings: ServerSettings, song: EntryDto): String? = song.coverArt?.let {
        "${settings.serverUrl.trimEnd('/')}/album-art/$it?token=${settings.jwtToken}"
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

    companion object {
        /** How far into the last track the next pick is fetched (same as the UI). */
        private const val EARLY_PREFETCH_MS = 2_000L
        /** Second attempt this close to the end, if the first one returned nothing. */
        private const val BACKSTOP_PREFETCH_MS = 25_000L

        private const val ACTION_WIDGET_COMMAND = "com.tiritibambix.sharesonic.WIDGET_COMMAND"
        private const val EXTRA_COMMAND = "command"

        /** True while a running service holds a queue, so widget commands sent through
         *  DataStore have something to act on. Same process as the widget callbacks. */
        @Volatile
        var hasQueue: Boolean = false
            private set

        /**
         * Start the service for a widget tap when there is no queue to act on. Android
         * allows this from the background because the user just tapped our widget.
         * @throws IllegalStateException if the system refuses anyway.
         */
        fun startFromWidget(context: Context, command: String) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, PlaybackService::class.java)
                    .setAction(ACTION_WIDGET_COMMAND)
                    .putExtra(EXTRA_COMMAND, command),
            )
        }
    }

    override fun onDestroy() {
        hasQueue = false
        // Close the play that is open and the listening session before the player goes.
        playStatsListener?.release()
        bluetoothResume.release()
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
