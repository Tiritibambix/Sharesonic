package com.tiritibambix.sharesonic.playback

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.tiritibambix.sharesonic.data.Result
import com.tiritibambix.sharesonic.data.VelvetRepository
import com.tiritibambix.sharesonic.data.api.VelvetClient
import com.tiritibambix.sharesonic.data.api.models.PlayDjTrace
import com.tiritibambix.sharesonic.data.api.models.PlayStartRequest
import com.tiritibambix.sharesonic.data.settings.ServerSettings
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Reports what is played to Velvet, the way its web player does, so a Sharesonic
 * session is not invisible to the server: it reaches Wrapped, raises the play counts
 * ("recently played", "most played") and — the reason this exists — feeds Auto-DJ's
 * skip learning. Velvet only learns from `play_events` rows flagged as Auto-DJ picks
 * and skipped early; without these calls a skip made here taught it nothing.
 *
 * Life cycle of one play (src/api/wrapped.js):
 *   play-start → `eventId`; then exactly one of play-end (natural end), play-skip
 *   (interrupted by the user) or play-stop (stopped / app closed); `pause` in between
 *   raises a counter; session-end closes the listening session.
 *
 * All requests go through one sequential queue. `play-start` answers the `eventId`
 * that the closing call needs, and a quick skip would otherwise race the start's
 * response. Failures are logged and dropped — it is statistics, never worth
 * interrupting playback or retrying forever.
 */
class PlayStatsReporter(private val settingsRepo: SettingsRepository) {

    /**
     * The "Report plays to Velvet" switch. Off until the stored value is known, so a
     * user who turned it off never leaks a play during service start-up.
     */
    @Volatile var enabled: Boolean = false

    enum class CloseKind { END, SKIP, STOP }

    private sealed interface Op {
        class Start(
            val filepath: String,
            val source: String,
            val dj: PlayDjTrace?,
            val countPlay: Boolean,
        ) : Op
        class Close(val kind: CloseKind, val playedMs: Long) : Op
        object Pause : Op
        object EndSession : Op
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ops = Channel<Op>(Channel.UNLIMITED)

    /** One id per service life, like the web player's per-tab `_wrappedSessionId` (max 64 chars). */
    private val sessionId = UUID.randomUUID().toString().replace("-", "")

    // Touched only by the consumer coroutine below.
    private var eventId: Long? = null
    private var sessionOpen = false
    private var repo: VelvetRepository? = null
    private var repoUrl: String? = null

    init {
        scope.launch {
            for (op in ops) {
                try {
                    handle(op)
                } catch (e: Exception) {
                    Log.w(TAG, "play stats ${op::class.simpleName} failed: ${e.message}")
                }
            }
        }
    }

    // ── Entry points (any thread) ─────────────────────────────────────────────

    /** A track started playing. [countPlay]: raise its play count (not for a resumed track). */
    fun start(filepath: String, source: String, dj: PlayDjTrace?, countPlay: Boolean) {
        if (enabled) ops.trySend(Op.Start(filepath, source, dj, countPlay))
    }

    /** The track that was started is over: [playedMs] counts from where it started. */
    fun close(kind: CloseKind, playedMs: Long) {
        if (enabled) ops.trySend(Op.Close(kind, playedMs))
    }

    fun pause() {
        if (enabled) ops.trySend(Op.Pause)
    }

    /** Always sent when a session was opened — switching reporting off must not leave it dangling. */
    fun endSession() {
        ops.trySend(Op.EndSession)
    }

    // ── Consumer ──────────────────────────────────────────────────────────────

    private suspend fun handle(op: Op) {
        when (op) {
            is Op.Start -> {
                eventId = null
                val res = authed { r, t ->
                    r.playStart(t, PlayStartRequest(op.filepath, sessionId, op.source, op.dj))
                }
                if (res !is Result.Success) return
                // `ok: false` = a file the server does not know: no event, nothing to close.
                if (res.data.ok == false) return
                eventId = res.data.eventId
                sessionOpen = true
                // The web player raises the play count on every track start; a play the
                // server merely resumed (same song, recent, unfinished) was already counted.
                if (op.countPlay && res.data.resumed != true) {
                    authed { r, t -> r.logPlay(t, op.filepath) }
                }
            }
            is Op.Close -> {
                val id = eventId ?: return
                eventId = null
                authed { r, t ->
                    when (op.kind) {
                        CloseKind.END -> r.playEnd(t, id, op.playedMs)
                        CloseKind.SKIP -> r.playSkip(t, id, op.playedMs)
                        CloseKind.STOP -> r.playStop(t, id, op.playedMs)
                    }
                }
            }
            Op.Pause -> {
                val id = eventId ?: return
                authed { r, t -> r.playPause(t, id) }
            }
            Op.EndSession -> {
                if (!sessionOpen) return
                sessionOpen = false
                authed { r, t -> r.sessionEnd(t, sessionId) }
            }
        }
    }

    /**
     * Run [block] with a valid token: the stored one, or a fresh login when there is
     * none or the server answers 401/403 (expired JWT) — once, then give up.
     * Null when the app is not configured.
     */
    private suspend fun <T> authed(block: suspend (VelvetRepository, String) -> Result<T>): Result<T>? {
        val s = settingsRepo.settings.first()
        if (!s.isConfigured) return null
        val r = repoFor(s.serverUrl)
        var token = s.jwtToken.ifEmpty { relogin(r, s) ?: return null }
        var res = block(r, token)
        if (res is Result.Error && (res.message.startsWith("HTTP 401") || res.message.startsWith("HTTP 403"))) {
            token = relogin(r, s) ?: return res
            res = block(r, token)
        }
        return res
    }

    private suspend fun relogin(r: VelvetRepository, s: ServerSettings): String? {
        val res = r.login(s.username, s.password)
        if (res !is Result.Success) return null
        settingsRepo.saveToken(res.data)
        return res.data
    }

    private fun repoFor(url: String): VelvetRepository {
        val cached = repo
        if (cached != null && repoUrl == url) return cached
        return VelvetRepository(VelvetClient.build(url)).also { repo = it; repoUrl = url }
    }

    private companion object {
        const val TAG = "PlayStats"
    }
}

/**
 * Watches the service's ExoPlayer and turns its events into [PlayStatsReporter]
 * calls with the same meaning as the web player's:
 *
 *  - **start** when a track is actually playing (not merely restored and paused);
 *  - **end** when it reaches its natural end (auto transition, or the queue's last track);
 *  - **skip** when something interrupts it for another track — a skip button, a tap in
 *    the queue, a new queue replacing it. Velvet's skip learning counts those that
 *    happen early in a track;
 *  - **stop** when playback stops with nothing to go on to, or the service goes away;
 *  - **pause** when the user pauses.
 *
 * Lives in the service, not the ViewModel: playback outlives the activity, and this
 * is the one place that sees every transition ExoPlayer makes.
 */
class PlayStatsListener(
    private val player: Player,
    private val reporter: PlayStatsReporter,
    private val autoDjEnabled: () -> Boolean,
) : Player.Listener {

    /** Filepath of the track whose play-start was sent and not yet closed. */
    private var openFilepath: String? = null
    /** Position the play began at; `playedMs` is measured from it (web: `_wrappedTrackStartOffset`). */
    private var offsetMs = 0L

    /** Filepath of a native Velvet track; null for anything else (Subsonic numeric ids). */
    private fun filepathOf(item: MediaItem?): String? =
        item?.mediaId?.takeIf { it.isNotBlank() && !it.all(Char::isDigit) }

    private fun maybeStart() {
        if (openFilepath != null) return
        val fp = filepathOf(player.currentMediaItem) ?: return
        // Same rule as the web player's `_wrappedSource`: with Auto-DJ on, everything
        // counts as an Auto-DJ play. Only a track the DJ itself picked carries a trace
        // and so counts as an Auto-DJ *pick* for skip learning.
        val autoDj = autoDjEnabled()
        val trace = DjPickTraces.take(fp)
        offsetMs = player.currentPosition.coerceAtLeast(0L)
        openFilepath = fp
        reporter.start(
            filepath = fp,
            source = if (autoDj) PlayContext.AUTODJ else PlayContext.source,
            dj = trace.takeIf { autoDj },
            countPlay = offsetMs <= RESUME_GRACE_MS,
        )
    }

    private fun closeOpen(kind: PlayStatsReporter.CloseKind, positionMs: Long) {
        if (openFilepath == null) return
        openFilepath = null
        reporter.close(kind, (positionMs - offsetMs).coerceAtLeast(0L))
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying) maybeStart()
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        // Normally onPositionDiscontinuity has already closed the previous play (it is
        // delivered first). If it did not, do not let the old event swallow the new one.
        closeOpen(PlayStatsReporter.CloseKind.STOP, offsetMs)
        if (player.isPlaying) maybeStart()
    }

    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) {
        if (openFilepath == null) return
        when (reason) {
            Player.DISCONTINUITY_REASON_AUTO_TRANSITION ->
                closeOpen(PlayStatsReporter.CloseKind.END, oldPosition.positionMs)
            // A seek inside the same track is not a track change; to another one it is a skip.
            Player.DISCONTINUITY_REASON_SEEK ->
                if (oldPosition.mediaItemIndex != newPosition.mediaItemIndex) {
                    closeOpen(PlayStatsReporter.CloseKind.SKIP, oldPosition.positionMs)
                }
            // The playing item left the queue: replaced by another queue (a skip) or
            // emptied altogether (a stop).
            Player.DISCONTINUITY_REASON_REMOVE ->
                closeOpen(
                    if (newPosition.mediaItem == null) PlayStatsReporter.CloseKind.STOP
                    else PlayStatsReporter.CloseKind.SKIP,
                    oldPosition.positionMs,
                )
        }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        when (playbackState) {
            // The last track ran out; there is no transition to report it.
            Player.STATE_ENDED -> closeOpen(
                PlayStatsReporter.CloseKind.END,
                player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: player.currentPosition,
            )
            Player.STATE_IDLE -> closeOpen(PlayStatsReporter.CloseKind.STOP, player.currentPosition)
        }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST && openFilepath != null) {
            reporter.pause()
        }
    }

    /** The service is going away: close what is open and the listening session. */
    fun release() {
        closeOpen(PlayStatsReporter.CloseKind.STOP, player.currentPosition)
        reporter.endSession()
    }

    private companion object {
        /** A play that starts within this of the beginning is a fresh play, not a resume. */
        const val RESUME_GRACE_MS = 5_000L
    }
}

/**
 * Auto-DJ decision traces waiting for their track to start, keyed by filepath.
 * Process-wide because the picks are made by the orchestrator of the ViewModel *or*
 * the service's own, while the report is made by the service. Bounded: picks that
 * never play (queue edits) must not pile up.
 */
object DjPickTraces {
    private const val MAX = 50
    private val traces = LinkedHashMap<String, PlayDjTrace>()

    @Synchronized
    fun put(filepath: String, trace: PlayDjTrace) {
        traces[filepath] = trace
        while (traces.size > MAX) traces.remove(traces.keys.first())
    }

    @Synchronized
    fun take(filepath: String): PlayDjTrace? = traces.remove(filepath)
}

/**
 * Where the current queue came from, for the `source` of a play report (web:
 * `_wrappedSource`). Set by the ViewModel when it starts a queue, read by the service.
 * Values are the ones the server's Joi schema accepts.
 */
object PlayContext {
    const val MANUAL = "manual"
    const val SHUFFLE = "shuffle"
    const val PLAYLIST = "playlist"
    const val AUTODJ = "autodj"

    @Volatile var source: String = MANUAL
}
