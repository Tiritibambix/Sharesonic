package com.tiritibambix.sharesonic.ui.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.util.LruCache
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.data.VelvetRepository
import com.tiritibambix.sharesonic.data.VelvetSession
import com.tiritibambix.sharesonic.data.Result
import com.tiritibambix.sharesonic.data.SongLyrics
import com.tiritibambix.sharesonic.data.SubsonicRepository
import com.tiritibambix.sharesonic.data.api.VelvetClient
import com.tiritibambix.sharesonic.data.api.SubsonicClient
import com.tiritibambix.sharesonic.data.api.models.EntryDto
import com.tiritibambix.sharesonic.data.api.models.VelvetInnerMetadata
import com.tiritibambix.sharesonic.data.api.models.VelvetQueueEntry
import com.tiritibambix.sharesonic.data.api.models.VelvetSavedQueue
import com.tiritibambix.sharesonic.data.api.models.NativePlaylist
import com.tiritibambix.sharesonic.data.playback.PlaybackStateStore
import com.tiritibambix.sharesonic.data.playback.SavedPlayback
import com.tiritibambix.sharesonic.data.settings.AutoDjSettings
import com.tiritibambix.sharesonic.data.settings.ServerSettings
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import com.tiritibambix.sharesonic.playback.AutoDjOrchestrator
import com.tiritibambix.sharesonic.playback.PlaybackService
import com.tiritibambix.sharesonic.playback.PlayContext
import com.tiritibambix.sharesonic.playback.PlayerUi
import com.tiritibambix.sharesonic.playback.QueueSongs
import com.tiritibambix.sharesonic.playback.togglePlayPause
import com.tiritibambix.sharesonic.ui.common.CoverFinder
import com.tiritibambix.sharesonic.ui.common.thumbnailUrl
import com.tiritibambix.sharesonic.utils.UserMessages
import com.tiritibambix.sharesonic.widget.WidgetSnapshot
import com.tiritibambix.sharesonic.widget.cacheWidgetCover
import com.tiritibambix.sharesonic.widget.deleteWidgetCover
import com.tiritibambix.sharesonic.widget.pushWidgetState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A queue this user left on another device, newer than anything stored here.
 * Offered rather than applied: silently replacing what is already queued would
 * be a nasty surprise.
 */
data class ResumeOffer(
    /** Display name of the track it stopped on. */
    val title: String,
    val filepaths: List<String>,
    val index: Int,
    val positionMs: Long,
)

/** A track just taken out of the queue, and where it was. */
data class RemovedTrack(val song: EntryDto, val index: Int)

data class PlayerState(
    val currentSong: EntryDto? = null,
    val queue: List<EntryDto> = emptyList(),
    val queueIndex: Int = 0,
    val isPlaying: Boolean = false,
    val coverArtUrl: String? = null,
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shareUrl: String? = null,
    val shareLoading: Boolean = false,
    /** True while Auto-DJ is running — queue auto-extends as tracks are consumed. */
    val autoDjEnabled: Boolean = false,
    /** Live audio bitrate of the currently playing track, in kbps (null if unknown). Shown on Now Playing only. */
    val audioBitrateKbps: Int? = null,
    /** Live sample rate of the current track, in Hz (null if unknown). From the ExoPlayer Format. */
    val audioSampleRateHz: Int? = null,
    /** Live channel count of the current track (null if unknown). From the ExoPlayer Format. */
    val audioChannels: Int? = null,
    /** Milliseconds left on the sleep timer, or null when no timer is armed. */
    val sleepRemainingMs: Long? = null,
    /** A newer queue this user left on another device, waiting to be accepted. */
    val resumeOffer: ResumeOffer? = null,
    /** The last track removed from the queue, for the few seconds it can be put back. */
    val removedTrack: RemovedTrack? = null,
    /** One of `Player.REPEAT_MODE_*`. */
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    /** Ids in the order the queue had before it was shuffled, null when it isn't. */
    val unshuffledIds: List<String>? = null,
) {
    val isShuffled: Boolean get() = unshuffledIds != null

    /** The queue starts over after its last track. */
    val wraps: Boolean get() = repeatMode == Player.REPEAT_MODE_ALL && queue.size > 1

    /** Auto-DJ is on and adds songs. It adds none while the whole queue repeats. */
    val autoDjAdds: Boolean get() = autoDjEnabled && repeatMode != Player.REPEAT_MODE_ALL

    /** Place of the track after / before the current one, null when there is none. */
    val nextIndex: Int?
        get() = when {
            queueIndex < queue.lastIndex -> queueIndex + 1
            wraps -> 0
            else -> null
        }
    val previousIndex: Int?
        get() = when {
            queueIndex > 0 -> queueIndex - 1
            wraps -> queue.lastIndex
            else -> null
        }

    /** False when fewer than two tracks are left to put in another order. */
    val canShuffle: Boolean
        get() = isShuffled || (if (wraps) queue.size - 1 else queue.lastIndex - queueIndex) >= 2

    /**
     * True when the next button should act: a track is already queued, or Auto-DJ
     * can generate one on demand for the current (native) track.
     *
     * Shared by the UI's `enabled` state and [PlayerViewModel.skipNext] so the two
     * can't diverge — they did, and the button sat greyed out exactly when the
     * on-demand Auto-DJ skip was supposed to kick in, making it unreachable.
     */
    val canSkipNext: Boolean
        get() = nextIndex != null ||
            (autoDjAdds && currentSong?.id?.isSubsonicNumericId() == false)
}

class PlayerViewModel(
    private val context: Context,
    private val settingsRepo: SettingsRepository
) : ViewModel() {

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state

    private var controllerFuture: ListenableFuture<MediaController>? = null

    // Resolved once the MediaController is ready — all play commands await this.
    private val controllerDeferred = CompletableDeferred<MediaController>()

    private var cachedSettings: ServerSettings? = null

    /** Covers looked up for what came without one. Here because every screen has this model. */
    val covers = CoverFinder(viewModelScope, settingsRepo)

    // ── Playlist state (for "Add to playlist" in NowPlaying) ─────────────────
    private val _playlists = MutableStateFlow<List<NativePlaylist>>(emptyList())
    val playlists: StateFlow<List<NativePlaylist>> = _playlists

    // ── Auto-DJ ───────────────────────────────────────────────────────────────
    /** Latest snapshot of the user's Auto-DJ configuration. */
    private var autoDjSettings: AutoDjSettings = AutoDjSettings()
    /** Available library vpaths from the last successful connection test. */
    private var cachedVpaths: List<String> = emptyList()
    /** Shared engine — the [PlaybackService] runs an equivalent instance so
     *  Auto-DJ keeps producing tracks even when the Activity is destroyed. */
    private val autoDj = AutoDjOrchestrator(
        context = context,
        settingsRepo = settingsRepo,
        addTrackToQueue = { song -> enqueueDjTrack(song) },
        getCurrentTrack = { _state.value.currentSong },
        getCachedVpaths = { cachedVpaths },
    )

    /** Similar artists currently steering Auto-DJ (names to display, closest first). */
    val similarArtists: StateFlow<List<String>> = autoDj.similarNames

    /** Set when the user presses next on the last track with Auto-DJ on: the next
     *  DJ pick to be enqueued is played immediately instead of just queued. */
    private var djSkipPending = false
    /** Generation of the current pending skip, so an old safety-timeout can't
     *  clear a newer skip's flag. */
    private var djSkipToken = 0

    // ── Sleep timer ───────────────────────────────────────────────────────────
    /** Wall-clock time (SystemClock.elapsedRealtime) at which playback should pause,
     *  or null when no timer is armed. Checked in the position-polling loop. */
    private var sleepUntilMs: Long? = null

    // ── Scrobble tracking ─────────────────────────────────────────────────────
    /** ID of the last song for which a "now playing" ping was sent. */
    private var scrobbleNowPlayingFiredFor: String? = null
    /** ID of the last song for which a 50% scrobble was sent. */
    private var scrobbleFiredFor: String? = null
    /** Song restored from an earlier session (or another device), until its duration is
     *  known: if it was already past 50 %, that session scrobbled it. */
    private var resumedSongId: String? = null

    /** Cover URL last cached for the widget — only re-download when it changes. */
    private var lastWidgetCoverUrl: String? = null

    // ── Resume-where-you-left-off ─────────────────────────────────────────────
    private val playbackStore = PlaybackStateStore(context)
    /** True until the saved session has been restored, so the position-polling
     *  loop doesn't persist a half-initialised (empty) state over it. */
    private var restoreDone = false
    /** Wall clock of the last position write — throttles the periodic save. */
    private var lastPositionSaveMs = 0L

    // ── Cross-device session ──────────────────────────────────────────────────
    /** Unix ms this device last wrote its queue — compared against the server's
     *  `savedAt` to tell a real handoff from our own write coming back. */
    private var lastLocalSaveAt = 0L
    /** Unix ms of the last publish, throttling the periodic one. */
    private var lastServerSyncAt = 0L
    /** Repository reused across the cross-device calls (keeps one connection
     *  pool); rebuilt only when the server URL changes. */
    private var remoteRepoUrl: String? = null
    private var remoteRepo: VelvetRepository? = null

    private fun repoFor(url: String): VelvetRepository {
        val cached = remoteRepo
        if (cached != null && remoteRepoUrl == url) return cached
        return VelvetRepository(VelvetClient.build(url)).also { remoteRepo = it; remoteRepoUrl = url }
    }

    /** Song id for which the primary (early) Auto-DJ prefetch has already fired. */
    private var prefetchedFor: String? = null
    /** Song id for which the near-end backstop prefetch has fired. Separate from
     *  [prefetchedFor] so a failed early attempt can still be retried before the
     *  track ends. */
    private var prefetchBackstopFor: String? = null

    init {
        PlayerUi.attached()
        val sessionToken = SessionToken(
            context,
            ComponentName(context, PlaybackService::class.java)
        )
        controllerFuture = MediaController.Builder(context, sessionToken).buildAsync()
        controllerFuture?.addListener({
            val ctrl = try { controllerFuture?.get() } catch (e: Exception) { null }
            if (ctrl != null) {
                ctrl.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        _state.update { it.copy(isPlaying = isPlaying) }
                        // Pausing is the moment the user is most likely to leave
                        // — capture the resume point right away.
                        if (!isPlaying) savePlayback() else announceNowPlaying(ctrl)
                    }
                    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                        syncQueueFromPlayer(ctrl)
                    }
                    override fun onRepeatModeChanged(repeatMode: Int) {
                        _state.update { it.copy(repeatMode = repeatMode) }
                        // Auto-DJ may have a next track to find again.
                        prefetchedFor = null
                        prefetchBackstopFor = null
                    }
                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        ctrl.volume = 1f   // restore from any crossfade fade-out
                        syncQueueFromPlayer(ctrl)
                        val idx = ctrl.currentMediaItemIndex
                        val queue = _state.value.queue
                        if (idx in queue.indices) {
                            val song = queue[idx]
                            // jumpTo() already sets coverArtUrl for manual skips/queue
                            // taps, but auto-advance (track end, Auto-DJ enqueue, or a
                            // notification "skip") reaches this listener directly —
                            // without recomputing it here, the artwork (or lack of it)
                            // from the previous track stuck around indefinitely.
                            val coverUrl = cachedSettings?.let { coverArtUrl(it, song) }
                            // The position too: it is part of the resume point saved below.
                            _state.update {
                                it.copy(
                                    queueIndex = idx,
                                    currentSong = song,
                                    coverArtUrl = coverUrl,
                                    currentPositionMs = ctrl.currentPosition.coerceAtLeast(0L),
                                    durationMs = ctrl.duration.takeIf { d -> d != C.TIME_UNSET && d > 0L } ?: 0L,
                                )
                            }
                            // Reset 50% threshold for new track and fire "now playing"
                            scrobbleFiredFor = null
                            // Repeated, the same track counts as a new listen.
                            val repeated = reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
                            if (repeated) scrobbleNowPlayingFiredFor = null
                            announceNowPlaying(ctrl)
                            // New track = new resume point.
                            savePlayback()
                            // Auto-DJ: track artist for cooldown. The next-track
                            // prefetch is deliberately NOT issued here: this listener
                            // also fires for PLAYLIST_CHANGED (the instant a song
                            // starts), and a single-song play is by definition the
                            // last queue item — fetching here put the heavy
                            // candidate-batch request on the server at the exact
                            // moment ExoPlayer was opening the stream, delaying
                            // playback start. The polling loop issues it a couple of
                            // seconds in instead (see startPositionPolling), which is
                            // Velvet's own timing.
                            if (!repeated) autoDj.onTrackChanged(song, autoDjSettings.artistCooldown)
                        }
                    }
                    override fun onTracksChanged(tracks: Tracks) = updateAudioFormat(tracks)
                    override fun onPlayerErrorChanged(error: PlaybackException?) {
                        // Null once the player is prepared again: the message is stale.
                        if (error == null) dismissPlaybackError()
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        _state.update { it.copy(isPlaying = false) }
                        showPlaybackError(error)
                    }
                })
                _state.update { it.copy(repeatMode = ctrl.repeatMode) }
                controllerDeferred.complete(ctrl)
            }
        }, MoreExecutors.directExecutor())

        // Keep server settings live so vpaths (and future token refreshes) are visible
        viewModelScope.launch {
            settingsRepo.settings.collect { cachedSettings = it }
        }
        // Keep Auto-DJ settings in sync with DataStore (live — not first-only)
        viewModelScope.launch {
            settingsRepo.autoDjSettings.collect { settings ->
                autoDjSettings = settings
            }
        }
        // Keep vpaths in sync for Auto-DJ source-folder filtering
        viewModelScope.launch {
            settingsRepo.vpaths.collect { cachedVpaths = it }
        }
        // Ratings given from the widget
        viewModelScope.launch {
            QueueSongs.ratings.collect { (id, rating) -> showRating(id, rating) }
        }
        // Bridge the persistent Auto-DJ flag into PlayerState so the in-app UI
        // (Now Playing toggle, mini-bar toggle) stays live-synced with the
        // DataStore value — the widget writes to that same key.
        viewModelScope.launch {
            settingsRepo.autoDjEnabled.collect { enabled ->
                val wasEnabled = _state.value.autoDjEnabled
                _state.update { it.copy(autoDjEnabled = enabled) }
                if (!enabled && wasEnabled) autoDj.reset()
                if (enabled && !wasEnabled) {
                    // Turning on issues no immediate fetch: the polling loop picks
                    // it up on its next tick (the current track is already past the
                    // early-prefetch mark, so the pick lands right away). Clear the
                    // per-track guards so the current track qualifies again.
                    prefetchedFor = null
                    prefetchBackstopFor = null
                }
                // The _state.copy(autoDjEnabled = enabled) above will re-emit
                // through the throttled snapshot collector below — no need to
                // publish here explicitly.
            }
        }
        // Push the widget's Glance state only when a widget-relevant field
        // actually changes. The map + distinctUntilChanged keeps the 500 ms
        // position-polling loop from re-pushing (which visibly slowed the app).
        viewModelScope.launch {
            _state
                .map { s ->
                    val song = s.currentSong
                    WidgetSnapshot(
                        title         = song?.title ?: song?.name,
                        artist        = song?.artist,
                        filepath      = song?.id?.takeUnless { it.isSubsonicNumericId() },
                        coverArtUrl   = s.coverArtUrl,
                        isPlaying     = s.isPlaying,
                        rating        = (song?.rating ?: 0) / 2,
                        autoDjEnabled = s.autoDjEnabled,
                    )
                }
                .distinctUntilChanged()
                .collect { snap ->
                    val coverChanged = snap.coverArtUrl != lastWidgetCoverUrl
                    // Drop the stale artwork BEFORE the push so the new track
                    // never briefly shows the previous cover.
                    if (coverChanged) {
                        lastWidgetCoverUrl = snap.coverArtUrl
                        deleteWidgetCover(context)
                    }
                    // Push text/buttons first — instant, no network in this path.
                    pushWidgetState(context, snap)
                    if (coverChanged) {
                        // Download OFF the render path, then bump coverVersion so
                        // the composition re-decodes the new file. Without the
                        // bump the snapshot would be identical and the dedup in
                        // pushWidgetState would (correctly) skip the update.
                        cacheWidgetCover(context, snap.coverArtUrl)
                        val version = System.currentTimeMillis()
                        pushWidgetState(context) { it.copy(coverVersion = version) }
                    }
                }
        }
        restoreSavedPlayback()
        startPositionPolling()
    }

    /** Pull the live bitrate / sample rate / channels from the currently selected audio
     *  track's Format — this reflects the actual stream, not just file metadata. */
    private fun updateAudioFormat(tracks: Tracks) {
        val audioFormat: Format? = tracks.groups
            .firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
            ?.let { group ->
                (0 until group.length)
                    .firstOrNull { i -> group.isTrackSelected(i) }
                    ?.let { i -> group.getTrackFormat(i) }
            }
        val bitrateKbps = audioFormat?.bitrate
            ?.takeIf { it != Format.NO_VALUE && it > 0 }
            ?.let { it / 1000 }
        val sampleRate = audioFormat?.sampleRate?.takeIf { it != Format.NO_VALUE && it > 0 }
        val channels = audioFormat?.channelCount?.takeIf { it != Format.NO_VALUE && it > 0 }
        _state.update {
            it.copy(
                audioBitrateKbps = bitrateKbps,
                audioSampleRateHz = sampleRate,
                audioChannels = channels
            )
        }
    }

    // ── Queue ⇄ player ────────────────────────────────────────────────────────

    /**
     * Make our queue match the player's. Queue rows, skips and removals address the
     * player by index, so the two must never differ — and the service adds tracks on
     * its own (widget "next", Auto-DJ fallback).
     *
     * A no-op after our own edits: they update [_state] and the player in the same
     * main-thread step, so the ids already match when the player reports the change.
     */
    private fun syncQueueFromPlayer(ctrl: MediaController) {
        val count = ctrl.mediaItemCount
        if (count == 0) return
        val s = _state.value
        val inSync = s.queue.size == count &&
            s.queue.indices.all { s.queue[it].id == ctrl.getMediaItemAt(it).mediaId }
        if (inSync) return

        val known = s.queue.associateBy { it.id }
        val queue = (0 until count).map { i ->
            val item = ctrl.getMediaItemAt(i)
            known[item.mediaId] ?: QueueSongs.resolve(item)
        }
        val index = ctrl.currentMediaItemIndex.coerceIn(0, queue.lastIndex)
        val song = queue[index]
        _state.update {
            it.copy(
                queue = queue,
                queueIndex = index,
                currentSong = song,
                coverArtUrl = cachedSettings?.let { settings -> coverArtUrl(settings, song) },
            )
        }
        savePlayback()
    }

    /**
     * Pick up a session the service kept alive while the activity was gone. The
     * controller only reports *changes*, so everything already true when we connect
     * (queue, position, playing or not, stream format) has to be read once here.
     */
    private suspend fun adoptLiveSession(ctrl: MediaController, unshuffledIds: List<String>?) {
        val settings = settings()
        _state.update { it.copy(unshuffledIds = unshuffledIds) }
        syncQueueFromPlayer(ctrl)
        val song = _state.value.currentSong ?: return
        val pos = ctrl.currentPosition.coerceAtLeast(0L)
        val dur = ctrl.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        _state.update {
            it.copy(
                isPlaying = ctrl.isPlaying,
                coverArtUrl = coverArtUrl(settings, song),
                currentPositionMs = pos,
                durationMs = dur,
            )
        }
        updateAudioFormat(ctrl.currentTracks)
        // This track was announced (and past 50 %, scrobbled) before we came back.
        scrobbleNowPlayingFiredFor = song.id
        if (dur > 0L && pos >= dur / 2L) scrobbleFiredFor = song.id
        // Give the fresh Auto-DJ engine the artists that just played.
        val s = _state.value
        s.queue.subList((s.queueIndex - 4).coerceAtLeast(0), s.queueIndex + 1)
            .forEach { autoDj.onTrackChanged(it, autoDjSettings.artistCooldown) }
    }

    // ── Resume-where-you-left-off ─────────────────────────────────────────────

    /**
     * Reload the queue / track / position saved by the previous session and hand
     * it to the player **paused**, so the mini bar comes back exactly where the
     * user left it and a single tap resumes. We deliberately don't auto-play:
     * launching the app shouldn't start making noise on its own.
     *
     * When the service still holds a queue (the Activity was destroyed but playback
     * kept going) that live session wins over the saved one: see [adoptLiveSession].
     */
    private fun restoreSavedPlayback() {
        viewModelScope.launch {
            val saved = playbackStore.load()
            val ctrl = controllerDeferred.await()
            lastLocalSaveAt = saved?.savedAt ?: 0L
            if (ctrl.mediaItemCount > 0) {
                adoptLiveSession(ctrl, saved?.unshuffledIds)
                restoreDone = true
                savePlayback()
                return@launch
            }
            if (saved == null || saved.queue.isEmpty()) {
                restoreDone = true
                checkRemoteResume()
                return@launch
            }

            val settings = settings()
            // A song started while the saved session was loading: it stays.
            if (ctrl.mediaItemCount > 0 || _state.value.queue.isNotEmpty()) {
                restoreDone = true
                savePlayback()
                return@launch
            }
            val index = saved.index.coerceIn(0, saved.queue.lastIndex)
            val song = saved.queue[index]
            _state.update {
                it.copy(
                    queue = saved.queue,
                    queueIndex = index,
                    currentSong = song,
                    coverArtUrl = coverArtUrl(settings, song),
                    currentPositionMs = saved.positionMs,
                    unshuffledIds = saved.unshuffledIds,
                )
            }
            resumedSongId = song.id
            val items = saved.queue.map { mediaItem(settings, it) }
            ctrl.setMediaItems(items, index, saved.positionMs)
            ctrl.prepare()          // ready to play, but playWhenReady stays false
            restoreDone = true
            checkRemoteResume()
        }
    }

    // ── Cross-device session ──────────────────────────────────────────────────

    /**
     * Look for a newer queue left on another device. Only offered, never applied
     * on its own, and never while something is already playing here. Runs after
     * the local restore so [lastLocalSaveAt] is known.
     */
    private fun checkRemoteResume() {
        viewModelScope.launch {
            val settings = settings()
            val token = VelvetSession.ensureToken(settings) ?: return@launch
            val remote = repoFor(settings.serverUrl).getRemoteQueue(token) ?: return@launch
            val savedAt = remote.savedAt ?: return@launch
            // Older than what this device already has: nothing to pick up.
            if (savedAt <= lastLocalSaveAt) return@launch
            if (_state.value.isPlaying) return@launch

            val filepaths = remote.queue.mapNotNull { it.filepath?.takeIf { fp -> fp.isNotBlank() } }
            if (filepaths.isEmpty()) return@launch
            val index = remote.idx.coerceIn(0, filepaths.lastIndex)
            // Same track at the same spot as here? Then it is our own write coming
            // back, not a handoff.
            val here = _state.value
            if (here.currentSong?.id == filepaths[index] && here.queue.size == filepaths.size) return@launch

            val entry = remote.queue.getOrNull(index)
            val title = entry?.title?.takeIf { it.isNotBlank() }
                ?: filepaths[index].substringAfterLast('/')
            _state.update {
                it.copy(
                    resumeOffer = ResumeOffer(
                        title = title,
                        filepaths = filepaths,
                        index = index,
                        positionMs = (remote.time * 1000).toLong().coerceAtLeast(0L),
                    )
                )
            }
        }
    }

    /** Load the offered queue and sit at its position, paused. */
    fun acceptResumeOffer() {
        val offer = _state.value.resumeOffer ?: return
        _state.update { it.copy(resumeOffer = null) }
        val before = _state.value
        viewModelScope.launch {
            val settings = settings()
            // One batched metadata call, so the handed-over queue carries artwork
            // and tags instead of bare filepaths.
            val entries = VelvetSession.ensureToken(settings)
                ?.let { repoFor(settings.serverUrl).entriesForFilepaths(it, offer.filepaths) }
                .orEmpty()
            if (entries.isEmpty()) {
                UserMessages.show(R.string.stats_open_failed)
                return@launch
            }
            val index = offer.index.coerceIn(0, entries.lastIndex)
            val song = entries[index]
            val ctrl = controllerDeferred.await()
            // The user started something here while this was loading: it stays.
            val now = _state.value
            if (now.currentSong?.id != before.currentSong?.id || (now.isPlaying && !before.isPlaying)) {
                return@launch
            }
            forgetOldQueue()
            _state.update {
                it.copy(
                    queue = entries,
                    queueIndex = index,
                    currentSong = song,
                    coverArtUrl = coverArtUrl(settings, song),
                    currentPositionMs = offer.positionMs,
                )
            }
            resumedSongId = song.id
            ctrl.setMediaItems(entries.map { mediaItem(settings, it) }, index, offer.positionMs)
            ctrl.prepare()   // ready to play; the user presses play
            savePlayback()
        }
    }

    /** Dismiss the offer for this session. */
    fun dismissResumeOffer() {
        _state.update { it.copy(resumeOffer = null) }
    }

    /**
     * Publish the queue so another device can pick it up. Throttled: the resume
     * point is rewritten every 5 s while playing and that must not become a
     * request each time. A pause or stop always publishes, since that is when
     * the user is most likely to move to another device.
     */
    private fun syncQueueToServer(playing: Boolean, savedAt: Long) {
        val s = _state.value
        if (s.queue.isEmpty()) return
        // Publish the same stamp the local save used: a server copy even a few
        // milliseconds newer than ours would look like another device's queue on
        // the next start and offer us our own session back.
        if (playing && savedAt - lastServerSyncAt < SERVER_SYNC_INTERVAL_MS) return
        lastServerSyncAt = savedAt
        viewModelScope.launch {
            val settings = settings()
            val token = VelvetSession.ensureToken(settings) ?: return@launch
            repoFor(settings.serverUrl).saveRemoteQueue(
                token,
                VelvetSavedQueue(
                    queue = s.queue.map {
                        VelvetQueueEntry(
                            filepath = it.id,
                            title = it.title,
                            artist = it.artist,
                            album = it.album,
                        )
                    },
                    idx = s.queueIndex,
                    time = s.currentPositionMs / 1000.0,
                    playing = playing,
                    savedAt = savedAt,
                )
            )
        }
    }

    private companion object {
        /** How often the resume point is rewritten while playing. */
        const val POSITION_SAVE_INTERVAL_MS = 5_000L

        /** How far into a track the next Auto-DJ pick is prefetched. Late enough
         *  that the stream is up and playing (firing at the transition instant
         *  once cost a ~2-minute start delay), early enough that a manual skip
         *  is an instant queue advance instead of a full fetch+score round-trip.
         *  Raise this if a slow server hiccups around the 2 s mark. */
        const val EARLY_PREFETCH_MS = 2_000L

        /** Minimum gap between queue publishes while playing. A pause or stop
         *  always publishes, so a handoff is never more than one pause stale. */
        const val SERVER_SYNC_INTERVAL_MS = 30_000L

        /** How long a track removed from the queue can be put back. */
        const val UNDO_MS = 8_000L
    }

    /** Persist queue + index + position. Called on meaningful changes. */
    private fun savePlayback() {
        if (!restoreDone) return
        val s = _state.value
        if (s.queue.isEmpty()) return
        lastLocalSaveAt = System.currentTimeMillis()
        viewModelScope.launch {
            playbackStore.save(
                SavedPlayback(
                    queue = s.queue,
                    index = s.queueIndex,
                    positionMs = s.currentPositionMs,
                    savedAt = lastLocalSaveAt,
                    unshuffledIds = s.unshuffledIds,
                )
            )
        }
        // Publish for other devices (throttled while playing — see the method).
        syncQueueToServer(s.isPlaying, lastLocalSaveAt)
    }

    // ── Position polling ──────────────────────────────────────────────────────

    private fun startPositionPolling() {
        viewModelScope.launch {
            while (true) {
                delay(500)
                if (!controllerDeferred.isCompleted) continue
                val ctrl = controllerDeferred.getCompleted()
                val pos = ctrl.currentPosition.coerceAtLeast(0L)
                val dur = if (ctrl.duration != C.TIME_UNSET && ctrl.duration > 0L)
                    ctrl.duration else 0L
                // Only update position/duration — isPlaying is managed by Player.Listener
                _state.update { it.copy(currentPositionMs = pos, durationMs = dur) }
                // Persist the resume point every ~5 s while playing. Throttled so
                // we're not rewriting the queue JSON twice a second.
                val nowMs = android.os.SystemClock.elapsedRealtime()
                if (ctrl.isPlaying && nowMs - lastPositionSaveMs >= POSITION_SAVE_INTERVAL_MS) {
                    lastPositionSaveMs = nowMs
                    savePlayback()
                }
                // 50% scrobble threshold — only for a track that is actually playing
                val song = _state.value.currentSong
                if (song != null && dur > 0L) {
                    val pastHalf = pos >= dur / 2L
                    if (song.id == resumedSongId) {
                        resumedSongId = null
                        if (pastHalf) scrobbleFiredFor = song.id
                    }
                    if (pastHalf && ctrl.isPlaying && scrobbleFiredFor != song.id) {
                        scrobbleFiredFor = song.id
                        fireScrobble(song)
                    }
                }
                // Sleep timer: pause once the armed deadline passes, and keep the
                // remaining-time readout in the state fresh for the UI.
                val until = sleepUntilMs
                if (until != null) {
                    val remaining = until - android.os.SystemClock.elapsedRealtime()
                    if (remaining <= 0L) {
                        sleepUntilMs = null
                        ctrl.pause()
                        _state.update { it.copy(sleepRemainingMs = null) }
                    } else {
                        _state.update { it.copy(sleepRemainingMs = remaining) }
                    }
                }
                // Auto-DJ crossfade: fade the current track out in the last N seconds.
                // Not into the same track again.
                val crossSec =
                    if (_state.value.autoDjEnabled && _state.value.repeatMode != Player.REPEAT_MODE_ONE)
                        autoDjSettings.crossfadeDurationSec
                    else 0
                if (crossSec > 0 && dur > crossSec * 1000L && pos >= dur - crossSec * 1000L) {
                    ctrl.volume = ((dur - pos).toFloat() / (crossSec * 1000f)).coerceIn(0f, 1f)
                } else if (ctrl.volume < 1f) {
                    // Seeked back into the track, or Auto-DJ / the crossfade switched off
                    // mid-fade: the rest would stay quiet.
                    ctrl.volume = 1f
                }
                if (_state.value.autoDjAdds) {
                    // Prefetch the next Auto-DJ pick as soon as the current track is
                    // the last queued one — Velvet's current timing. Firing ~2 s in
                    // (not at the transition instant, which used to stall the start)
                    // means the pick is already queued, so a manual skip is an
                    // instant advance instead of a full fetch+score round-trip.
                    val s = _state.value
                    val cur = s.currentSong
                    if (cur != null && s.queueIndex == s.queue.lastIndex) {
                        if (prefetchedFor != cur.id) {
                            if (pos >= EARLY_PREFETCH_MS) {
                                prefetchedFor = cur.id
                                autoDj.fetchNext(viewModelScope)
                            }
                        } else if (prefetchBackstopFor != cur.id && dur > 0L &&
                            dur - pos <= maxOf(25, crossSec + 15) * 1000L
                        ) {
                            // Backstop: still at the last item late in the track, so
                            // the early attempt returned nothing — try once more.
                            prefetchBackstopFor = cur.id
                            autoDj.fetchNext(viewModelScope)
                        }
                    }
                }
            }
        }
    }

    // ── Playback ──────────────────────────────────────────────────────────────

    fun playSong(song: EntryDto) {
        PlayContext.source = PlayContext.MANUAL
        forgetOldQueue()
        viewModelScope.launch {
            val settings = settings()
            val coverUrl = coverArtUrl(settings, song)
            _state.update {
                it.copy(currentSong = song, queue = listOf(song), queueIndex = 0, coverArtUrl = coverUrl)
            }
            val ctrl = controllerDeferred.await()
            ctrl.setMediaItem(mediaItem(settings, song))
            ctrl.prepare()
            ctrl.play()
        }
    }

    /**
     * Replace the queue with [songs] and play from the first. [source] says where the
     * list came from (a [PlayContext] value) and is reported to Velvet with each play.
     */
    fun playQueue(songs: List<EntryDto>, source: String = PlayContext.MANUAL) =
        startQueue(songs, source, unshuffledIds = null)

    /** Replace the queue with [songs] in a random order. Shuffle shows as on, and switching
     *  it off puts what is left back in the order given here. */
    fun playShuffled(songs: List<EntryDto>) =
        startQueue(songs.shuffled(), PlayContext.SHUFFLE, unshuffledIds = songs.map { it.id })

    private fun startQueue(songs: List<EntryDto>, source: String, unshuffledIds: List<String>?) {
        if (songs.isEmpty()) return
        PlayContext.source = source
        forgetOldQueue()
        viewModelScope.launch {
            val settings = settings()
            val first = songs[0]
            val coverUrl = coverArtUrl(settings, first)
            _state.update {
                it.copy(
                    queue = songs,
                    queueIndex = 0,
                    currentSong = first,
                    coverArtUrl = coverUrl,
                    unshuffledIds = unshuffledIds,
                )
            }
            val items = songs.map { mediaItem(settings, it) }
            val ctrl = controllerDeferred.await()
            ctrl.setMediaItems(items)
            ctrl.prepare()
            ctrl.play()
        }
    }

    /**
     * Remove the track at [index] from the queue.
     * Removing the currently playing track is a no-op (use skip instead).
     * Tracks before the current index shift the index down by one.
     * [undoRemove] can put it back for the next [UNDO_MS].
     */
    fun removeFromQueue(index: Int) {
        val q = _state.value
        if (index !in q.queue.indices || index == q.queueIndex) return
        val newQueue = q.queue.toMutableList().apply { removeAt(index) }
        val newIndex = if (index < q.queueIndex) q.queueIndex - 1 else q.queueIndex
        val removed = RemovedTrack(q.queue[index], index)
        _state.update { it.copy(queue = newQueue, queueIndex = newIndex, removedTrack = removed) }
        viewModelScope.launch { controllerDeferred.await().removeMediaItem(index) }
        savePlayback()
        viewModelScope.launch {
            kotlinx.coroutines.delay(UNDO_MS)
            // Not if another track was removed since: that one has its own delay.
            _state.update { if (it.removedTrack === removed) it.copy(removedTrack = null) else it }
        }
    }

    /** Put the last removed track back where it was. */
    fun undoRemove() {
        val removed = _state.value.removedTrack ?: return
        insertIntoQueue(removed.song) { q ->
            // Gone meanwhile: already put back, or the queue was replaced.
            if (q.removedTrack === removed) removed.index else null
        }
    }

    /**
     * Empty the queue and stop playback.
     *
     * The resume point goes with it, locally **and** on the server: an empty
     * queue is published carrying a fresh `savedAt` so the next start doesn't
     * offer back the session the user just threw away. [checkRemoteResume]
     * ignores an empty remote queue, so the write only has to be the newest one.
     */
    fun clearQueue() {
        val stamp = System.currentTimeMillis()
        lastLocalSaveAt = stamp
        lastServerSyncAt = stamp
        forgetOldQueue()
        _state.update {
            it.copy(
                queue = emptyList(),
                queueIndex = 0,
                currentSong = null,
                coverArtUrl = null,
                isPlaying = false,
                currentPositionMs = 0L,
                durationMs = 0L,
                audioBitrateKbps = null,
                audioSampleRateHz = null,
                audioChannels = null,
            )
        }
        dismissPlaybackError()
        viewModelScope.launch {
            val ctrl = controllerDeferred.await()
            ctrl.stop()
            ctrl.clearMediaItems()
        }
        viewModelScope.launch {
            playbackStore.clear()
            val settings = settings()
            val token = VelvetSession.ensureToken(settings) ?: return@launch
            repoFor(settings.serverUrl).saveRemoteQueue(
                token,
                VelvetSavedQueue(queue = emptyList(), idx = 0, time = 0.0, playing = false, savedAt = stamp)
            )
        }
    }

    /**
     * Move the queued track at [from] to [to] — in our state and in the player
     * (`moveMediaItem` doesn't interrupt playback). The playing index follows the
     * current track if it moved, or shifts by one when another track crosses it.
     */
    fun moveQueueItem(from: Int, to: Int) {
        val q = _state.value
        if (from == to || from !in q.queue.indices || to !in q.queue.indices) return
        val newQueue = q.queue.toMutableList().apply { add(to, removeAt(from)) }
        val cur = q.queueIndex
        val newIndex = when {
            from == cur -> to
            from < cur && to >= cur -> cur - 1
            from > cur && to <= cur -> cur + 1
            else -> cur
        }
        _state.update { it.copy(queue = newQueue, queueIndex = newIndex) }
        viewModelScope.launch { controllerDeferred.await().moveMediaItem(from, to) }
        savePlayback()
    }

    /**
     * Append [song] to the end of the current queue without interrupting playback.
     * If nothing is playing, falls back to [playSong] and starts playback immediately.
     */
    fun addToQueue(song: EntryDto) {
        viewModelScope.launch {
            val settings = settings()
            val ctrl = controllerDeferred.await()
            if (_state.value.queue.isEmpty()) {
                playSong(song)
                return@launch
            }
            _state.update { it.copy(queue = it.queue + song) }
            ctrl.addMediaItem(mediaItem(settings, song))
            savePlayback()
        }
    }

    /** Queue [song] right after the current track. Plays it if the queue is empty. */
    fun playNext(song: EntryDto) = insertIntoQueue(song) { it.queueIndex + 1 }

    /**
     * Insert [song] at the position [positionIn] gives for the queue as it is at that
     * moment (null = don't), without interrupting playback. Ends any pending undo: the
     * position it remembers no longer holds, or it has just been used.
     */
    private fun insertIntoQueue(song: EntryDto, positionIn: (PlayerState) -> Int?) {
        viewModelScope.launch {
            val settings = settings()
            val ctrl = controllerDeferred.await()
            // From here on nothing suspends: our queue and the player's change together.
            val q = _state.value
            val at = positionIn(q)?.coerceIn(0, q.queue.size) ?: return@launch
            if (q.queue.isEmpty()) {
                playSong(song)
                return@launch
            }
            _state.update {
                it.copy(
                    queue = q.queue.toMutableList().apply { add(at, song) },
                    queueIndex = if (at <= q.queueIndex) q.queueIndex + 1 else q.queueIndex,
                    removedTrack = null,
                )
            }
            ctrl.addMediaItem(at, mediaItem(settings, song))
            savePlayback()
        }
    }

    /**
     * Append an Auto-DJ pick (the orchestrator's enqueue path). Same as
     * [addToQueue], but if the user is waiting on an on-demand skip
     * ([djSkipPending]) it also advances to the just-appended track and plays —
     * the race-free spot to do so is here, after the actual `addMediaItem`.
     * Kept separate from [addToQueue] so a manual add-to-queue swipe can never
     * trigger an accidental skip.
     *
     * A pick that lands after the queue was cleared, Auto-DJ switched off or the queue set
     * to repeat is dropped: it must never restart the music the user just stopped.
     */
    private fun enqueueDjTrack(song: EntryDto) {
        viewModelScope.launch {
            val settings = settings()
            val ctrl = controllerDeferred.await()
            if (_state.value.queue.isEmpty() || !_state.value.autoDjAdds) {
                djSkipPending = false
                return@launch
            }
            _state.update { it.copy(queue = it.queue + song) }
            ctrl.addMediaItem(mediaItem(settings, song))
            savePlayback()
            if (djSkipPending) {
                djSkipPending = false
                val idx = _state.value.queue.lastIndex
                _state.update {
                    it.copy(queueIndex = idx, currentSong = song, coverArtUrl = coverArtUrl(settings, song))
                }
                ctrl.seekTo(idx, 0L)
                ctrl.play()
            }
        }
    }

    /**
     * The queue is being emptied or replaced: forget the Auto-DJ search made for the old
     * one, a skip waiting for it, the per-track prefetch guards, the track that could be
     * put back into it, and the order it had before being shuffled.
     */
    private fun forgetOldQueue() {
        _state.update { it.copy(removedTrack = null, unshuffledIds = null) }
        autoDj.cancelFetch()
        djSkipPending = false
        prefetchedFor = null
        prefetchBackstopFor = null
    }

    // ── Playlist management ───────────────────────────────────────────────────

    private var playlistsJob: Job? = null

    /**
     * Load the user's playlists for the "Add to playlist" picker. Asked again each time it
     * opens, as playlists can be created, renamed or deleted elsewhere; the ones already
     * known stay on screen meanwhile.
     */
    fun loadPlaylists() {
        playlistsJob?.cancel()
        playlistsJob = viewModelScope.launch {
            val settings = settings()
            if (!settings.isConfigured) return@launch
            val token = VelvetSession.ensureToken(settings) ?: return@launch
            val velvet = VelvetRepository(VelvetClient.build(settings.serverUrl))
            val r = velvet.getPlaylists(token)
            // The repository turns a cancellation into an ordinary error.
            ensureActive()
            when (r) {
                is Result.Error -> {}
                is Result.Success -> {
                    val counts = _playlists.value.associate { it.name to it.songCount }
                    _playlists.update { r.data.map { it.copy(songCount = counts[it.name] ?: it.songCount) } }
                    // Refresh real song counts in parallel (getall count is denormalized)
                    val refreshed = r.data.map { playlist ->
                        async {
                            val loaded = velvet.loadPlaylist(token, playlist.name)
                            if (loaded is Result.Success) playlist.copy(songCount = loaded.data.size)
                            else playlist
                        }
                    }.awaitAll()
                    _playlists.update { refreshed }
                }
            }
        }
    }

    /**
     * Append [song] to [playlistName]; the user is told if it fails. Used both by the Now
     * Playing "Add to playlist" button (with the current song) and the queue's
     * swipe-right gesture (with an arbitrary queued song). Subsonic numeric-ID
     * songs (search results) are skipped — they can't be added to a native
     * playlist, which keys on filepath.
     */
    fun addSongToPlaylist(song: EntryDto, playlistName: String) {
        if (song.id.isSubsonicNumericId()) return
        viewModelScope.launch {
            val settings = settings()
            val token = VelvetSession.ensureToken(settings)
            val result = token?.let {
                VelvetRepository(VelvetClient.build(settings.serverUrl))
                    .addSongToPlaylist(it, song.id, playlistName)
            }
            if (result !is Result.Success) UserMessages.show(R.string.playlist_error_add, playlistName)
        }
    }

    /** Create a new playlist, add [song] to it, then refresh the cached list. */
    fun createPlaylistAndAddSong(song: EntryDto, playlistName: String) {
        if (song.id.isSubsonicNumericId()) return
        viewModelScope.launch {
            val settings = settings()
            val token = VelvetSession.ensureToken(settings)
            val result = token?.let {
                VelvetRepository(VelvetClient.build(settings.serverUrl))
                    .createPlaylistAndAddSong(it, playlistName, song.id)
            }
            if (result !is Result.Success) UserMessages.show(R.string.playlist_error_add, playlistName)
            loadPlaylists()
        }
    }

    fun jumpTo(index: Int) {
        val song = _state.value.queue.getOrNull(index) ?: return
        viewModelScope.launch {
            val settings = settings()
            val ctrl = controllerDeferred.await()
            if (_state.value.queue.getOrNull(index)?.id != song.id) return@launch // queue replaced
            val coverUrl = coverArtUrl(settings, song)
            _state.update {
                it.copy(queueIndex = index, currentSong = song, coverArtUrl = coverUrl, currentPositionMs = 0L)
            }
            ctrl.seekTo(index, 0L)
        }
    }

    fun playPause() {
        viewModelScope.launch {
            controllerDeferred.await().togglePlayPause()
        }
    }

    fun skipNext() {
        val q = _state.value
        // A track is already queued (normal queue, or the Auto-DJ prefetch) — jump
        // straight to it. This is the common path now that the prefetch fires a
        // couple of seconds into the track rather than near its end.
        q.nextIndex?.let { jumpTo(it); return }
        // Last track with Auto-DJ on and nothing queued: the prefetch hasn't run yet
        // or came back empty, so generate the next pick on demand and advance to it
        // when it lands — mirrors Velvet's next() → autoDJFetch(). Native music
        // only; search-result (Subsonic numeric-id) tracks can't seed Auto-DJ.
        val cur = q.currentSong ?: return
        if (q.autoDjAdds && !cur.id.isSubsonicNumericId()) {
            djSkipPending = true
            val token = ++djSkipToken
            autoDj.fetchNext(viewModelScope, onUnavailable = {
                if (djSkipToken == token) djSkipPending = false
            })
            // Safety: if an already-in-flight prefetch (started without the
            // callback above) fails, clear the flag so it can't auto-advance a
            // much later prefetch. Token-guarded so it never clears a newer skip.
            viewModelScope.launch {
                kotlinx.coroutines.delay(15_000)
                if (djSkipToken == token) djSkipPending = false
            }
        }
    }

    fun skipPrev() {
        _state.value.previousIndex?.let { jumpTo(it) }
    }

    // ── Repeat and shuffle ────────────────────────────────────────────────────

    /**
     * Off → whole queue → this track → off. Auto-DJ stays on while the queue repeats but adds
     * nothing ([PlayerState.autoDjAdds]), and carries on afterwards. Turning Auto-DJ on ends
     * such a repeat (see PlaybackService).
     */
    fun cycleRepeat() {
        viewModelScope.launch {
            val ctrl = controllerDeferred.await()
            ctrl.repeatMode = when (ctrl.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
        }
    }

    /**
     * Put the tracks still to play in a random order, or back in the one they had. The queue
     * itself is reordered rather than the player's own shuffle mode used: the queue page then
     * shows what really comes next, and everything here counts places in that queue.
     */
    fun toggleShuffle() {
        viewModelScope.launch {
            val settings = settings()
            val ctrl = controllerDeferred.await()
            val q = _state.value
            if (!q.canShuffle || q.queueIndex !in q.queue.indices) return@launch
            val current = q.queueIndex
            val original = q.unshuffledIds
            val queue = if (original == null) shuffledQueue(q.queue, current, q.wraps)
                        else unshuffledQueue(q.queue, current, original, q.wraps)
            _state.update {
                it.copy(
                    queue = queue,
                    unshuffledIds = if (original == null) q.queue.map { song -> song.id } else null,
                    removedTrack = null,
                )
            }
            // Around the current track, which goes on playing.
            for ((from, to) in listOf(current + 1 to queue.size, 0 to current)) {
                val part = queue.subList(from, to)
                if (part != q.queue.subList(from, to)) {
                    ctrl.replaceMediaItems(from, to, part.map { mediaItem(settings, it) })
                }
            }
            savePlayback()
        }
    }

    /** Playback position right now; [PlayerState.currentPositionMs] is up to half a second old. */
    fun livePositionMs(): Long =
        if (controllerDeferred.isCompleted) controllerDeferred.getCompleted().currentPosition.coerceAtLeast(0L)
        else _state.value.currentPositionMs

    private var seekSaveJob: Job? = null

    fun seekTo(positionMs: Long) {
        _state.update { it.copy(currentPositionMs = positionMs) }
        viewModelScope.launch { controllerDeferred.await().seekTo(positionMs) }
        // The periodic save only runs while playing: a seek made on pause would be lost.
        seekSaveJob?.cancel()
        seekSaveJob = viewModelScope.launch {
            delay(1_000)
            if (!_state.value.isPlaying) savePlayback()
        }
    }

    // ── Sleep timer ───────────────────────────────────────────────────────────

    /** Arm the sleep timer for [minutes] from now; playback pauses when it fires.
     *  Re-arming replaces any existing timer. The countdown lives only in memory. */
    fun setSleepTimer(minutes: Int) {
        if (minutes <= 0) { cancelSleepTimer(); return }
        val durationMs = minutes * 60_000L
        sleepUntilMs = android.os.SystemClock.elapsedRealtime() + durationMs
        _state.update { it.copy(sleepRemainingMs = durationMs) }
    }

    /** Disarm the sleep timer, if any. */
    fun cancelSleepTimer() {
        sleepUntilMs = null
        _state.update { it.copy(sleepRemainingMs = null) }
    }

    // ── Auto-DJ toggle ────────────────────────────────────────────────────────

    /**
     * Toggle the persistent Auto-DJ flag. The DataStore observer above bridges
     * the value change into [PlayerState.autoDjEnabled] and handles the
     * turn-on / turn-off side effects (fetch-if-at-last / reset). Writing to
     * DataStore instead of state directly ensures the widget sees the flag from
     * outside the app and vice-versa.
     */
    fun toggleAutoDj() {
        val next = !_state.value.autoDjEnabled
        viewModelScope.launch { settingsRepo.saveAutoDjEnabled(next) }
    }

    /**
     * Turn Auto-DJ on from the Home screen: it carries on from the current track, or from
     * [song] when nothing is loaded. Music starts if it was not playing.
     */
    fun startAutoDjFrom(song: EntryDto) {
        val s = _state.value
        when {
            s.currentSong == null -> playSong(song)
            !s.isPlaying -> playPause()
        }
        if (!s.autoDjEnabled) toggleAutoDj()
    }

    // ── Share ─────────────────────────────────────────────────────────────────

    /**
     * @param expiryDays Number of days until the link expires, as entered in the
     *                   share dialog's "days until expiration" field (mirrors Velvet
     *                   Velvet); null → permanent link.
     */
    fun shareCurrentSong(expiryDays: Int? = null) {
        val song = _state.value.currentSong ?: return
        _state.update { it.copy(shareLoading = true, shareUrl = null) }
        viewModelScope.launch {
            val settings = settings()
            val shareUrl = if (song.id.isSubsonicNumericId()) {
                // Song from getRandomSongs — has a real Subsonic integer ID
                val api = SubsonicClient.build(settings.serverUrl, settings.username, settings.password)
                when (val r = SubsonicRepository(api).createShare(song.id, expiryDays)) {
                    is Result.Success -> r.data.url
                    is Result.Error   -> { shareFailed(); return@launch }
                }
            } else {
                // Velvet native song — use filepath with native share endpoint
                val token = VelvetSession.ensureToken(settings) ?: run { shareFailed(); return@launch }
                val velvet = VelvetRepository(VelvetClient.build(settings.serverUrl))
                when (val r = velvet.share(token, song.id, expiryDays)) {
                    is Result.Success -> settings.serverUrl.trimEnd('/') + "/shared/${r.data}"
                    is Result.Error   -> { shareFailed(); return@launch }
                }
            }
            _state.update { it.copy(shareLoading = false, shareUrl = shareUrl) }
        }
    }

    private fun shareFailed() {
        _state.update { it.copy(shareLoading = false) }
        UserMessages.show(R.string.share_failed)
    }

    /**
     * Create a public share link for the *entire current queue* as a single shared
     * playlist (mirrors Velvet's "share queue" behaviour). Only native
     * filepath-identified songs can be shared this way — Subsonic search-result
     * songs (numeric IDs) are silently skipped from the shared playlist.
     *
     * @param expiryDays Number of days until the link expires; null → permanent link.
     */
    fun shareQueue(expiryDays: Int? = null) {
        val filepaths = _state.value.queue.map { it.id }.filterNot { it.isSubsonicNumericId() }
        if (filepaths.isEmpty()) {
            UserMessages.show(R.string.player_share_queue_empty)
            return
        }
        _state.update { it.copy(shareLoading = true, shareUrl = null) }
        viewModelScope.launch {
            val settings = settings()
            val token = VelvetSession.ensureToken(settings) ?: run { shareFailed(); return@launch }
            val velvet = VelvetRepository(VelvetClient.build(settings.serverUrl))
            when (val r = velvet.shareQueue(token, filepaths, expiryDays)) {
                is Result.Success -> {
                    val url = settings.serverUrl.trimEnd('/') + "/shared/${r.data}"
                    _state.update { it.copy(shareLoading = false, shareUrl = url) }
                }
                is Result.Error -> shareFailed()
            }
        }
    }

    /**
     * Save every native (filepath-identified) song in the current queue as a new
     * playlist named [name], in a single bulk save. Subsonic numeric-ID songs
     * (search results) are skipped since the native playlist endpoint keys on
     * filepath. Refreshes the cached playlist list on success; the user is told if it
     * fails, including when the name is already in use.
     */
    fun saveQueueAsPlaylist(name: String) {
        val filepaths = _state.value.queue.map { it.id }.filterNot { it.isSubsonicNumericId() }
        if (filepaths.isEmpty() || name.isBlank()) return
        viewModelScope.launch {
            val settings = settings()
            val token = VelvetSession.ensureToken(settings)
            val result = token?.let {
                VelvetRepository(VelvetClient.build(settings.serverUrl))
                    .createPlaylistWithSongs(it, name.trim(), filepaths)
            }
            when {
                result is Result.Success -> loadPlaylists()
                result is Result.Error && result.code == VelvetRepository.NAME_TAKEN ->
                    UserMessages.show(R.string.playlist_name_taken, name.trim())
                else -> UserMessages.show(R.string.playlist_error_save_queue)
            }
        }
    }

    /**
     * Rate the currently playing track — Now Playing screen only (mini player has no room).
     * Sharesonic shows 0–5 stars; Velvet's native scale is 0–10 (half-star precision),
     * so [stars] is doubled before being sent. Tapping the already-set star clears the rating.
     *
     * Native ratings need a filepath identifier — only available for songs browsed via
     * file-explorer / shuffle / Auto-DJ (their `id` IS the filepath). Subsonic search-result
     * songs carry a numeric ID instead and aren't ratable through this native endpoint.
     */
    fun rateCurrentSong(stars: Int) {
        val song = _state.value.currentSong ?: return
        if (song.id.isSubsonicNumericId()) return

        // `song.rating` is stored on the **native 0–10** scale (half-star precision);
        // [stars] arrives on the **UI 0–5** scale (the tapped star's index). The two
        // must be converted to the same scale before comparing — comparing them
        // directly was the bug that made tapping a star behave erratically (it would
        // "toggle off" stars that weren't actually active, or leave the wrong rating
        // stored on the EntryDto, which the UI then divided by 2 a second time).
        val currentStars = (song.rating ?: 0) / 2
        val newStars = if (currentStars == stars) 0 else stars
        val newRatingNative = newStars.takeIf { it > 0 }?.times(2)

        // Optimistic update — reflect immediately in currentSong and the queue entry.
        showRating(song.id, newRatingNative)
        QueueSongs.setRating(song.id, newRatingNative)

        viewModelScope.launch {
            // One at a time: two quick taps could otherwise reach the server the wrong way
            // round and leave it with the first one.
            ratingCalls.withLock {
                val settings = settings()
                val result = VelvetSession.ensureToken(settings)?.let { token ->
                    // rateSong() expects the UI 0–5 scale and doubles it internally — pass `newStars`, not the native value.
                    VelvetRepository(VelvetClient.build(settings.serverUrl))
                        .rateSong(token, song.id, newStars.takeIf { it > 0 })
                }
                // A cancelled call comes back as an ordinary error.
                ensureActive()
                if (result !is Result.Success) {
                    UserMessages.show(R.string.rating_failed)
                    // Keep state truthful to what the server holds, unless the song was
                    // rated again since: that tap has its own call.
                    val shown = _state.value.queue.firstOrNull { it.id == song.id }
                    if (shown == null || shown.rating == newRatingNative) {
                        showRating(song.id, song.rating)
                        QueueSongs.setRating(song.id, song.rating)
                    }
                }
            }
        }
    }

    private val ratingCalls = Mutex()

    /** Put [rating] (native 0–10 scale, so the UI's `/ 2` stays correct) on song [id],
     *  wherever it is in the queue. */
    private fun showRating(id: String, rating: Int?) {
        fun rated(s: EntryDto) = if (s.id == id && s.rating != rating) s.copy(rating = rating) else s
        _state.update { it.copy(currentSong = it.currentSong?.let(::rated), queue = it.queue.map(::rated)) }
    }

    fun clearShare() = _state.update { it.copy(shareUrl = null) }

    // ── Playback errors ───────────────────────────────────────────────────────

    /** The message about the track that couldn't be played, while it is still true. */
    private var playbackError: UserMessages.Message? = null

    private fun showPlaybackError(error: PlaybackException) {
        val message = UserMessages.Message(
            text = UserMessages.Text(
                R.string.player_error_title,
                _state.value.currentSong?.displayName.orEmpty(),
            ),
            detail = playbackErrorReason(error),
            // The player is stopped: play prepares it again, from where it was.
            action = UserMessages.Action(R.string.common_retry) { playPause() },
        )
        playbackError = message
        UserMessages.show(message)
    }

    private fun dismissPlaybackError() {
        playbackError?.let { UserMessages.dismiss(it) }
        playbackError = null
    }

    private fun playbackErrorReason(error: PlaybackException): UserMessages.Text {
        // The HTTP status only reaches the app in the text: the exception itself stays in
        // the service.
        val technical = error.cause?.message?.takeIf { it.isNotBlank() } ?: error.errorCodeName
        return when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
                UserMessages.Text(R.string.player_error_network)
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
                UserMessages.Text(R.string.player_error_missing)
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
                if (technical.endsWith(": 404")) UserMessages.Text(R.string.player_error_missing)
                else UserMessages.Text(R.string.player_error_other, technical)
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
                UserMessages.Text(R.string.player_error_format)
            else -> UserMessages.Text(R.string.player_error_other, technical)
        }
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    override fun onCleared() {
        PlayerUi.detached()
        dismissPlaybackError() // its button needs this model
        if (controllerDeferred.isCompleted) {
            controllerDeferred.getCompleted().release()
        }
        MediaController.releaseFuture(controllerFuture ?: return)
        super.onCleared()
    }

    // ── Scrobble ──────────────────────────────────────────────────────────────

    /** Send the "now playing" ping, once per track and only if it is actually playing:
     *  a session restored paused at launch is not being listened to. */
    private fun announceNowPlaying(ctrl: MediaController) {
        val song = _state.value.currentSong ?: return
        if (!ctrl.isPlaying || song.id == scrobbleNowPlayingFiredFor) return
        scrobbleNowPlayingFiredFor = song.id
        fireNowPlaying(song)
    }

    /**
     * Send a "now playing" notification when a track starts.
     * - Filepath song → ListenBrainz playing-now via native Velvet API
     * - Integer-ID song (search3) → Subsonic scrobble.view submission=false
     * Fire-and-forget — silently ignored if services are not configured.
     */
    private fun fireNowPlaying(song: EntryDto) {
        viewModelScope.launch {
            val settings = settings()
            if (!settings.isConfigured) return@launch
            if (song.id.isSubsonicNumericId()) {
                SubsonicRepository(
                    SubsonicClient.build(settings.serverUrl, settings.username, settings.password)
                ).scrobble(song.id, submission = false)
            } else {
                val token = VelvetSession.ensureToken(settings) ?: return@launch
                VelvetRepository(VelvetClient.build(settings.serverUrl))
                    .listenBrainzNowPlaying(token, song.id)
            }
        }
    }

    /**
     * Submit a scrobble when 50% of a track has been played.
     * - Filepath song → Last.fm + ListenBrainz via native Velvet API
     * - Integer-ID song (search3) → Subsonic scrobble.view submission=true
     * Fire-and-forget — silently ignored if services are not configured.
     */
    private fun fireScrobble(song: EntryDto) {
        viewModelScope.launch {
            val settings = settings()
            if (!settings.isConfigured) return@launch
            if (song.id.isSubsonicNumericId()) {
                SubsonicRepository(
                    SubsonicClient.build(settings.serverUrl, settings.username, settings.password)
                ).scrobble(song.id, submission = true)
            } else {
                val token = VelvetSession.ensureToken(settings) ?: return@launch
                VelvetRepository(VelvetClient.build(settings.serverUrl))
                    .scrobble(token, song.id)
            }
        }
    }

    // ── Track metadata (for the Now Playing info dialog) ────────────────────────

    /**
     * Lyrics for [song], timed when the server has the timing. No lines = none found;
     * Result.Error = network/server failure. The server matches on artist+title and uses the DB
     * duration for [song]'s filepath, so it works regardless of how the song was queued.
     */
    suspend fun fetchLyrics(song: EntryDto): Result<SongLyrics> {
        val settings = settings()
        val token = VelvetSession.ensureToken(settings)
            ?: return Result.Error("Not authenticated")
        val repo = VelvetRepository(VelvetClient.build(settings.serverUrl))
        val title = song.title?.takeIf { it.isNotBlank() }
            ?: song.name?.takeIf { it.isNotBlank() }
            ?: song.path?.substringAfterLast('/').orEmpty()
        return repo.getLyrics(
            token = token,
            artist = song.artist.orEmpty(),
            title = title,
            filepath = song.path.orEmpty(),
            durationSeconds = song.duration ?: 0
        )
    }

    /** Seek bar heights already fetched, by server and song. */
    private val waveforms = LruCache<String, FloatArray>(50)

    /**
     * Seek bar heights showing how loud [song] is over time, or null when unknown (server
     * unreachable or without ffmpeg). The first request for a track makes the server decode
     * it, which takes seconds; [prefetch] lets the track being played go first.
     */
    suspend fun waveform(song: EntryDto, prefetch: Boolean = false): FloatArray? {
        if (song.id.isSubsonicNumericId()) return null
        val settings = settings()
        val key = "${settings.serverUrl}|${song.id}"
        waveforms.get(key)?.let { return it }
        val token = VelvetSession.ensureToken(settings) ?: return null
        // Decoding an hour-long mix can outlast the normal timeout.
        val repo = VelvetRepository(VelvetClient.buildLongTimeout(settings.serverUrl))
        val levels = repo.getWaveform(token, (song.path ?: song.id).trimStart('/'), prefetch)
        return (levels as? Result.Success)?.data?.let(::waveformBars)?.also { waveforms.put(key, it) }
    }

    /**
     * Fetch fresh, full metadata (bpm / musical-key / genres) for [filepath] via
     * the server, independent of how the current song was queued. Search-origin
     * songs, for example, carry no bpm/key on their EntryDto — this fills the gap
     * so the info dialog always shows what the server has. Returns null on failure.
     */
    suspend fun fetchTrackMetadata(filepath: String): VelvetInnerMetadata? {
        val settings = settings()
        val token = VelvetSession.ensureToken(settings) ?: return null
        val repo = VelvetRepository(VelvetClient.build(settings.serverUrl))
        return (repo.getTrackMetadata(token, filepath) as? Result.Success)?.data
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private suspend fun settings(): ServerSettings =
        cachedSettings ?: settingsRepo.settings.first().also { cachedSettings = it }

    /**
     * Build the audio stream URL for a song.
     *
     * Velvet Subsonic IDs are bare integers (e.g. "42") — songs from getRandomSongs.
     * Velvet native songs have a filepath as ID (e.g. "library/Artist/Album/track.mp3").
     *
     * - Numeric ID → Subsonic /rest/stream.view (the integer IS the correct DB row ID)
     * - Filepath ID → native /media/<filepath>?token=<jwt>
     */
    private fun streamUrl(settings: ServerSettings, song: EntryDto): String {
        val base = settings.serverUrl.trimEnd('/')
        return if (song.id.isSubsonicNumericId()) {
            "$base/rest/stream.view?id=${song.id}&u=${settings.username}&p=${settings.password}&v=1.16.1&c=Sharesonic&f=json"
        } else {
            val filepath = song.path ?: song.id
            // Percent-encode each path segment (keeping '/' separators) exactly like
            // the Velvet webapp's encodeFp(). The previous version only escaped
            // %, # and ? — it left spaces, '&', '+' and accented characters (é, è, à,
            // ç…) literal, which 404'd the /media/ request for any such path. On a
            // French library those are everywhere, so playback failed constantly.
            val encoded = filepath.trimStart('/')
                .split('/')
                .joinToString("/") { Uri.encode(it) }
            "$base/media/$encoded?token=${settings.jwtToken}"
        }
    }

    /**
     * The one way to turn a song into a player item. Carries [MediaMetadata]
     * (title / artist / album / artwork) so the media notification and lock
     * screen can show the track. Items used to be built with `MediaItem.fromUri`
     * alone, so the notification only had a title when ExoPlayer happened to
     * parse tags out of the stream itself — otherwise Android fell back to
     * "Sharesonic is running". Also registers the song in [QueueSongs], so the item
     * can be turned back into the full [EntryDto] later.
     */
    private fun mediaItem(settings: ServerSettings, song: EntryDto): MediaItem {
        QueueSongs.put(song)
        return MediaItem.Builder()
            .setUri(streamUrl(settings, song))
            .setMediaId(song.id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(song.displayName)
                    .setArtist(song.artist)
                    .setAlbumTitle(song.album)
                    .setArtworkUri(coverArtUrl(settings, song)?.let(Uri::parse))
                    .build()
            )
            .build()
    }

    /** Cover URL of any queued song, or null when it has none (or settings aren't loaded yet). */
    fun coverUrl(song: EntryDto): String? = cachedSettings?.let { coverArtUrl(it, song) }

    /** Same cover, in the small size the lists use. */
    fun thumbnailUrl(song: EntryDto): String? {
        val settings = cachedSettings ?: return null
        val art = song.coverArt ?: return null
        return if (art.isSubsonicArt()) coverArtUrl(settings, song) else settings.thumbnailUrl(art)
    }

    /**
     * Build the cover art URL for a song.
     *
     * - Subsonic cover art IDs start with "al-" / "ar-" or are numeric → Subsonic getCoverArt
     * - Velvet native album art IDs are filenames (e.g. "abc123.jpg") → /album-art/<file>?token=<jwt>
     */
    private fun coverArtUrl(settings: ServerSettings, song: EntryDto): String? {
        val id = song.coverArt ?: return null
        val base = settings.serverUrl.trimEnd('/')
        return if (id.isSubsonicArt()) {
            SubsonicClient.coverArtUrl(settings, id, 512)
        } else {
            "$base/album-art/$id?token=${settings.jwtToken}"
        }
    }
}

/** Returns true if this string is a Velvet Subsonic numeric track ID (bare integer). */
private fun String.isSubsonicNumericId(): Boolean = isNotBlank() && all { it.isDigit() }

private fun String.isSubsonicArt(): Boolean =
    startsWith("al-") || startsWith("ar-") || isSubsonicNumericId()

class PlayerViewModelFactory(context: Context) : ViewModelProvider.Factory {
    private val appContext = context.applicationContext
    private val settingsRepo = SettingsRepository(appContext)
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return PlayerViewModel(appContext, settingsRepo) as T
    }
}
