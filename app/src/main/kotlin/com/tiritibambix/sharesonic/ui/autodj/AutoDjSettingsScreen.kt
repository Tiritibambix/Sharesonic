package com.tiritibambix.sharesonic.ui.autodj

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.data.settings.BPM_RANGE_MAX
import com.tiritibambix.sharesonic.data.AutoDjSync
import com.tiritibambix.sharesonic.ui.components.FrostedChoiceDialog
import com.tiritibambix.sharesonic.ui.theme.textSecondary
import com.tiritibambix.sharesonic.utils.LocalIsTV
import com.tiritibambix.sharesonic.utils.TvCircleShape
import com.tiritibambix.sharesonic.utils.TvInitialFocus
import com.tiritibambix.sharesonic.utils.TvPillShape
import com.tiritibambix.sharesonic.utils.TvRefocusAfter
import com.tiritibambix.sharesonic.utils.TvRowShape
import com.tiritibambix.sharesonic.utils.tvFocusRing
import com.tiritibambix.sharesonic.utils.tvKeyboardOptions
import com.tiritibambix.sharesonic.utils.tvSliderKeys
import com.tiritibambix.sharesonic.utils.tvTextFieldKeys
import kotlin.math.roundToInt

/**
 * Embeddable Auto-DJ settings content (no Scaffold / TopAppBar).
 * Used both by [AutoDjSettingsScreen] (standalone) and by the
 * "Auto-DJ" tab inside SettingsScreen.
 */
@Composable
fun AutoDjSettingsContent(
    viewModel: AutoDjSettingsViewModel,
    onOpenLearned: () -> Unit,
    modifier: Modifier = Modifier,
    miniPlayerVisible: Boolean = false
) {
    val s by viewModel.settings.collectAsState()
    val vpaths by viewModel.availableVpaths.collectAsState()
    val similarAvailable by viewModel.similarAvailable.collectAsState()
    val isTV = LocalIsTV.current
    // TV: land on the first setting rather than the top-bar icon.
    val tvFirst = remember { FocusRequester() }
    TvInitialFocus(isTV, tvFirst)

    val synced by viewModel.synced.collectAsState()
    val serverChoice by viewModel.serverChoice.collectAsState()
    val revision by AutoDjSync.revision.collectAsState()
    LaunchedEffect(Unit) { viewModel.refreshFromServer() }
    TvRefocusAfter(isTV, serverChoice != null) { runCatching { tvFirst.requestFocus() } }

    // Leave room for the mini player bar so the last rows (genres, source folders…)
    // aren't hidden behind it.
    val bottomPadding by animateDpAsState(
        targetValue = if (miniPlayerVisible) 108.dp else 32.dp,
        label = "autoDjBottomPadding"
    )

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .then(if (isTV) Modifier.focusRequester(tvFirst) else Modifier),
        contentPadding = PaddingValues(bottom = bottomPadding)
    ) {

        // ── Shared with the server ────────────────────────────────────────
        item { SectionHeader(stringResource(R.string.autodj_section_sync)) }
        item {
            SettingRow(
                label = stringResource(R.string.autodj_sync),
                description = stringResource(
                    if (synced) R.string.autodj_sync_on_desc else R.string.autodj_sync_off_desc
                )
            ) {
                Switch(checked = synced, onCheckedChange = viewModel::setSynced)
            }
        }

        // ── BPM Continuity ────────────────────────────────────────────────
        item { SectionDivider() }
        item {
            SectionHeader(stringResource(R.string.autodj_section_bpm))
        }
        item {
            SettingRow(
                label = stringResource(R.string.autodj_use_bpm),
                description = stringResource(R.string.autodj_use_bpm_desc)
            ) {
                Switch(
                    checked = s.useBpm,
                    onCheckedChange = viewModel::setUseBpm
                )
            }
        }
        item {
            AnimatedVisibility(visible = s.useBpm) {
                // Soft-scoring: this is the BPM proximity tolerance — candidates
                // within ±N of the blended reference score highest, tapering off
                // beyond. (The old wide-range / "require BPM" hard filters are
                // gone under the batch-scoring model.)
                SliderSetting(
                    label = "${stringResource(R.string.autodj_bpm_tight)}  ±${s.bpmTightRange}",
                    value = s.bpmTightRange.toFloat(),
                    onValueChange = { viewModel.setBpmTightRange(it.roundToInt()) },
                    valueRange = 1f..BPM_RANGE_MAX.toFloat(),
                    steps = BPM_RANGE_MAX - 2
                )
            }
        }

        // ── Harmonic Mixing ───────────────────────────────────────────────
        item { SectionDivider() }
        item { SectionHeader(stringResource(R.string.autodj_section_harmonic)) }
        item {
            SettingRow(
                label = stringResource(R.string.autodj_use_harmonic),
                description = stringResource(R.string.autodj_use_harmonic_desc)
            ) {
                Switch(
                    checked = s.useHarmonicMixing,
                    onCheckedChange = viewModel::setUseHarmonicMixing
                )
            }
        }

        // ── Similar Artists ───────────────────────────────────────────────
        item { SectionDivider() }
        item { SectionHeader(stringResource(R.string.autodj_section_artists)) }
        item {
            // The source (ListenBrainz / TIDAL / Last.fm / Off) is the server admin's
            // choice. When it is Off or unconfigured the lookup always comes back
            // empty, so say so rather than offering a switch that silently does nothing.
            SettingRow(
                label = stringResource(R.string.autodj_use_similar),
                description = stringResource(
                    if (similarAvailable) R.string.autodj_use_similar_desc
                    else R.string.autodj_similar_unavailable
                )
            ) {
                Switch(
                    checked = s.useSimilarArtists,
                    onCheckedChange = viewModel::setUseSimilarArtists,
                    enabled = similarAvailable
                )
            }
        }
        item {
            StepperSetting(
                label = stringResource(R.string.autodj_artist_cooldown),
                description = stringResource(R.string.autodj_artist_cooldown_desc),
                value = s.artistCooldown,
                onDecrement = { viewModel.setArtistCooldown(s.artistCooldown - 1) },
                onIncrement = { viewModel.setArtistCooldown(s.artistCooldown + 1) },
                min = 1,
                max = 10
            )
        }

        // ── Genre Filter ──────────────────────────────────────────────────
        item { SectionDivider() }
        item { SectionHeader(stringResource(R.string.autodj_section_genre)) }
        item {
            val offLabel = stringResource(R.string.autodj_filter_off)
            val wlLabel = stringResource(R.string.autodj_filter_whitelist)
            val blLabel = stringResource(R.string.autodj_filter_blacklist)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    stringResource(R.string.autodj_filter_mode),
                    style = MaterialTheme.typography.bodyMedium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("off" to offLabel, "whitelist" to wlLabel, "blacklist" to blLabel)
                        .forEach { (mode, label) ->
                            FilterChip(
                                selected = s.genreMode == mode,
                                onClick = { viewModel.setGenreMode(mode) },
                                label = { Text(label) },
                                modifier = Modifier.tvFocusRing(isTV, TvRowShape)
                            )
                        }
                }
            }
        }
        item {
            AnimatedVisibility(visible = s.genreMode != "off") {
                TagListEditor(
                    label = stringResource(R.string.autodj_genres_label),
                    placeholder = stringResource(R.string.autodj_genres_placeholder),
                    values = s.genres,
                    revision = revision,
                    onUpdate = viewModel::setGenres
                )
            }
        }

        // ── Keyword Filter ────────────────────────────────────────────────
        // Client-side blocker (Velvet's server has no equivalent field). The
        // Auto-DJ engine drops blocked candidates from the scored batch; see
        // KeywordFilter.isBlocked for the exact matching rule.
        item { SectionDivider() }
        item { SectionHeader(stringResource(R.string.autodj_section_keyword)) }
        item {
            SettingRow(
                label = stringResource(R.string.autodj_keyword_enable),
                description = stringResource(R.string.autodj_keyword_desc)
            ) {
                Switch(
                    checked = s.keywordFilterEnabled,
                    onCheckedChange = viewModel::setKeywordFilterEnabled
                )
            }
        }
        item {
            AnimatedVisibility(visible = s.keywordFilterEnabled) {
                TagListEditor(
                    label = stringResource(R.string.autodj_keywords_label),
                    placeholder = stringResource(R.string.autodj_keywords_placeholder),
                    values = s.keywordFilterWords,
                    revision = revision,
                    onUpdate = viewModel::setKeywordFilterWords
                )
            }
        }

        // ── Track length ──────────────────────────────────────────────────
        // Velvet v0.4.24 hard scope filter: skip short interludes/skits and long
        // DJ mixes/concert rips. Bounds are minutes here, sent as seconds.
        item { SectionDivider() }
        item { SectionHeader(stringResource(R.string.autodj_section_duration)) }
        item {
            SettingRow(
                label = stringResource(R.string.autodj_duration_enable),
                description = stringResource(R.string.autodj_duration_desc)
            ) {
                Switch(
                    checked = s.durationFilterEnabled,
                    onCheckedChange = viewModel::setDurationFilterEnabled
                )
            }
        }
        item {
            AnimatedVisibility(visible = s.durationFilterEnabled) {
                Column {
                    StepperSetting(
                        label = stringResource(R.string.autodj_duration_min),
                        description = stringResource(R.string.autodj_duration_min_desc),
                        value = s.minDurationSec / 60,
                        onDecrement = { viewModel.setMinDurationSec((s.minDurationSec / 60 - 1).coerceAtLeast(0) * 60) },
                        onIncrement = { viewModel.setMinDurationSec((s.minDurationSec / 60 + 1) * 60) },
                        min = 0,
                        max = 20
                    )
                    StepperSetting(
                        label = stringResource(R.string.autodj_duration_max),
                        description = stringResource(R.string.autodj_duration_max_desc),
                        value = s.maxDurationSec / 60,
                        onDecrement = { viewModel.setMaxDurationSec((s.maxDurationSec / 60 - 1).coerceAtLeast(0) * 60) },
                        onIncrement = { viewModel.setMaxDurationSec((s.maxDurationSec / 60 + 1) * 60) },
                        min = 0,
                        max = 30
                    )
                    SettingRow(
                        label = stringResource(R.string.autodj_duration_allow_unknown),
                        description = stringResource(R.string.autodj_duration_allow_unknown_desc)
                    ) {
                        Switch(
                            checked = s.allowUnknownDuration,
                            onCheckedChange = viewModel::setAllowUnknownDuration
                        )
                    }
                }
            }
        }

        // ── Crossfade ─────────────────────────────────────────────────────
        item { SectionDivider() }
        item { SectionHeader(stringResource(R.string.autodj_section_crossfade)) }
        item {
            SliderSetting(
                label = if (s.crossfadeDurationSec == 0) stringResource(R.string.autodj_crossfade_off)
                        else stringResource(R.string.autodj_crossfade_value, s.crossfadeDurationSec),
                value = s.crossfadeDurationSec.toFloat(),
                onValueChange = { viewModel.setCrossfadeDuration(it.roundToInt()) },
                // 0–12 in 1-second steps: 11 intermediate positions → 13 total
                valueRange = 0f..12f,
                steps = 11
            )
        }

        // ── Minimum Rating ────────────────────────────────────────────────
        item { SectionDivider() }
        item { SectionHeader(stringResource(R.string.autodj_section_min_rating)) }
        item {
            StarRatingPicker(
                rating = s.minRating,
                onRatingChange = viewModel::setMinRating
            )
        }

        // ── Source Library ────────────────────────────────────────────────
        item { SectionDivider() }
        item { SectionHeader(stringResource(R.string.autodj_section_source)) }
        item {
            SourceFoldersSelector(
                vpaths = vpaths,
                selected = s.sourceFolders,
                onSelectionChange = viewModel::setSourceFolders
            )
        }

        // ── Reporting to Velvet ───────────────────────────────────────────
        item { SectionDivider() }
        item { SectionHeader(stringResource(R.string.autodj_section_reporting)) }
        item {
            SettingRow(
                label = stringResource(R.string.autodj_report_plays),
                description = stringResource(R.string.autodj_report_plays_desc)
            ) {
                Switch(
                    checked = s.reportPlays,
                    onCheckedChange = viewModel::setReportPlays
                )
            }
        }
        item {
            LinkRow(
                label = stringResource(R.string.autodj_learned_title),
                description = stringResource(R.string.autodj_learned_desc),
                onClick = onOpenLearned
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutoDjSettingsScreen(
    viewModel: AutoDjSettingsViewModel,
    onBack: () -> Unit,
    onOpenLearned: () -> Unit,
    miniPlayerVisible: Boolean = false
) {
    val serverChoice by viewModel.serverChoice.collectAsState()
    val contentBlur by animateDpAsState(
        targetValue = if (serverChoice != null) 18.dp else 0.dp,
        label = "contentBlur"
    )
    Scaffold(
        modifier = Modifier.blur(contentBlur),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.autodj_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.tvFocusRing(LocalIsTV.current, TvCircleShape)) {
                        Icon(Icons.Default.Menu, contentDescription = stringResource(R.string.common_menu))
                    }
                }
            )
        }
    ) { padding ->
        AutoDjSettingsContent(
            viewModel,
            onOpenLearned = onOpenLearned,
            modifier = Modifier.padding(padding),
            miniPlayerVisible = miniPlayerVisible
        )
    }

    if (serverChoice != null) {
        FrostedChoiceDialog(
            title = stringResource(R.string.autodj_sync_choice_title),
            message = stringResource(R.string.autodj_sync_choice_message),
            choices = listOf(
                stringResource(R.string.autodj_sync_keep_server) to { viewModel.startSync(useServer = true) },
                stringResource(R.string.autodj_sync_keep_device) to { viewModel.startSync(useServer = false) },
            ),
            onDismiss = viewModel::dismissServerChoice,
        )
    }
}

// ── Star rating picker ────────────────────────────────────────────────────────

/**
 * Horizontal row of 5 tappable stars plus an explicit reset control.
 * [rating] = 0 means "any rating" (no minimum); 1–5 = star minimum.
 *
 * Tapping a star sets the minimum to that star's value; tapping the
 * already-active star, OR the dedicated "clear" button, resets to 0
 * ("Any rating") — the clear button makes the reset path discoverable
 * instead of relying on users guessing they must re-tap the lit star.
 */
@Composable
internal fun StarRatingPicker(
    rating: Int,
    onRatingChange: (Int) -> Unit
) {
    val isTV = LocalIsTV.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = if (rating == 0) stringResource(R.string.autodj_min_rating_any)
                   else stringResource(R.string.autodj_min_rating_value, rating),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            (1..5).forEach { star ->
                IconButton(
                    onClick = {
                        // Tap the active star again → reset to 0 (any)
                        onRatingChange(if (rating == star) 0 else star)
                    },
                    modifier = Modifier.tvFocusRing(isTV, TvCircleShape, 1.1f).size(36.dp)
                ) {
                    Icon(
                        imageVector = if (star <= rating) Icons.Filled.Star
                                      else Icons.Filled.StarBorder,
                        contentDescription = stringResource(
                            if (star == 1) R.string.player_rating_star else R.string.player_rating_stars,
                            star
                        ),
                        tint = if (star <= rating) MaterialTheme.colorScheme.primary
                               else MaterialTheme.colorScheme.textSecondary.copy(alpha = 0.38f),
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            // Explicit, always-visible way back to "Any rating" — avoids the
            // dead end where users couldn't figure out how to clear the minimum.
            // TV: stays enabled (a no-op at "any") — disabling the focused
            // button would drop the D-pad focus.
            IconButton(
                onClick = { if (rating != 0) onRatingChange(0) },
                enabled = isTV || rating != 0,
                modifier = Modifier.tvFocusRing(isTV, TvCircleShape, 1.1f).size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.autodj_clear_rating),
                    tint = if (rating != 0) MaterialTheme.colorScheme.textSecondary
                           else MaterialTheme.colorScheme.textSecondary.copy(alpha = 0.25f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

// ── Source folder checkboxes ──────────────────────────────────────────────────

/**
 * Checkbox list of available library vpaths.
 * Empty [selected] means all folders are included (shown as all checked).
 * Checking all folders back → resets to empty (= all, no explicit list).
 */
@Composable
private fun SourceFoldersSelector(
    vpaths: List<String>,
    selected: List<String>,
    onSelectionChange: (List<String>) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            stringResource(R.string.autodj_source_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.textSecondary
        )
        Spacer(Modifier.height(4.dp))

        if (vpaths.isEmpty()) {
            Text(
                stringResource(R.string.autodj_source_not_loaded),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
            return@Column
        }

        // Treat empty `selected` as "all folders selected"
        val effectiveSelected = if (selected.isEmpty()) vpaths.toSet() else selected.toSet()

        vpaths.forEach { vpath ->
            val isChecked = vpath in effectiveSelected
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .tvFocusRing(LocalIsTV.current, TvRowShape, 1.02f)
                    .clickable {
                        val newSelected = if (isChecked) effectiveSelected - vpath
                                          else effectiveSelected + vpath
                        // All selected or none selected → store empty (= "all library")
                        val toStore = if (newSelected.isEmpty() || newSelected.size == vpaths.size)
                            emptyList()
                        else
                            newSelected.toList().sorted()
                        onSelectionChange(toStore)
                    }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = isChecked,
                    onCheckedChange = null   // click handled by Row
                )
                Spacer(Modifier.width(8.dp))
                Text(vpath, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

// ── Comma-separated list editor (keywords, genres) ────────────────────────────

@Composable
private fun TagListEditor(
    label: String,
    placeholder: String,
    values: List<String>,
    /** Changes when [values] were replaced by something other than this field. */
    revision: Int,
    onUpdate: (List<String>) -> Unit
) {
    // Once the user types, the field shows exactly what they typed. Rebuilding it from the
    // parsed list on each key turned "rock,m" into "rock, m" under the cursor, so the next
    // letters landed in the wrong place.
    var typed by remember(revision) { mutableStateOf<String?>(null) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(
            value = typed ?: values.joinToString(", "),
            onValueChange = { v ->
                typed = v
                onUpdate(v.split(",").map { it.trim() }.filter { it.isNotBlank() })
            },
            modifier = Modifier.fillMaxWidth().tvTextFieldKeys(LocalIsTV.current),
            placeholder = { Text(placeholder) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done).tvKeyboardOptions(LocalIsTV.current),
            singleLine = false,
            minLines = 2
        )
    }
}

// ── Reusable layout helpers ───────────────────────────────────────────────────

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)
    )
}

@Composable
internal fun SectionDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        color = MaterialTheme.colorScheme.outlineVariant
    )
}

@Composable
internal fun SettingRow(
    label: String,
    description: String? = null,
    control: @Composable () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            if (!description.isNullOrBlank()) {
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.textSecondary
                )
            }
        }
        // TV: a visible ring around the switch (Material's own focus cue is a
        // faint 10 % circle on the thumb).
        if (LocalIsTV.current) {
            Box(Modifier.tvFocusRing(true, TvPillShape)) { control() }
        } else {
            control()
        }
    }
}

/** A row that opens another screen. */
@Composable
internal fun LinkRow(label: String, description: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusRing(LocalIsTV.current, TvRowShape, 1.02f)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.textSecondary
            )
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.textSecondary
        )
    }
}

@Composable
internal fun SliderSetting(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        // TV: Left / Right move one notch (Material3 1.3.0's Slider takes focus
        // but ignores the arrow keys).
        val isTV = LocalIsTV.current
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            modifier = Modifier
                .fillMaxWidth()
                .tvFocusRing(isTV, TvPillShape, 1f)
                .tvSliderKeys(
                    isTV,
                    value = value,
                    range = valueRange,
                    step = (valueRange.endInclusive - valueRange.start) / (steps + 1),
                    onValueChange = onValueChange,
                )
        )
    }
}

@Composable
private fun StepperSetting(
    label: String,
    description: String? = null,
    value: Int,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
    min: Int,
    max: Int
) {
    val isTV = LocalIsTV.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            if (!description.isNullOrBlank()) {
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.textSecondary
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // TV: both stay enabled (no-op at the limits) — a button that
            // disables itself while focused drops the D-pad focus.
            FilledTonalIconButton(
                onClick = { if (value > min) onDecrement() },
                enabled = isTV || value > min,
                modifier = Modifier.tvFocusRing(isTV, TvCircleShape, 1.1f).size(36.dp)
            ) {
                Text("−", style = MaterialTheme.typography.titleMedium)
            }
            Text(
                "$value",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.widthIn(min = 28.dp),
                textAlign = TextAlign.Center
            )
            FilledTonalIconButton(
                onClick = { if (value < max) onIncrement() },
                enabled = isTV || value < max,
                modifier = Modifier.tvFocusRing(isTV, TvCircleShape, 1.1f).size(36.dp)
            ) {
                Text("+", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}
