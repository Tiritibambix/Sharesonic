package com.tiritibambix.sharesonic.ui.autodj

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.data.api.models.LearnedItem
import com.tiritibambix.sharesonic.data.api.models.LearnedKind
import com.tiritibambix.sharesonic.data.api.models.LearnedSkipsResponse
import com.tiritibambix.sharesonic.data.settings.SkipLearning
import com.tiritibambix.sharesonic.ui.components.FrostedConfirmDialog
import com.tiritibambix.sharesonic.ui.theme.textSecondary
import com.tiritibambix.sharesonic.utils.LocalIsTV
import com.tiritibambix.sharesonic.utils.TvCircleShape
import com.tiritibambix.sharesonic.utils.TvInitialFocus
import com.tiritibambix.sharesonic.utils.TvListFocusEffect
import com.tiritibambix.sharesonic.utils.TvPillShape
import com.tiritibambix.sharesonic.utils.TvRefocusAfter
import com.tiritibambix.sharesonic.utils.rememberTvListFocus
import com.tiritibambix.sharesonic.utils.tvFocusRing

private class LearnedSection(val kind: LearnedKind, val titleRes: Int, val items: List<LearnedItem>) {
    fun keyOf(item: LearnedItem) = "${kind.apiName}:${item.key}"
}

/** One of the switches that say what a skip counts against. */
private class LearnSwitch(
    val key: String,
    val labelRes: Int,
    val on: Boolean,
    val change: (Boolean) -> SkipLearning,
)

private fun sectionsOf(learned: LearnedSkipsResponse): List<LearnedSection> = listOf(
    LearnedSection(LearnedKind.SONG, R.string.search_section_songs, learned.songs),
    LearnedSection(LearnedKind.ARTIST, R.string.search_section_artists, learned.artists),
    LearnedSection(LearnedKind.GENRE, R.string.autodj_learned_genres, learned.genres),
).filter { it.items.isNotEmpty() }

/**
 * What Velvet learned from the Auto-DJ picks the user skipped early: songs, artists and
 * genres it now plays less, each with a "Forget" button. Opened from the Auto-DJ settings.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LearnedSkipsScreen(
    viewModel: LearnedSkipsViewModel,
    onBack: () -> Unit,
    miniPlayerVisible: Boolean = false,
) {
    val state by viewModel.state.collectAsState()
    val isTV = LocalIsTV.current
    var confirmReset by remember { mutableStateOf(false) }
    val contentBlur by animateDpAsState(if (confirmReset) 18.dp else 0.dp, label = "contentBlur")
    val resetFocus = remember { FocusRequester() }
    TvRefocusAfter(isTV, confirmReset) { runCatching { resetFocus.requestFocus() } }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.blur(contentBlur),
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            stringResource(R.string.autodj_learned_title),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack, modifier = Modifier.tvFocusRing(isTV, TvCircleShape)) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.common_back),
                            )
                        }
                    }
                )
            }
        ) { padding ->
            Box(Modifier.padding(padding).fillMaxSize()) {
                when (val s = state) {
                    is LearnedSkipsState.Loading ->
                        CircularProgressIndicator(Modifier.align(Alignment.Center))
                    is LearnedSkipsState.Error -> CenteredMessage(
                        title = s.message ?: stringResource(R.string.autodj_learned_unsupported),
                        // Asking again won't change an old server's answer.
                        onRetry = if (s.message != null) viewModel::load else null,
                    )
                    is LearnedSkipsState.Ready -> {
                        val sections = remember(s.learned, s.learning.on) {
                            if (s.learning.on) sectionsOf(s.learned) else emptyList()
                        }
                        LearnedList(
                            sections = sections,
                            learning = s.learning,
                            reportPlays = s.reportPlays,
                            miniPlayerVisible = miniPlayerVisible,
                            resetFocus = resetFocus,
                            onLearning = viewModel::setLearning,
                            onForget = viewModel::forget,
                            onForgetAll = { confirmReset = true },
                        )
                    }
                }
            }
        }

        if (confirmReset) {
            FrostedConfirmDialog(
                title = stringResource(R.string.autodj_learned_reset),
                message = stringResource(R.string.autodj_learned_reset_message),
                confirmLabel = stringResource(R.string.autodj_learned_forget),
                onConfirm = {
                    confirmReset = false
                    viewModel.forgetAll()
                },
                onDismiss = { confirmReset = false },
                destructive = true,
            )
        }
    }
}

@Composable
private fun LearnedList(
    sections: List<LearnedSection>,
    learning: SkipLearning,
    reportPlays: Boolean,
    miniPlayerVisible: Boolean,
    resetFocus: FocusRequester,
    onLearning: (SkipLearning) -> Unit,
    onForget: (LearnedKind, LearnedItem) -> Unit,
    onForgetAll: () -> Unit,
) {
    val isTV = LocalIsTV.current
    val listState = rememberLazyListState()
    val listFocus = rememberTvListFocus(isTV)
    // The rows' keys, and those of every item of the list in order: the focus has to skip
    // the introduction and the section titles.
    val switches = buildList {
        add(LearnSwitch("learn", R.string.autodj_learn, learning.on) { learning.copy(on = it) })
        if (learning.on) {
            add(LearnSwitch("learn_songs", R.string.search_section_songs, learning.songs) { learning.copy(songs = it) })
            add(LearnSwitch("learn_artists", R.string.search_section_artists, learning.artists) { learning.copy(artists = it) })
            add(LearnSwitch("learn_genres", R.string.autodj_learned_genres, learning.genres) { learning.copy(genres = it) })
        }
    }
    val rowKeys = switches.map { it.key } + sections.flatMap { section -> section.items.map(section::keyOf) }
    val itemKeys = switches.map { it.key } + "intro" + sections.flatMap { section ->
        listOf(section.kind.apiName) + section.items.map(section::keyOf)
    }
    TvListFocusEffect(listFocus, listState, keys = rowKeys, indexOf = { itemKeys.indexOf(it) })

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().then(listFocus.listModifier { rowKeys }),
        contentPadding = PaddingValues(bottom = if (miniPlayerVisible) 96.dp else 16.dp),
    ) {
        items(switches, key = { it.key }) { switch ->
            Box(Modifier.padding(start = if (switch.key == "learn") 0.dp else 16.dp)) {
                SettingRow(
                    label = stringResource(switch.labelRes),
                    description = if (switch.key == "learn") stringResource(R.string.autodj_learn_desc) else null,
                ) {
                    Switch(
                        checked = switch.on,
                        onCheckedChange = { onLearning(switch.change(it)) },
                        modifier = listFocus.itemModifier(switch.key, rowKeys.indexOf(switch.key)),
                    )
                }
            }
        }
        item(key = "intro") {
            // Nothing to say when it learns from nothing.
            if (learning.on && (learning.songs || learning.artists || learning.genres)) Text(
                when {
                    sections.isNotEmpty() -> stringResource(R.string.autodj_learned_intro)
                    reportPlays -> stringResource(R.string.autodj_learned_empty) + "\n" +
                        stringResource(R.string.autodj_learned_empty_desc)
                    else -> stringResource(
                        R.string.autodj_learned_report_off,
                        stringResource(R.string.autodj_report_plays)
                    )
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.textSecondary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        sections.forEach { section ->
            item(key = section.kind.apiName) {
                Text(
                    stringResource(section.titleRes),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                )
            }
            items(section.items, key = section::keyOf) { item ->
                val key = section.keyOf(item)
                LearnedRow(
                    item = item,
                    onForget = { onForget(section.kind, item) },
                    buttonModifier = listFocus.itemModifier(key, rowKeys.indexOf(key)),
                )
            }
        }
        if (sections.isNotEmpty()) item(key = "reset") {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                OutlinedButton(
                    onClick = onForgetAll,
                    modifier = Modifier.focusRequester(resetFocus).tvFocusRing(isTV, TvPillShape),
                ) { Text(stringResource(R.string.autodj_learned_reset)) }
            }
        }
    }
}

@Composable
private fun LearnedRow(item: LearnedItem, onForget: () -> Unit, buttonModifier: Modifier) {
    val isTV = LocalIsTV.current
    val skips = stringResource(R.string.autodj_learned_skips, item.skips)
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                item.label?.takeIf { it.isNotBlank() } ?: "—",
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (item.excluded) "$skips · ${stringResource(R.string.autodj_learned_excluded)}" else skips,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.textSecondary,
            )
        }
        TextButton(onClick = onForget, modifier = buttonModifier.tvFocusRing(isTV, TvPillShape)) {
            Text(stringResource(R.string.autodj_learned_forget))
        }
    }
}

@Composable
private fun CenteredMessage(title: String, detail: String? = null, onRetry: (() -> Unit)? = null) {
    val isTV = LocalIsTV.current
    val retryFocus = remember { FocusRequester() }
    if (onRetry != null) TvInitialFocus(isTV, retryFocus)
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (detail != null) {
            Text(
                detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.textSecondary,
                textAlign = TextAlign.Center,
            )
        }
        if (onRetry != null) {
            OutlinedButton(
                onClick = onRetry,
                modifier = Modifier.focusRequester(retryFocus).tvFocusRing(isTV, TvPillShape),
            ) { Text(stringResource(R.string.common_retry)) }
        }
    }
}
