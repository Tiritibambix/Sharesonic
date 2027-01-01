package com.tiritibambix.sharesonic.playback

import android.content.Context
import android.util.Log
import com.tiritibambix.sharesonic.data.Result
import com.tiritibambix.sharesonic.data.VelvetRepository
import com.tiritibambix.sharesonic.data.VelvetSession
import com.tiritibambix.sharesonic.data.api.VelvetClient
import com.tiritibambix.sharesonic.data.api.models.DjPick
import com.tiritibambix.sharesonic.data.api.models.EntryDto
import com.tiritibambix.sharesonic.data.api.models.PlayDjTrace
import com.tiritibambix.sharesonic.data.api.models.SimilarArtistsResponse
import com.tiritibambix.sharesonic.data.api.models.VelvetRandomSongsRequest
import com.tiritibambix.sharesonic.data.settings.AutoDjSettings
import com.tiritibambix.sharesonic.data.settings.GENRE_GROUP_PREFIX
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import com.tiritibambix.sharesonic.utils.CamelotWheel
import com.tiritibambix.sharesonic.utils.KeywordFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Shared Auto-DJ next-track engine. One instance lives in the [PlaybackService]
 * (drives Auto-DJ when the app UI is dead) and one in the
 * [com.tiritibambix.sharesonic.ui.player.PlayerViewModel] (drives it in-app).
 * Both read the same persistent flag ([SettingsRepository.autoDjEnabled]) and
 * tunables ([SettingsRepository.autoDjSettings]).
 *
 * ## Soft-scoring architecture (ported from Velvet, aligned with v0.10.13)
 *
 * The old design sent hard filters (BPM window, Camelot keys, genre) to the
 * server and escalated through fallback tiers. This mirrors Velvet's redesign:
 * fetch a **broad candidate batch** (`returnAll = true`) scoped only by the true
 * hard filters — collections/paths, minimum rating, the similar-artist list,
 * the artist cooldown, and the track-length window — then **score every
 * candidate client-side** and queue the single best. BPM / genre / harmonic /
 * year / diversity are all soft "nice to have" signals that only move a
 * candidate's score; nothing but the hard filters and the client-side keyword
 * filter can exclude a song.
 *
 * Scoring weights (when the similar-artists source has data for the artist):
 *   similar-artist 35% · BPM 25% · genre 13% · harmonic 7% · year 10% · diversity 10%.
 * When there's no similar-artist data the 35% is redistributed proportionally
 * into BPM/genre/harmonic. A hard artist-repeat floor (last 3 played artists)
 * sits on top of the scoring as the only artist-based exclusion.
 *
 * Three session anchors keep one odd track from steering the rest of the run:
 * BPM and year blend 60% the current track with 40% a rolling average, and the
 * **genre anchor** is the family dominating the manually started song (counted
 * twice) plus the last 8 picks. All three re-seed when the user starts a song by
 * hand. A similar-artist lookup that comes back empty mid-session **keeps the
 * last list that worked** rather than dropping the scope, which otherwise sent
 * the next pick anywhere in the library with no way back.
 *
 * Volatile session state (ignore list, artist history, anchors, similar cache)
 * is per-instance — losing it on an app kill is fine; the server re-explores.
 */
class AutoDjOrchestrator(
    private val context: Context,
    private val settingsRepo: SettingsRepository,
    /** Add a fetched track to the play queue. Must be safe to call from any
     *  coroutine — implementations marshal to their own scope if needed. */
    private val addTrackToQueue: (EntryDto) -> Unit,
    /** Current track — seeds BPM/key/year/genre references and similar-artist lookup. */
    private val getCurrentTrack: () -> EntryDto?,
    /** Available library vpaths for the source-folder filter. */
    private val getCachedVpaths: () -> List<String>,
) {
    /**
     * Guards every history below: [onTrackChanged] and [reset] change them on the main
     * thread while a fetch reads and extends them on a background one.
     */
    private val lock = Any()

    /** Positional indices already returned this session — passed back to avoid repeats. */
    @Volatile
    private var ignoreList: List<Int> = emptyList()

    /** Recently-played artist names (manual + DJ), newest last. Powers the
     *  server cooldown list, the diversity score and the hard artist floor. */
    private val artistHistory = ArrayDeque<String>()

    /** Filepaths of recently enqueued DJ picks — avoids literal repeats. */
    private val recentPaths = ArrayDeque<String>()

    /** Rolling BPM/year history of DJ picks; the anchors are their averages. */
    private val bpmHistory = ArrayDeque<Int>()
    private val yearHistory = ArrayDeque<Int>()

    /** True when the last DJ pick had no BPM — its tempo must not seed the anchor blend. */
    @Volatile
    private var lastPickFree: Boolean = false

    /** Genre family of the last manually started song — seeds the genre anchor. */
    @Volatile
    private var seedFamily: String? = null

    /** Genre family of the last [FAMILY_WINDOW] DJ picks — the rest of the anchor. */
    private val familyHistory = ArrayDeque<String>()

    /** Lower-cased genre tag of the last [GENRE_WINDOW] DJ picks — drives the genre-drift
     *  escape (a run of the same genre, or one genre filling the window). */
    private val genreHistory = ArrayDeque<String>()

    /** Decision trace of the pick being enqueued; set by [fetchAndPick], published by [fetchNext]. */
    private var lastTrace: PlayDjTrace? = null

    /** Per-artist similar-artist cache (artist → response) so alternating
     *  artists don't re-hit the server on every fetch. Cleared by [reset]. */
    private val similarCache = ConcurrentHashMap<String, SimilarArtistsResponse>()

    /** The server's genre groups, once asked for. */
    @Volatile private var genreGroups: Map<String, List<String>>? = null
    /** Similar-artist data in effect for the current fetch. */
    @Volatile
    private var similarArtists: List<String> = emptyList()
    @Volatile
    private var variantRankMap: Map<String, Int> = emptyMap()
    /** Artist the list in [similarArtists] actually came from. Differs from the
     *  current artist when the list was kept after a miss (see [fetchNext]). */
    @Volatile
    private var similarSource: String = ""
    private val _similarNames = MutableStateFlow<List<String>>(emptyList())
    /** Names of the similar artists steering the picks, closest first, for display. */
    val similarNames: StateFlow<List<String>> = _similarNames

    /** Repository (and its OkHttp connection pool) reused across fetches; rebuilt
     *  only when the server URL changes, so Auto-DJ doesn't open a fresh TCP+TLS
     *  handshake next to ExoPlayer's stream on every pick. */
    private var repoUrl: String? = null
    private var repo: VelvetRepository? = null

    /**
     * Record a track becoming current (manual play or DJ advance) so the
     * cooldown / diversity / floor reflect what actually played. [cooldownSize]
     * is retained for signature compatibility; the server cooldown slice is
     * sized from [AutoDjSettings.artistCooldown] at fetch time.
     */
    fun onTrackChanged(track: EntryDto, cooldownSize: Int) {
        synchronized(lock) { recordTrack(track) }
    }

    private fun recordTrack(track: EntryDto) {
        // A song this orchestrator queued is a DJ pick; anything else was started
        // by hand. Velvet re-seeds the session on a manual start so one deliberate
        // choice sets the direction instead of the anchors dragging the old one
        // along (`!s?._dj` in the web player).
        if (track.id.isNotBlank() && track.id !in recentPaths) {
            seedFamily = genreFamilyOf(track)
            bpmHistory.clear()
            yearHistory.clear()
            familyHistory.clear()
            lastPickFree = false
        }
        track.artist?.takeIf { it.isNotBlank() }?.let { pushArtistHistory(it) }
    }

    /** Drop all volatile state — called when Auto-DJ is toggled off. */
    fun reset() {
        cancelFetch()
        ignoreList = emptyList()
        synchronized(lock) {
            artistHistory.clear()
            recentPaths.clear()
            bpmHistory.clear()
            yearHistory.clear()
            lastPickFree = false
            seedFamily = null
            familyHistory.clear()
            genreHistory.clear()
        }
        similarCache.clear()
        genreGroups = null
        similarArtists = emptyList()
        variantRankMap = emptyMap()
        similarSource = ""
        _similarNames.value = emptyList()
    }

    private fun repoFor(url: String): VelvetRepository {
        val cached = repo
        if (cached != null && repoUrl == url) return cached
        return VelvetRepository(VelvetClient.build(url)).also { repo = it; repoUrl = url }
    }

    /** The fetch in flight, if any — mirrors Velvet's `_djPrefetching`. Stops the
     *  end-of-track prefetch and an on-demand skip from double-firing; a skip raised
     *  while a prefetch runs is satisfied by that fetch's own enqueue. Main thread only. */
    private var fetchJob: Job? = null

    /**
     * Drop the fetch in flight: the queue it was meant for is gone (cleared, replaced) or
     * Auto-DJ was switched off. Its `onUnavailable` is not called — the caller resets its
     * own pending skip.
     */
    fun cancelFetch() {
        fetchJob?.cancel()
    }

    /**
     * Fetch one candidate batch, score it, and enqueue the best pick. Runs in
     * [scope]. Silent no-op when unauthenticated or when the batch is empty.
     *
     * [onUnavailable] (invoked on the main thread) fires only when the fetch
     * cannot enqueue anything — no token, request error, or no candidate — so a
     * caller waiting to skip to the result can clear its pending state. It does
     * NOT fire when the guard short-circuits a concurrent call (the in-flight
     * fetch will enqueue for both).
     */
    fun fetchNext(scope: CoroutineScope, onUnavailable: (() -> Unit)? = null) {
        if (fetchJob?.isActive == true) return
        // A cancelled fetch may still be winding down: let it finish first, both share
        // the session state below.
        val previous = fetchJob?.takeUnless { it.isCompleted }
        // Dispatchers.Default: the callers' scopes are Main, but everything after
        // the network — mapping ~500 candidates to EntryDtos and the scoring loop —
        // is pure CPU work that must not run on the UI/looper thread (it stalled
        // MediaSession dispatch). Both addTrackToQueue implementations launch on
        // their own Main scope, so the enqueue itself stays thread-safe.
        fetchJob = scope.launch(Dispatchers.Default) {
            previous?.join()
            val serverSettings = settingsRepo.settings.first()
            val token = VelvetSession.ensureToken(serverSettings)
                ?: run { notifyUnavailable(onUnavailable); return@launch }
            val autoDj = settingsRepo.autoDjSettings.first()
            val current = getCurrentTrack()
            val velvet = repoFor(serverSettings.serverUrl)

            // ── Similar artists (cached per artist) ───────────────────────────────
            resolveSimilarArtists(velvet, token, autoDj, current)

            val pick = pickNext(velvet, token, autoDj, current)
                ?: run { notifyUnavailable(onUnavailable); return@launch }

            // The repository turns a cancellation into an ordinary error, so check here
            // that this pick is still wanted.
            ensureActive()

            // Update anchors + histories from the actual pick before enqueueing.
            synchronized(lock) {
                lastPickFree = pick.bpm == null
                pick.bpm?.let { pushBpmHistory(it.roundToInt()) }
                pick.year?.let { pushYearHistory(it) }
                genreFamilyOf(pick)?.let { pushFamilyHistory(it) }
                genreKey(pick)?.let { pushGenreHistory(it) }
                pick.id.takeIf { it.isNotBlank() }?.let { rememberPath(it) }
                pick.artist?.takeIf { it.isNotBlank() }?.let { pushArtistHistory(it) }
            }

            // Hand the decision trace to the play-stats reporter: it rides along with
            // play-start when this track actually starts (see [DjPickTraces]).
            lastTrace?.let { t -> pick.id.takeIf { it.isNotBlank() }?.let { DjPickTraces.put(it, t) } }
            lastTrace = null

            addTrackToQueue(pick)
        }
    }


    /**
     * Resolve the similar-artist scope for the current track into [similarArtists] /
     * [variantRankMap]. The list comes from whichever source the Velvet admin chose
     * (ListenBrainz by default, TIDAL, Last.fm or Off) — the app neither knows nor
     * cares which; an Off/unconfigured source simply answers an empty list.
     *
     * Successful answers (empty ones included) are cached per artist. A **failed**
     * lookup is NOT cached: ListenBrainz resolves unknown artists through MusicBrainz
     * (about one request a second, 8 s server-side timeout), so a first lookup can
     * time out, and remembering that as "no similar artists" would switch the signal
     * off for the artist for the rest of the session. Web player's `lookupFailed`.
     */
    private suspend fun resolveSimilarArtists(
        velvet: VelvetRepository,
        token: String,
        autoDj: AutoDjSettings,
        current: EntryDto?,
    ) {
        val artist = current?.artist?.takeIf { it.isNotBlank() }
        if (!autoDj.useSimilarArtists || artist == null) {
            similarArtists = emptyList()
            variantRankMap = emptyMap()
            similarSource = ""
            _similarNames.value = emptyList()
            return
        }

        var data = similarCache[artist]
        if (data == null) {
            when (val r = velvet.getSimilarArtistsRanked(token, artist)) {
                is Result.Success -> { data = r.data; similarCache[artist] = r.data }
                is Result.Error -> Log.w(TAG, "similar-artists lookup failed for \"$artist\": ${r.message}")
            }
        }

        if (data != null && data.artists.isNotEmpty()) {
            similarArtists = data.artists
            variantRankMap = data.variantRankMap
            similarSource = artist
            _similarNames.value = data.displayArtists.ifEmpty { data.artists }
        } else {
            // The source knows nothing about this artist (or the lookup failed).
            // Mid-session, keep steering by the last artist that DID have a list
            // (Velvet's `_djNoSimilarFor`): without this one obscure pick drops the
            // similar-artist scope, the next pick comes from anywhere in the library
            // and Auto-DJ rarely finds its way back. Only a song the user started by
            // hand starts fresh.
            val currentIsDjPick = current != null && current.id.isNotBlank() &&
                synchronized(lock) { current.id in recentPaths }
            if (!(currentIsDjPick && similarArtists.isNotEmpty())) {
                similarArtists = emptyList()
                variantRankMap = emptyMap()
                similarSource = ""
                _similarNames.value = emptyList()
            }
        }
    }

    private suspend fun notifyUnavailable(onUnavailable: (() -> Unit)?) {
        onUnavailable ?: return
        withContext(Dispatchers.Main) { onUnavailable() }
    }

    // ── Candidate selection ─────────────────────────────────────────────────────

    /** Result of ranking one candidate batch. */
    private sealed interface Outcome {
        class Picked(val song: EntryDto, val score: Double, val candidates: Int) : Outcome
        /** Every candidate is a just-played artist: retry without the similar-artist scope. */
        object NeedsWiderScope : Outcome
        object Empty : Outcome
    }

    /**
     * Fetch one candidate batch and rank it. [dropSimilar] sends no similar-artist
     * scope (the hard escape); [escapeGenre] prefers candidates outside that genre.
     * Mirrors the web player's `_djPickSong`. Null when nothing could be picked
     * (request failure or empty pool).
     */
    private suspend fun fetchAndPick(
        velvet: VelvetRepository,
        token: String,
        autoDj: AutoDjSettings,
        current: EntryDto?,
        dropSimilar: Boolean,
        escapeGenre: String?,
    ): EntryDto? {
        // ── Hard scope only — NO bpm/key/genre (those are scored client-side) ─
        val cachedVpaths = getCachedVpaths()
        // A selection that matches no library here comes from another server: ignore it,
        // or every library would be excluded.
        val ignoreVPaths: List<String>? = if (cachedVpaths.any { it in autoDj.sourceFolders }) {
            cachedVpaths.filter { it !in autoDj.sourceFolders }.takeIf { it.isNotEmpty() }
        } else null
        val cooldown = synchronized(lock) { artistHistory.toList() }
            .takeLast(autoDj.artistCooldown).takeIf { it.isNotEmpty() }

        // Track-length window (hard scope). Guard min > max — the server 400s
        // on a backwards window, which would stall Auto-DJ; drop the max then.
        val durOn = autoDj.durationFilterEnabled
        val minDur = if (durOn) autoDj.minDurationSec.takeIf { it > 0 } else null
        val maxDur = (if (durOn) autoDj.maxDurationSec.takeIf { it > 0 } else null)
            ?.takeUnless { minDur != null && it < minDur }
        val allowUnknown = if (durOn && (minDur != null || maxDur != null)) autoDj.allowUnknownDuration else null

        val scope = if (dropSimilar) emptyList() else similarArtists
        val request = VelvetRandomSongsRequest(
            ignoreList    = ignoreList,
            ignoreVPaths  = ignoreVPaths,
            artists       = scope.takeIf { it.isNotEmpty() },
            ignoreArtists = cooldown,
            // UI stars are 0..5; the server's minRating is the native 0..10
            // half-star scale (like rate-song), so send stars * 2.
            minRating     = autoDj.minRating.takeIf { it > 0 }?.let { it * 2 },
            minDuration   = minDur,
            maxDuration   = maxDur,
            allowUnknownDuration = allowUnknown,
        )

        // The server also drops songs the user keeps skipping and attaches a
        // `skip-penalty` to the rest (Velvet 0.10.13) — automatic on `returnAll`,
        // nothing to send.
        val batch = when (val r = velvet.fetchAutoDjBatch(token, request)) {
            is Result.Success -> { ignoreList = r.data.second; r.data.first }
            is Result.Error   -> return null
        }

        return when (val o = pickBest(batch, current, autoDj, escapeGenre, canWiden = scope.isNotEmpty())) {
            is Outcome.Picked -> {
                lastTrace = traceFor(o, scope.size, dropSimilar, escapeGenre, current)
                o.song
            }
            // A narrow similar-artist pool made of just-played artists: widen to the
            // whole scope before allowing a repeat (`dropArtistFilter` upstream).
            Outcome.NeedsWiderScope ->
                fetchAndPick(velvet, token, autoDj, current, dropSimilar = true, escapeGenre = escapeGenre)
            Outcome.Empty -> null
        }
    }

    /** The genre list can name whole groups (chosen in the web player): put their genres in
     *  their place. Groups that can't be looked up are left out, like the web player does. */
    private suspend fun withGroupsExpanded(
        velvet: VelvetRepository,
        token: String,
        settings: AutoDjSettings,
    ): AutoDjSettings {
        if (settings.genreMode == "off") return settings
        if (settings.genres.none { it.startsWith(GENRE_GROUP_PREFIX) }) return settings
        if (genreGroups == null) {
            (velvet.getGenreGroups(token) as? Result.Success)?.let { genreGroups = it.data }
        }
        val groups = genreGroups.orEmpty()
        return settings.copy(
            genres = settings.genres.flatMap { g ->
                if (g.startsWith(GENRE_GROUP_PREFIX)) groups[g.removePrefix(GENRE_GROUP_PREFIX)].orEmpty()
                else listOf(g)
            }.distinct()
        )
    }

    /**
     * One Auto-DJ pick plus genre-drift prevention (web player's `_djNextPick`):
     * when the pick would extend a run of the same genre (3 in a row), or that genre
     * already fills 40% of the last 25 picks, ask for another one outside it — and
     * after 5 in a row also drop the similar-artist scope, which is what keeps a
     * narrow cluster locked in. Skipped under a genre whitelist: the escape would
     * fight the list the user chose.
     */
    private suspend fun pickNext(
        velvet: VelvetRepository,
        token: String,
        settings: AutoDjSettings,
        current: EntryDto?,
    ): EntryDto? {
        val autoDj = withGroupsExpanded(velvet, token, settings)
        var pick = fetchAndPick(velvet, token, autoDj, current, dropSimilar = false, escapeGenre = null)
            ?: return null

        val whitelist = autoDj.genreMode == "whitelist" && autoDj.genres.isNotEmpty()
        val pickGenre = genreKey(pick)
        if (pickGenre != null && !whitelist) {
            val (consecGenre, consecCount) = synchronized(lock) { genreConsecutive() }
            val escapeGenre = if (consecCount >= GENRE_CONSEC_SOFT) consecGenre
                else synchronized(lock) { genreOverrepresented() }
            if (escapeGenre != null && pickGenre == escapeGenre) {
                val escaped = fetchAndPick(
                    velvet, token, autoDj, current,
                    dropSimilar = consecCount >= GENRE_CONSEC_HARD,
                    escapeGenre = escapeGenre,
                )
                if (escaped != null) pick = escaped
            }
        }
        return pick
    }

    private fun pickBest(
        batch: List<EntryDto>,
        current: EntryDto?,
        autoDj: AutoDjSettings,
        escapeGenre: String?,
        canWiden: Boolean,
    ): Outcome {
        val filterWords = autoDj.keywordFilterWords
        val keywordOn = autoDj.keywordFilterEnabled && filterWords.isNotEmpty()

        var candidates = batch.filterNot { keywordOn && KeywordFilter.isBlocked(it, filterWords) }
        if (candidates.isEmpty()) return Outcome.Empty

        // The artists played last, as identity keys, and the references taken from the
        // current track: read once for the whole batch.
        val (recent, ref) = synchronized(lock) {
            recentPaths.toSet() to ScoringRef.from(
                current, bpmAnchor(), yearAnchor(), lastPickFree, genreAnchor(),
                artistHistory.toList().takeLast(DIVERSITY_WINDOW).map { artistKeys(it) },
            )
        }

        // Prefer candidates not played very recently, but never empty the pool.
        candidates.filterNot { it.id in recent }.takeIf { it.isNotEmpty() }?.let { candidates = it }

        // Hard artist-repeat floor: never the last HARD_FLOOR played artists.
        // Compared on collaboration-aware keys, so "Eric Prydz & Steve Angello" is
        // blocked right after "Eric Prydz". If honouring it would empty the pool,
        // widen the scope first (see [Outcome.NeedsWiderScope]); only then may a
        // recent artist come back, so Auto-DJ never stalls.
        val floor = ref.playedArtists.takeLast(HARD_FLOOR).filter { it.isNotEmpty() }
        if (floor.isNotEmpty()) {
            val beyondFloor = candidates.filterNot { c ->
                val keys = artistKeys(c.artist)
                floor.any { artistsOverlap(keys, it) }
            }
            if (beyondFloor.isNotEmpty()) candidates = beyondFloor
            else if (canWiden) return Outcome.NeedsWiderScope
        }

        // Genre-drift soft escape: prefer candidates outside the overrepresented genre.
        if (escapeGenre != null) {
            candidates.filter { genreKey(it) != escapeGenre }.takeIf { it.isNotEmpty() }?.let { candidates = it }
        }

        var best: EntryDto? = null
        var bestScore = Double.NEGATIVE_INFINITY
        for (c in candidates) {
            val s = scoreSong(c, ref, autoDj)
            if (s > bestScore || (s == bestScore && Random.nextBoolean())) {
                bestScore = s; best = c
            }
        }
        return best?.let {
            val song = it.copy(djPick = reasonsFor(it, ref, autoDj, escapeGenre))
            Outcome.Picked(song, bestScore, candidates.size)
        } ?: Outcome.Empty
    }

    /**
     * What [song] has in common with what is playing, for display. Same references as
     * [scoreSong], in the order of its weights; only what counts for a good part of the
     * score is worth naming.
     */
    private fun reasonsFor(song: EntryDto, ref: ScoringRef, autoDj: AutoDjSettings, escapeGenre: String?): DjPick {
        val similar = autoDj.useSimilarArtists && similarSource.isNotBlank() && song.artist in variantRankMap
        val bpm = song.bpm?.roundToInt()
        val genres = genreNames(song.genres)
        val reasons = buildList {
            if (escapeGenre != null && genreKey(song) != escapeGenre) add(DjPick.VARIETY)
            if (similar) add(DjPick.SIMILAR)
            if (autoDj.useBpm && bpm != null && ref.bpmBlend != null &&
                abs(bpm - ref.bpmBlend) <= autoDj.bpmTightRange
            ) add(DjPick.TEMPO)
            if (genres.any { it in ref.genreNames }) add(DjPick.GENRE)
            if (song.year != null && ref.yearBlend != null && abs(song.year - ref.yearBlend) <= SAME_ERA_YEARS) {
                add(DjPick.ERA)
            }
            val key = CamelotWheel.toCamelot(song.musicalKey)
            if (autoDj.useHarmonicMixing && key != null && (key == ref.camelot || key in ref.neighbours)) {
                add(DjPick.KEY)
            }
        }
        return DjPick(reasons.ifEmpty { listOf(DjPick.VARIETY) }, similarSource.takeIf { similar })
    }

    /** Immutable per-fetch reference values derived from the current track. */
    private class ScoringRef(
        val bpmBlend: Int?,
        val yearBlend: Int?,
        val camelot: String?,
        val neighbours: Set<String>,
        val genreRaw: String?,
        /** Each genre of the current track (see [genreNames]). */
        val genreNames: Set<String>,
        /** Genre family of the current track, or null when it has no genre at all. */
        val genreFamily: String?,
        /** Dominant family of the session, or null before anything is known. */
        val genreAnchor: String?,
        /** Identity keys of the last [DIVERSITY_WINDOW] artists played, newest last. */
        val playedArtists: List<Set<String>>,
    ) {
        companion object {
            fun from(
                current: EntryDto?,
                bpmAnchor: Int?,
                yearAnchor: Int?,
                lastPickFree: Boolean,
                genreAnchor: String?,
                playedArtists: List<Set<String>>,
            ): ScoringRef {
                val curBpm = current?.bpm?.roundToInt()
                val bpmBlend = when {
                    curBpm != null && bpmAnchor != null && !lastPickFree ->
                        (0.6 * curBpm + 0.4 * bpmAnchor).roundToInt()
                    else -> curBpm ?: bpmAnchor
                }
                val curYear = current?.year
                val yearBlend = when {
                    curYear != null && yearAnchor != null -> (0.6 * curYear + 0.4 * yearAnchor).roundToInt()
                    else -> curYear ?: yearAnchor
                }
                val camelot = CamelotWheel.toCamelot(current?.musicalKey)
                return ScoringRef(
                    bpmBlend = bpmBlend,
                    yearBlend = yearBlend,
                    camelot = camelot,
                    neighbours = CamelotWheel.neighbours(camelot),
                    genreRaw = current?.genres?.takeIf { it.isNotEmpty() }?.joinToString(", "),
                    genreNames = genreNames(current?.genres),
                    genreFamily = genreFamilyOf(current),
                    genreAnchor = genreAnchor,
                    playedArtists = playedArtists,
                )
            }
        }
    }

    /**
     * Score a candidate in 0..~1 (higher = better). Faithful port of the Velvet
     * web player's `_djScoreSong`. Every term is additive; nothing here excludes.
     */
    private fun scoreSong(song: EntryDto, ref: ScoringRef, autoDj: AutoDjSettings): Double {
        val hasSimilar = autoDj.useSimilarArtists && similarArtists.isNotEmpty()
        var wArtist = 0.35; var wBpm = 0.25; var wGenre = 0.13; var wHarmonic = 0.07
        if (!hasSimilar) {
            val otherTotal = wBpm + wGenre + wHarmonic
            wBpm += wArtist * (wBpm / otherTotal)
            wGenre += wArtist * (wGenre / otherTotal)
            wHarmonic += wArtist * (wHarmonic / otherTotal)
            wArtist = 0.0
        }

        var score = 0.0

        // ── Harmonic — current-track key, not a locked anchor ──────────────────
        if (!autoDj.useHarmonicMixing) {
            score += wHarmonic * 0.4
        } else {
            val cand = CamelotWheel.toCamelot(song.musicalKey)
            score += wHarmonic * when {
                cand == null -> 0.4
                cand == ref.camelot -> 1.0
                ref.neighbours.contains(cand) -> 0.7
                CamelotWheel.neighbours(cand).contains(ref.camelot) -> 0.3
                else -> 0.0
            }
        }

        // ── Genre — user whitelist/blacklist blended with continuity matrix ────
        val candGenreRaw = song.genres?.takeIf { it.isNotEmpty() }?.joinToString(", ")
        val filterScore = genreFilterScore(candGenreRaw, autoDj)
        val contScore = genreContinuityScore(ref, song, candGenreRaw)
        score += wGenre * (if (filterScore != null) 0.6 * filterScore + 0.4 * contScore else contScore)

        // ── Similar-artist rank (any source: ListenBrainz / TIDAL / Last.fm) ───
        if (wArtist > 0.0) {
            score += wArtist * if (song.artist != null && variantRankMap.isNotEmpty()) {
                val rank = variantRankMap[song.artist]
                if (rank != null) max(0.18, 1.0 - (rank - 1) / 60.0) else 0.0
            } else 0.3
        }

        // ── BPM proximity — blended reference (60% current + 40% anchor) ───────
        if (!autoDj.useBpm) {
            score += wBpm * 0.5
        } else {
            val candBpm = song.bpm?.roundToInt()
            val blend = ref.bpmBlend
            if (candBpm != null && blend != null) {
                val tol = autoDj.bpmTightRange.coerceAtLeast(1)
                val diff = abs(candBpm - blend)
                val bpmScore = when {
                    diff <= tol -> 1.0 - (diff.toDouble() / tol) * 0.3
                    diff <= tol * 2 -> 0.3 - ((diff - tol).toDouble() / tol) * 0.3
                    else -> 0.0
                }
                score += wBpm * bpmScore
            } else {
                score += wBpm * 0.5
            }
        }

        // ── Year/era proximity (10%, fixed) — blended reference ────────────────
        val candYear = song.year
        val yearBlend = ref.yearBlend
        if (candYear != null && yearBlend != null) {
            val tol = 12
            val diff = abs(candYear - yearBlend)
            val yearScore = when {
                diff <= tol -> 1.0 - (diff.toDouble() / tol) * 0.3
                diff <= tol * 2 -> 0.3 - ((diff - tol).toDouble() / tol) * 0.3
                else -> 0.0
            }
            score += 0.10 * yearScore
        } else {
            score += 0.10 * 0.5
        }

        // ── Artist diversity (10%, fixed) ──────────────────────────────────────
        val recent = ref.playedArtists
        val songKeys = artistKeys(song.artist)
        val aidx = recent.indexOfFirst { artistsOverlap(songKeys, it) }
        score += 0.10 * when {
            aidx == -1 -> 1.0
            aidx >= recent.size - 5 -> 0.0
            aidx >= recent.size - 10 -> 0.4
            else -> 0.7
        }

        // ── Learned from skips (Velvet 0.10.13) — the server attaches `skip-penalty`
        // (0..1) to candidates the user keeps skipping quickly; it already drops songs
        // skipped twice recently, so this only nudges the rest down.
        score -= SKIP_PENALTY_WEIGHT * (song.skipPenalty ?: 0.0)

        return score
    }

    /**
     * Genre continuity for a candidate: 60% the current song, 40% the session
     * anchor; the anchor alone when the current song has no genre at all. Port of
     * the web player's `_djGenreContinuityScore` — without the anchor a single
     * untagged or off-genre track would decide the direction on its own.
     */
    private fun genreContinuityScore(ref: ScoringRef, cand: EntryDto, candGenreRaw: String?): Double {
        val candFamily = genreFamilyOf(cand)
        val curScore = when {
            // Exact same genre tag always wins, whatever the families say.
            !ref.genreRaw.isNullOrBlank() && !candGenreRaw.isNullOrBlank() &&
                ref.genreRaw.lowercase() == candGenreRaw.lowercase() -> 1.0
            ref.genreFamily == null || candFamily == null -> 0.6
            else -> genreCatCompat(ref.genreFamily, candFamily)
        }
        val anchor = ref.genreAnchor
        if (anchor == null || candFamily == null) return curScore
        val anchored = genreCatCompat(anchor, candFamily)
        return if (ref.genreFamily != null) 0.6 * curScore + 0.4 * anchored else anchored
    }

    /**
     * Explicit user genre whitelist/blacklist as a soft 0..1 score (never a hard
     * block). Null when no filter is configured — caller falls back to continuity.
     */
    private fun genreFilterScore(candGenreRaw: String?, autoDj: AutoDjSettings): Double? {
        if (autoDj.genreMode == "off" || autoDj.genres.isEmpty()) return null
        val raw = (candGenreRaw ?: "").trim().lowercase()
        val names = genreNames(listOf(raw))
        val inList = autoDj.genres.any { g ->
            val lc = g.trim().lowercase()
            raw == lc || lc in names
        }
        return if (autoDj.genreMode == "whitelist") {
            if (raw.isNotEmpty()) (if (inList) 1.0 else 0.0) else 0.5
        } else {
            if (raw.isNotEmpty()) (if (inList) 0.0 else 1.0) else 1.0 // blacklist: untagged pass
        }
    }

    // ── Anchors / history helpers ────────────────────────────────────────────────

    private fun bpmAnchor(): Int? = bpmHistory.takeIf { it.isNotEmpty() }?.let { (it.sum().toDouble() / it.size).roundToInt() }
    private fun yearAnchor(): Int? = yearHistory.takeIf { it.isNotEmpty() }?.let { (it.sum().toDouble() / it.size).roundToInt() }

    /**
     * Session genre anchor: the family that dominates the manually started song
     * (counted twice) and the last [FAMILY_WINDOW] DJ picks. Like the BPM and year
     * anchors it stops one off-genre or untagged pick from steering the session.
     */
    private fun genreAnchor(): String? {
        val recent = buildList {
            seedFamily?.let { add(it); add(it) }
            addAll(familyHistory)
        }
        if (recent.isEmpty()) return null
        return recent.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
    }

    private fun pushFamilyHistory(family: String) {
        familyHistory.addLast(family)
        while (familyHistory.size > FAMILY_WINDOW) familyHistory.removeFirst()
    }

    /**
     * What the web player hands the server with the play-start report of an Auto-DJ
     * pick (`_djTraceByFp`): the pool size, the winning score, how many similar
     * artists were in scope, which escape was used and the track it followed. Beyond
     * the server's journal line, its presence is what flags the play as an Auto-DJ
     * pick, the only plays skip learning reads. Clamped to the server's Joi caps — a
     * value out of range would make it reject the whole play-start.
     */
    private fun traceFor(
        o: Outcome.Picked,
        similar: Int,
        dropArtist: Boolean,
        escapeGenre: String?,
        current: EntryDto?,
    ) = PlayDjTrace(
        cands = o.candidates.coerceIn(0, 100_000),
        score = (o.score.coerceIn(-10.0, 10.0) * 1000).roundToInt() / 1000.0,
        similar = similar.coerceIn(0, 10_000),
        escape = escapeGenre?.take(80),
        dropArtist = dropArtist,
        curBpm = current?.bpm?.toDouble()?.takeIf { it in 0.0..1000.0 },
        curKey = current?.musicalKey?.take(16),
        curYear = current?.year?.takeIf { it in 0..3000 },
        curGenre = current?.genres?.takeIf { it.isNotEmpty() }?.joinToString(", ")?.take(120),
    )

    /** Lower-cased, trimmed genre tag of a song; null when it has none. */
    private fun genreKey(song: EntryDto): String? =
        song.genres?.takeIf { it.isNotEmpty() }?.joinToString(", ")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

    private fun pushGenreHistory(genre: String) {
        genreHistory.addLast(genre)
        while (genreHistory.size > GENRE_WINDOW) genreHistory.removeFirst()
    }

    /** The genre of the latest pick and how many picks in a row share it. */
    private fun genreConsecutive(): Pair<String?, Int> {
        val last = genreHistory.lastOrNull() ?: return null to 0
        return last to genreHistory.reversed().takeWhile { it == last }.size
    }

    /** A genre filling at least [GENRE_FREQ_THRESHOLD] of the window, once it holds enough picks. */
    private fun genreOverrepresented(): String? {
        if (genreHistory.size < GENRE_MIN_SAMPLE) return null
        return genreHistory.groupingBy { it }.eachCount()
            .entries.firstOrNull { it.value.toDouble() / genreHistory.size >= GENRE_FREQ_THRESHOLD }?.key
    }

    private fun pushBpmHistory(bpm: Int) { bpmHistory.addLast(bpm); while (bpmHistory.size > ANCHOR_WINDOW) bpmHistory.removeFirst() }
    private fun pushYearHistory(year: Int) { yearHistory.addLast(year); while (yearHistory.size > ANCHOR_WINDOW) yearHistory.removeFirst() }

    private fun rememberPath(path: String) { recentPaths.addLast(path); while (recentPaths.size > RECENT_PATHS) recentPaths.removeFirst() }

    private fun pushArtistHistory(artist: String) {
        val keys = artistKeys(artist)
        // Dedup (move-to-end): drop every entry sharing an artist identity, then
        // append. Collaboration-aware, so re-playing "Mel & Kim" moves the earlier
        // "Mel & Kim vs. Frantique" entry rather than leaving both in the window.
        artistHistory.removeAll { artistsOverlap(artistKeys(it), keys) }
        artistHistory.addLast(artist.trim())
        while (artistHistory.size > ARTIST_HISTORY_CAP) artistHistory.removeFirst()
    }

    companion object {
        /** Rolling window for the BPM/year anchor averages (webapp: 8). */
        private const val ANCHOR_WINDOW = 8
        /** DJ picks kept for the session genre anchor (webapp: last 8). */
        private const val FAMILY_WINDOW = 8
        /** Diversity scoring window (webapp DJ_ARTIST_COOLDOWN). */
        private const val DIVERSITY_WINDOW = 15
        /** Never repeat the same artist within this many picks (webapp DJ_ARTIST_HARD_FLOOR). */
        private const val HARD_FLOOR = 3
        /** Cap on the retained artist history. */
        private const val ARTIST_HISTORY_CAP = 50
        /** Literal-repeat dedup window. */
        private const val RECENT_PATHS = 30
        /** Genre-drift window (webapp DJ_GENRE_WINDOW). */
        private const val GENRE_WINDOW = 25
        /** Picks needed in the window before a genre can count as overrepresented. */
        private const val GENRE_MIN_SAMPLE = 10
        /** Consecutive same-genre picks that trigger the soft escape (webapp DJ_GENRE_CONSEC_SOFT). */
        private const val GENRE_CONSEC_SOFT = 3
        /** Consecutive same-genre picks that also drop the similar-artist scope (DJ_GENRE_CONSEC_HARD). */
        private const val GENRE_CONSEC_HARD = 5
        /** Share of the window that makes a genre overrepresented (DJ_GENRE_FREQ_THRESH). */
        private const val GENRE_FREQ_THRESHOLD = 0.40
        private const val TAG = "AutoDj"
        /** Weight of the server-learned skip penalty in the score (scoring.js). */
        private const val SKIP_PENALTY_WEIGHT = 0.15
        /** Years apart within which two songs are said to be of the same era. */
        private const val SAME_ERA_YEARS = 5

        /** The genres of a song one by one, lower-cased: a tag can hold several. */
        private fun genreNames(genres: List<String>?): Set<String> =
            genres.orEmpty().flatMap { it.split(',', ';', '/') }
                .mapNotNullTo(HashSet()) { it.trim().lowercase().takeIf(String::isNotEmpty) }

        // ── Collaboration-aware artist identity (webapp `_djArtistKeys`) ───────
        // A credit like "Eric Prydz & Steve Angello" or "Mel & Kim vs. Frantique"
        // is not the same string as "Eric Prydz" / "Mel & Kim", so comparing raw
        // names let a collaboration slip past the repeat guard immediately after
        // the solo act. Every artist is reduced to a SET of identity keys — the
        // whole credit plus each collaborator — and two artists are "the same"
        // when their sets intersect.

        /** Ignore split parts shorter than this — "dj", "mc" match far too much. */
        private const val ARTIST_PART_MIN = 3

        /** Split parts that are words, not artists. */
        private val ARTIST_PART_STOP = setOf(
            "the", "and", "of", "de", "la", "le", "les", "los", "las",
            "van", "von", "fire", "wind", "earth",
        )

        /** "A; B", "A feat. B", "A fe. B", "A vs. B", "A pres. B", "A x B". */
        private val COLLAB_SPLIT =
            Regex("""\s*;\s*|\s+(?:feat\.?|ft\.?|fe\.|featuring|vs\.?|pres\.?|presents?\b|\bx\b)\s+""", RegexOption.IGNORE_CASE)

        /** "A, B", "A & B", "A and B" — splits duos and lists into their parts. */
        private val DUO_SPLIT = Regex("""\s*,\s*|\s+(?:&|and)\s+""", RegexOption.IGNORE_CASE)

        /** A track or vinyl-side number leaked into the credit: "04. Clean Bandit", "A1. Donna Summer". */
        private val LEADING_NUMBER = Regex("""^[A-Z]?\d{1,3}\.\s*""")

        /** Combining marks left behind by NFD, so "Beyoncé" keys as "beyonce". */
        private val DIACRITICS = Regex("[\\u0300-\\u036f]")

        private val NON_ALNUM = Regex("[^a-z0-9]+")

        /** Normalise one credit (or one part of one) to a comparison key. */
        private fun artistKey(s: String?): String =
            Normalizer.normalize((s ?: "").lowercase(), Normalizer.Form.NFD)
                .replace(DIACRITICS, "")
                .replace(".", "")
                .replace(NON_ALNUM, " ")
                .trim()

        /** Every identity a credit stands for: the full name plus each collaborator. */
        private fun artistKeys(name: String?): Set<String> {
            val out = LinkedHashSet<String>()
            fun add(v: String?) {
                val key = artistKey(v)
                if (key.length < ARTIST_PART_MIN || key in ARTIST_PART_STOP) return
                out += key
            }
            add(name)
            // "04. Clean Bandit Fe. Mabel", "A1. Donna Summer": a leaked track / vinyl-side
            // number must not hide the main artist (src/util/artist-credit.js upstream).
            val credit = (name ?: "").replace(LEADING_NUMBER, "")
            add(credit)
            for (chunk in credit.split(COLLAB_SPLIT)) {
                add(chunk)
                for (part in chunk.split(DUO_SPLIT)) add(part)
            }
            // A credit that is entirely short or stop-words ("U2", "The") yields no
            // key above, which would silently disable the repeat guard for it. Fall
            // back to the whole normalised name, then to the raw trimmed name for a
            // credit that normalises to nothing at all (the band "!!!").
            if (out.isEmpty()) {
                val whole = artistKey(name).ifEmpty { (name ?: "").trim().lowercase() }
                if (whole.isNotEmpty()) out += whole
            }
            return out
        }

        /** True when two credits name at least one artist in common. */
        private fun artistsOverlap(a: Set<String>, b: Set<String>): Boolean =
            a.isNotEmpty() && b.isNotEmpty() && a.any { it in b }

        /**
         * Genre family of a song: the one the server attached when an admin has
         * approved genre-family rules, else a keyword match on the genre tag.
         * Null when the song carries no genre at all.
         */
        fun genreFamilyOf(song: EntryDto?): String? {
            song ?: return null
            song.genreFamily?.takeIf { it.isNotBlank() }?.let { return it }
            val raw = song.genres?.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: return null
            return genreCategory(raw.lowercase())
        }

        /** Family-to-family compatibility (web player's `_djGenreCatCompat`). */
        fun genreCatCompat(c1: String, c2: String): Double =
            if (c1 == c2) 0.9 else GENRE_MATRIX["$c1→$c2"] ?: 0.5

        private fun genreCategory(g: String): String = when {
            g.contains("ambient") || g.contains("chillout") || g.contains("downtempo") || g.contains("new age") -> "ambient"
            g.contains("disco") || g.contains("funk") || g.contains("soul") || g.contains("motown") -> "disco"
            g.contains("electronic") || g.contains("techno") || g.contains("house") ||
                g.contains("trance") || g.contains("dance") || g.contains("edm") ||
                g.contains("synth") || g.contains("electro") -> "electronic"
            g.contains("hardcore") || g.contains("hardstyle") || g.contains("gabber") -> "hard"
            g.contains("pop") || g.contains("rock") || g.contains("indie") ||
                g.contains("alternative") || g.contains("country") || g.contains("folk") ||
                g.contains("r&b") || g.contains("rnb") || g.contains("jazz") -> "soft"
            else -> "other"
        }

        private val GENRE_MATRIX: Map<String, Double> = mapOf(
            "electronic→disco" to 0.7, "disco→electronic" to 0.7,
            "electronic→ambient" to 0.35, "ambient→electronic" to 0.35,
            "disco→ambient" to 0.15, "ambient→disco" to 0.15,
            "electronic→soft" to 0.25, "soft→electronic" to 0.25,
            "disco→soft" to 0.45, "soft→disco" to 0.45,
            "ambient→soft" to 0.25, "soft→ambient" to 0.25,
            "electronic→hard" to 0.05, "hard→electronic" to 0.05,
            "disco→hard" to 0.05, "hard→disco" to 0.05,
            "ambient→hard" to 0.0, "hard→ambient" to 0.0,
            "soft→hard" to 0.15, "hard→soft" to 0.15,
        )
    }
}
