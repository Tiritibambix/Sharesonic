package com.tiritibambix.sharesonic.ui.playlists

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.data.api.models.GenreCount
import com.tiritibambix.sharesonic.data.api.models.SongFilters
import com.tiritibambix.sharesonic.ui.autodj.StarRatingPicker
import com.tiritibambix.sharesonic.ui.components.FrostedCard
import com.tiritibambix.sharesonic.ui.components.FrostedOverlay
import com.tiritibambix.sharesonic.ui.theme.textSecondary
import com.tiritibambix.sharesonic.utils.LocalIsTV
import com.tiritibambix.sharesonic.utils.TvCircleShape
import com.tiritibambix.sharesonic.utils.TvInitialFocus
import com.tiritibambix.sharesonic.utils.TvPillShape
import com.tiritibambix.sharesonic.utils.TvRefocusAfter
import com.tiritibambix.sharesonic.utils.TvRowShape
import com.tiritibambix.sharesonic.utils.tvFocusRing
import com.tiritibambix.sharesonic.utils.tvKeyboardOptions
import com.tiritibambix.sharesonic.utils.tvTextFieldKeys

/** First year of each decade offered as a shortcut. */
private val DECADES = 1950..2020 step 10

private val LIMITS = listOf(25, 50, 100, 200, 500, 1000)

/** Sort names of the server, with their labels. */
private val SORTS = listOf(
    "artist" to R.string.smart_sort_artist,
    "album" to R.string.smart_sort_album,
    "year_asc" to R.string.smart_sort_oldest,
    "year_desc" to R.string.smart_sort_newest,
    "rating" to R.string.smart_sort_rating,
    "play_count" to R.string.smart_sort_played,
    "last_played" to R.string.smart_sort_recent,
    "random" to R.string.smart_sort_random,
)

/**
 * The rules of an automatic playlist: genres, years, rating, artist, already played or not.
 * The number of matching songs follows every change. [onSaved] gets the id of the playlist.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartPlaylistEditScreen(
    isNew: Boolean,
    viewModel: SmartPlaylistEditViewModel,
    onBack: () -> Unit,
    onSaved: (id: Int) -> Unit,
    miniPlayerVisible: Boolean = false,
) {
    val state by viewModel.state.collectAsState()
    val isTV = LocalIsTV.current
    var pickingGenres by remember { mutableStateOf(false) }
    val genreRow = remember { FocusRequester() }
    TvRefocusAfter(isTV, pickingGenres) { runCatching { genreRow.requestFocus() } }

    LaunchedEffect(state.savedId) { state.savedId?.let(onSaved) }

    val contentBlur by animateDpAsState(if (pickingGenres) 18.dp else 0.dp, label = "contentBlur")
    val barBottomPadding by animateDpAsState(if (miniPlayerVisible) 68.dp else 0.dp, label = "barBottomPadding")

    Scaffold(
        modifier = Modifier.blur(contentBlur).imePadding(),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(if (isNew) R.string.smart_new else R.string.smart_edit_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.tvFocusRing(isTV, TvCircleShape)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                }
            )
        },
        bottomBar = {
            if (!state.loading && state.error == null) {
                SaveBar(state, viewModel::save, Modifier.navigationBarsPadding().padding(bottom = barBottomPadding))
            }
        }
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            val error = state.error
            when {
                state.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                error != null -> Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(error, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                    OutlinedButton(onClick = viewModel::load, modifier = Modifier.tvFocusRing(isTV, TvPillShape)) {
                        Text(stringResource(R.string.common_retry))
                    }
                }
                else -> RulesForm(state, viewModel, genreRow, onPickGenres = {
                    viewModel.loadGenres()
                    pickingGenres = true
                })
            }
        }
    }

    if (pickingGenres) {
        GenrePicker(
            genres = state.genres,
            error = state.genresError,
            selected = state.playlist.filters.genres,
            onChange = viewModel::setGenres,
            onDismiss = { pickingGenres = false },
        )
    }
}

/** How many songs match, and the save button. */
@Composable
private fun SaveBar(state: SmartPlaylistEditState, onSave: () -> Unit, modifier: Modifier) {
    Surface(tonalElevation = 3.dp) {
        Row(
            modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                state.matches?.let { pluralStringResource(R.plurals.smart_matches, it, it) } ?: "…",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = onSave, modifier = Modifier.tvFocusRing(LocalIsTV.current, TvPillShape)) {
                Text(stringResource(R.string.common_save))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RulesForm(
    state: SmartPlaylistEditState,
    viewModel: SmartPlaylistEditViewModel,
    genreRow: FocusRequester,
    onPickGenres: () -> Unit,
) {
    val isTV = LocalIsTV.current
    val filters = state.playlist.filters
    val nameField = remember { FocusRequester() }
    TvInitialFocus(isTV, nameField)

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 8.dp)
    ) {
        Text(
            stringResource(R.string.smart_intro),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.textSecondary,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        RuleField(
            value = state.playlist.name,
            onValueChange = viewModel::setName,
            label = stringResource(R.string.playlists_name_label),
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .fillMaxWidth()
                .then(if (isTV) Modifier.focusRequester(nameField) else Modifier),
        )

        RuleTitle(R.string.autodj_learned_genres)
        ChoiceRow(
            text = filters.genres.joinToString(", ").ifEmpty { stringResource(R.string.smart_genres_any) },
            onClick = onPickGenres,
            modifier = if (isTV) Modifier.focusRequester(genreRow) else Modifier,
        )

        RuleTitle(R.string.smart_years)
        FlowRow(
            modifier = Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RuleChip(
                stringResource(R.string.smart_years_any),
                selected = state.yearFrom.isEmpty() && state.yearTo.isEmpty(),
            ) { viewModel.setYears("", "") }
            DECADES.forEach { first ->
                val last = first + 9
                RuleChip(
                    "$first–${(last % 100).toString().padStart(2, '0')}",
                    selected = state.yearFrom == "$first" && state.yearTo == "$last",
                ) { viewModel.setYears("$first", "$last") }
            }
        }
        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RuleField(
                value = state.yearFrom,
                onValueChange = { viewModel.setYears(it, state.yearTo) },
                label = stringResource(R.string.smart_year_from),
                modifier = Modifier.weight(1f),
                keyboardType = KeyboardType.Number,
            )
            RuleField(
                value = state.yearTo,
                onValueChange = { viewModel.setYears(state.yearFrom, it) },
                label = stringResource(R.string.smart_year_to),
                modifier = Modifier.weight(1f),
                keyboardType = KeyboardType.Number,
            )
        }

        RuleTitle(R.string.autodj_section_min_rating)
        StarRatingPicker(rating = filters.minRating / 2, onRatingChange = viewModel::setMinRating)

        RuleField(
            value = filters.artistSearch,
            onValueChange = viewModel::setArtist,
            label = stringResource(R.string.smart_artist),
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp).fillMaxWidth(),
        )

        RuleTitle(R.string.smart_listened)
        FlowRow(
            modifier = Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(
                "any" to R.string.smart_listened_any,
                "never" to R.string.smart_listened_never,
                "played" to R.string.smart_listened_played,
            ).forEach { (status, label) ->
                RuleChip(stringResource(label), selected = filters.playedStatus == status) {
                    viewModel.setPlayedStatus(status)
                }
            }
        }

        RuleTitle(R.string.smart_sort)
        Box {
            var open by remember { mutableStateOf(false) }
            ChoiceRow(
                text = SORTS.firstOrNull { it.first == state.playlist.effectiveSort }?.let { stringResource(it.second) }.orEmpty(),
                onClick = { open = true },
            )
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                SORTS.forEach { (sort, label) ->
                    DropdownMenuItem(
                        text = { Text(stringResource(label)) },
                        onClick = {
                            open = false
                            viewModel.setSort(sort)
                        },
                        modifier = Modifier.tvFocusRing(isTV, TvRowShape, 1f),
                    )
                }
            }
        }

        RuleTitle(R.string.smart_max)
        FlowRow(
            modifier = Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LIMITS.forEach { limit ->
                RuleChip("$limit", selected = state.playlist.limit == limit) { viewModel.setLimit(limit) }
            }
        }

        if (filters.hasOtherRules()) {
            Text(
                stringResource(R.string.smart_other_rules),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.textSecondary,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

/** Rules of the web player this screen has no field for. They are kept as they are. */
private fun SongFilters.hasOtherRules(): Boolean =
    starred || selectedVpaths.isNotEmpty() || minPlayCount > 0

@Composable
private fun RuleTitle(titleRes: Int) {
    Text(
        stringResource(titleRes),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
    )
}

@Composable
private fun RuleChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        modifier = Modifier.tvFocusRing(LocalIsTV.current, TvPillShape),
    )
}

@Composable
private fun RuleField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    val isTV = LocalIsTV.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done).tvKeyboardOptions(isTV),
        modifier = modifier.tvTextFieldKeys(isTV),
    )
}

/** The current choice; pressing it opens the list to choose from. */
@Composable
private fun ChoiceRow(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .tvFocusRing(LocalIsTV.current, TvRowShape, 1f)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            Icons.Default.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.textSecondary,
        )
    }
}

/** Search among the genres of the library and tick some. A song matches with any of them. */
@Composable
private fun GenrePicker(
    genres: List<GenreCount>?,
    error: String?,
    selected: List<String>,
    onChange: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val isTV = LocalIsTV.current
    var query by remember { mutableStateOf("") }
    // The genres already chosen come first, and stay there when unticked.
    val chosenFirst = remember(genres) {
        val counts = genres.orEmpty().associateBy { it.genre }
        selected.map { counts[it] ?: GenreCount(it) } + genres.orEmpty().filterNot { it.genre in selected }
    }
    val shown = remember(chosenFirst, query) {
        chosenFirst.filter { it.genre.contains(query.trim(), ignoreCase = true) }
    }

    FrostedOverlay(onDismiss = onDismiss) {
        FrostedCard(Modifier.statusBarsPadding().imePadding().heightIn(max = 560.dp)) {
            Text(
                stringResource(R.string.autodj_learned_genres),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.smart_genres_search)) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done).tvKeyboardOptions(isTV),
                modifier = Modifier.fillMaxWidth().tvTextFieldKeys(isTV),
            )
            Box(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 48.dp)) {
                when {
                    genres == null && error == null ->
                        CircularProgressIndicator(Modifier.size(24.dp).align(Alignment.Center), strokeWidth = 2.dp)
                    genres == null -> Text(
                        error.orEmpty(),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.align(Alignment.Center),
                    )
                    else -> LazyColumn {
                        // "reggae" finds Reggae, Roots Reggae…: take them all in one go.
                        if (query.isNotBlank() && shown.size > 1) {
                            item(key = "\n") {
                                val all = shown.all { it.genre in selected }
                                GenreRow(stringResource(R.string.smart_select_all), shown.size, all) {
                                    val names = shown.map { it.genre }
                                    onChange(if (all) selected - names.toSet() else (selected + names).distinct())
                                }
                                HorizontalDivider()
                            }
                        }
                        items(shown, key = { it.genre }) { item ->
                            val ticked = item.genre in selected
                            GenreRow(item.genre, item.count, ticked) {
                                onChange(if (ticked) selected - item.genre else selected + item.genre)
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(
                    onClick = { onChange(emptyList()) },
                    modifier = Modifier.tvFocusRing(isTV, TvPillShape),
                ) { Text(stringResource(R.string.smart_genres_any)) }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.tvFocusRing(isTV, TvPillShape),
                ) { Text(stringResource(R.string.common_ok)) }
            }
        }
    }
}

@Composable
private fun GenreRow(label: String, count: Int, ticked: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusRing(LocalIsTV.current, TvRowShape, 1f)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(checked = ticked, onCheckedChange = null)
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (count > 0) {
            Text(
                "$count",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.textSecondary,
            )
        }
    }
}
