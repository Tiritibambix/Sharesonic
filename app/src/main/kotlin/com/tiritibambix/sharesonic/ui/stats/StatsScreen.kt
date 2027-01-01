package com.tiritibambix.sharesonic.ui.stats

import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.data.api.models.StatsArtist
import com.tiritibambix.sharesonic.data.api.models.StatsResponse
import com.tiritibambix.sharesonic.data.api.models.StatsSong
import com.tiritibambix.sharesonic.ui.common.thumbnailUrl
import com.tiritibambix.sharesonic.ui.player.NoArtworkThumb
import com.tiritibambix.sharesonic.ui.player.PlayerViewModel
import com.tiritibambix.sharesonic.ui.theme.textPrimary
import com.tiritibambix.sharesonic.ui.theme.textSecondary
import com.tiritibambix.sharesonic.utils.LocalIsTV
import com.tiritibambix.sharesonic.utils.TvCircleShape
import com.tiritibambix.sharesonic.utils.TvListFocusEffect
import com.tiritibambix.sharesonic.utils.TvPillShape
import com.tiritibambix.sharesonic.utils.TvRowShape
import com.tiritibambix.sharesonic.utils.UserMessages
import com.tiritibambix.sharesonic.utils.rememberTvListFocus
import com.tiritibambix.sharesonic.utils.tvFocusRing
import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.GregorianCalendar
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * Listening statistics for a week, a month or a year: time listened, favourite artists and
 * songs, and when the music is played. Tapping an artist lists their songs, tapping a song
 * plays it. Velvet computes everything, web player included.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatsScreen(
    viewModel: StatsViewModel,
    playerViewModel: PlayerViewModel,
    onBack: () -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenNowPlaying: () -> Unit,
    miniPlayerVisible: Boolean = false,
) {
    val state by viewModel.state.collectAsState()
    val session by viewModel.session.collectAsState()
    val isTV = LocalIsTV.current
    val locale = LocalContext.current.resources.configuration.locales[0]
    val scope = rememberCoroutineScope()

    // Row whose artist or song is being fetched.
    var busyRow by remember { mutableStateOf<String?>(null) }
    fun open(row: String, action: suspend () -> Boolean) {
        if (busyRow != null) return
        busyRow = row
        scope.launch {
            try {
                if (!action()) UserMessages.show(R.string.stats_open_failed)
            } finally {
                busyRow = null
            }
        }
    }

    val stats = state.stats?.takeIf { it.totalPlays > 0 }
    val artists = stats?.topArtists.orEmpty()
    val songs = stats?.topSongs.orEmpty()
    fun artistKey(index: Int) = "artist_$index"
    fun songKey(index: Int) = "song_$index"

    val reportOff = !state.loading && state.error == null && !state.reportPlays

    // TV: starts on the selected period; back from an artist, on that artist's row.
    val listState = rememberLazyListState()
    val listFocus = rememberTvListFocus(isTV)
    val itemKeys = listOfNotNull(PERIOD_KEY, "reportOff".takeIf { reportOff }, "summary", "charts", "artists") + artists.indices.map(::artistKey) +
        "songs" + songs.indices.map(::songKey)
    TvListFocusEffect(
        listFocus, listState,
        keys = listOf(PERIOD_KEY) + artists.indices.map(::artistKey) + songs.indices.map(::songKey),
        indexOf = { itemKeys.indexOf(it) },
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.stats_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.tvFocusRing(isTV, TvCircleShape)) {
                        Icon(Icons.Default.Menu, contentDescription = stringResource(R.string.common_menu))
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(bottom = if (miniPlayerVisible) 96.dp else 16.dp),
        ) {
            item(key = PERIOD_KEY) {
                PeriodPicker(state, locale, viewModel::setPeriod, viewModel::move, listFocus.itemModifier(PERIOD_KEY))
            }
            if (reportOff) {
                item(key = "reportOff") {
                    Text(
                        stringResource(R.string.stats_report_off, stringResource(R.string.autodj_report_plays)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.textSecondary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
            val error = state.error
            when {
                state.loading -> item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                error != null -> item(key = "error") {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(error, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                        OutlinedButton(
                            onClick = {
                                // TV: this button goes away, the focus returns to the period.
                                listFocus.pendingKey = PERIOD_KEY
                                viewModel.load()
                            },
                            modifier = Modifier.tvFocusRing(isTV, TvPillShape),
                        ) { Text(stringResource(R.string.common_retry)) }
                    }
                }
                stats == null -> item(key = "empty") {
                    Text(
                        stringResource(R.string.stats_empty),
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(32.dp),
                    )
                }
                else -> {
                    // The charts come before the lists: on TV the list only scrolls to what
                    // takes the focus, so nothing after the last row could be reached.
                    item(key = "summary") { Summary(stats, locale) }
                    item(key = "charts") { Charts(stats, locale) }
                    item(key = "artists") { SectionTitle(R.string.stats_top_artists) }
                    itemsIndexed(artists, key = { i, _ -> artistKey(i) }) { i, artist ->
                        ArtistRow(
                            rank = i + 1, artist = artist, locale = locale,
                            busy = busyRow == artistKey(i),
                            modifier = listFocus.itemModifier(artistKey(i)),
                            onClick = {
                                open(artistKey(i)) {
                                    viewModel.openArtist(artist.artist).also { if (it) onOpenArtist(artist.artist) }
                                }
                            },
                        )
                    }
                    item(key = "songs") { SectionTitle(R.string.stats_top_songs) }
                    itemsIndexed(songs, key = { i, _ -> songKey(i) }) { i, song ->
                        SongRow(
                            rank = i + 1, song = song, locale = locale,
                            coverUrl = song.coverArt?.let { session?.thumbnailUrl(it) },
                            busy = busyRow == songKey(i),
                            modifier = listFocus.itemModifier(songKey(i)),
                            onClick = {
                                open(songKey(i)) {
                                    val found = viewModel.findSong(song)
                                    if (found != null) {
                                        playerViewModel.playSong(found)
                                        onOpenNowPlaying()
                                    }
                                    found != null
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

/** List and focus key of the period picker, the first item. */
private const val PERIOD_KEY = "period"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PeriodPicker(
    state: StatsState,
    locale: Locale,
    onPeriod: (StatsPeriod) -> Unit,
    onMove: (Int) -> Unit,
    selectedModifier: Modifier,
) {
    val isTV = LocalIsTV.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatsPeriod.entries.forEach { period ->
                val selected = period == state.period
                FilterChip(
                    selected = selected,
                    onClick = { onPeriod(period) },
                    label = {
                        Text(
                            stringResource(
                                when (period) {
                                    StatsPeriod.WEEK -> R.string.stats_week
                                    StatsPeriod.MONTH -> R.string.stats_month
                                    StatsPeriod.YEAR -> R.string.stats_year
                                }
                            )
                        )
                    },
                    modifier = (if (selected) selectedModifier else Modifier).tvFocusRing(isTV, TvPillShape),
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onMove(-1) }, modifier = Modifier.tvFocusRing(isTV, TvCircleShape)) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                    contentDescription = stringResource(R.string.stats_previous),
                )
            }
            Text(
                periodLabel(state.period, state.start, locale),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            // TV: a button that disables itself while focused loses the focus.
            IconButton(
                onClick = { onMove(1) },
                enabled = isTV || state.offset < 0,
                modifier = Modifier.tvFocusRing(isTV, TvCircleShape),
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = stringResource(R.string.stats_next),
                )
            }
        }
    }
}

@Composable
private fun StatsCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
    ) {
        Box(Modifier.padding(16.dp)) { content() }
    }
}

@Composable
private fun Summary(stats: StatsResponse, locale: Locale) {
    StatsCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Column {
                Text(
                    stringResource(R.string.stats_listened),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.textSecondary,
                )
                Text(
                    duration(stats.listenedMs, locale),
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.textPrimary,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Figure(stats.totalPlays, R.string.stats_plays, locale, Modifier.weight(1f))
                Figure(stats.uniqueSongs, R.string.stats_unique, locale, Modifier.weight(1f))
                Figure(stats.newDiscoveries, R.string.stats_new, locale, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Figure(value: Int, labelRes: Int, locale: Locale, modifier: Modifier) {
    Column(modifier) {
        Text(
            NumberFormat.getIntegerInstance(locale).format(value),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.textPrimary,
        )
        Text(
            stringResource(labelRes),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.textSecondary,
        )
    }
}

/** When the music is played: by hour, and by day of the week. */
@Composable
private fun Charts(stats: StatsResponse, locale: Locale) {
    val context = LocalContext.current
    val hours = remember(context) {
        val format = DateFormat.getTimeFormat(context)
        // Any day without a clock change will do.
        List(24) { format.format(GregorianCalendar(2024, 0, 15, it, 0).time) }
    }
    val days = remember(locale) { DayOfWeek.values().map { it.getDisplayName(TextStyle.FULL, locale) } }
    val shortDays = remember(locale) { DayOfWeek.values().map { it.getDisplayName(TextStyle.SHORT, locale) } }

    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        val byHour: @Composable (Modifier) -> Unit = { modifier ->
            BarChart(
                R.string.stats_by_hour, stats.byHour, hours,
                axis = listOf(0, 6, 12, 18).map { hours[it] }, axisAlign = TextAlign.Start, modifier,
            )
        }
        val byDay: @Composable (Modifier) -> Unit = { modifier ->
            BarChart(R.string.stats_by_day, stats.byWeekday, days, shortDays, TextAlign.Center, modifier)
        }
        if (maxWidth >= 600.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                byHour(Modifier.weight(1f))
                byDay(Modifier.weight(1f))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                byHour(Modifier.fillMaxWidth())
                byDay(Modifier.fillMaxWidth())
            }
        }
    }
}

/**
 * Number of plays per slot. One bar is singled out and read out in words above the chart:
 * the highest, until another one is tapped.
 *
 * @param names full name of each slot, for the line above
 * @param axis labels under the bars, spread evenly
 */
@Composable
private fun BarChart(
    titleRes: Int,
    values: List<Int>,
    names: List<String>,
    axis: List<String>,
    axisAlign: TextAlign,
    modifier: Modifier,
) {
    val max = values.maxOrNull() ?: 0
    if (max <= 0 || values.size != names.size) return
    var tapped by remember(values) { mutableStateOf<Int?>(null) }
    val selected = tapped ?: values.indexOf(max)
    val accent = MaterialTheme.colorScheme.primary
    val baseline = MaterialTheme.colorScheme.outlineVariant
    val title = stringResource(titleRes)
    val spoken = values.withIndex().filter { it.value > 0 }.joinToString { "${names[it.index]}: ${it.value}" }

    StatsCard(modifier) {
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.textPrimary)
            Text(
                "${names[selected]}  ·  ${pluralStringResource(R.plurals.stats_play_count, values[selected], values[selected])}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.textSecondary,
            )
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
                    .height(96.dp)
                    .clearAndSetSemantics { contentDescription = "$title. $spoken" }
                    .pointerInput(values) {
                        detectTapGestures { tap ->
                            tapped = (tap.x / size.width * values.size).toInt().coerceIn(values.indices)
                        }
                    }
            ) {
                val slot = size.width / values.size
                val barWidth = (slot - 2.dp.toPx()).coerceIn(1f, 28.dp.toPx())
                val radius = CornerRadius(minOf(4.dp.toPx(), barWidth / 2))
                val floor = size.height - 1.dp.toPx()
                values.forEachIndexed { i, value ->
                    if (value > 0) {
                        // A slot with a single play stays visible.
                        val height = (floor * value / max).coerceAtLeast(3.dp.toPx())
                        val left = slot * i + (slot - barWidth) / 2
                        val bar = Path().apply {
                            addRoundRect(
                                RoundRect(
                                    Rect(Offset(left, floor - height), Size(barWidth, height)),
                                    topLeft = radius, topRight = radius,
                                )
                            )
                        }
                        drawPath(bar, accent, alpha = if (i == selected) 1f else 0.55f)
                    }
                }
                drawLine(baseline, Offset(0f, floor), Offset(size.width, floor), strokeWidth = 1.dp.toPx())
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp).clearAndSetSemantics { }) {
                axis.forEach { label ->
                    Text(
                        label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.textSecondary,
                        textAlign = axisAlign,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(titleRes: Int) {
    Text(
        stringResource(titleRes),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.textPrimary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun ArtistRow(
    rank: Int,
    artist: StatsArtist,
    locale: Locale,
    busy: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    RankedRow(rank, artist.artist, duration(artist.listenedMs, locale), artist.plays, locale, busy, modifier, onClick)
}

@Composable
private fun SongRow(
    rank: Int,
    song: StatsSong,
    locale: Locale,
    coverUrl: String?,
    busy: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    RankedRow(rank, song.title ?: "—", song.artist.orEmpty(), song.plays, locale, busy, modifier, onClick) {
        val shape = RoundedCornerShape(6.dp)
        if (coverUrl != null) {
            AsyncImage(
                model = coverUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(44.dp).clip(shape),
            )
        } else {
            NoArtworkThumb(seedKey = song.hash, modifier = Modifier.size(44.dp), shape = shape)
        }
    }
}

@Composable
private fun RankedRow(
    rank: Int,
    title: String,
    subtitle: String,
    plays: Int,
    locale: Locale,
    busy: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    cover: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .tvFocusRing(LocalIsTV.current, TvRowShape, 1.02f)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val numbers = NumberFormat.getIntegerInstance(locale)
        Text(
            numbers.format(rank),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.textSecondary,
            textAlign = TextAlign.End,
            modifier = Modifier.width(20.dp),
        )
        if (cover != null) cover()
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (busy) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        } else {
            Text(
                pluralStringResource(R.plurals.stats_play_count, plays, plays),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.textSecondary,
            )
        }
    }
}

/** "12 h 34 min" in the user's language; whole hours from 100 h. */
private fun duration(ms: Long, locale: Locale): String {
    val minutes = ms / 60_000
    val hours = Measure(minutes / 60, MeasureUnit.HOUR)
    val rest = Measure(minutes % 60, MeasureUnit.MINUTE)
    val format = MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.SHORT)
    return when {
        minutes < 60 -> format.formatMeasures(rest)
        minutes >= 6_000 || minutes % 60 == 0L -> format.formatMeasures(hours)
        else -> format.formatMeasures(hours, rest)
    }
}

/** "28 Dec – 3 Jan 2027", "January 2027" or "2027". */
private fun periodLabel(period: StatsPeriod, start: LocalDate, locale: Locale): String {
    fun format(date: LocalDate, parts: String): String =
        date.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, parts), locale))
    return when (period) {
        StatsPeriod.WEEK -> "${format(start, "dMMM")} – ${format(start.plusDays(6), "dMMMy")}"
        StatsPeriod.MONTH -> format(start, "MMMMy").replaceFirstChar { it.titlecase(locale) }
        StatsPeriod.YEAR -> start.year.toString()
    }
}
