package com.tiritibambix.sharesonic.ui.autodj

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tiritibambix.sharesonic.R
import com.tiritibambix.sharesonic.ui.theme.textSecondary
import com.tiritibambix.sharesonic.utils.LocalIsTV
import com.tiritibambix.sharesonic.utils.TvCircleShape
import com.tiritibambix.sharesonic.utils.TvInitialFocus
import com.tiritibambix.sharesonic.utils.tvFocusRing
import com.tiritibambix.sharesonic.utils.tvPressKeys
import kotlin.math.roundToInt

/** The Auto-DJ switch of the player: a tap turns it on or off, a long press opens [onSettings]. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AutoDjButton(
    on: Boolean,
    onToggle: () -> Unit,
    onSettings: () -> Unit,
    size: Dp,
    iconSize: Dp,
) {
    val isTV = LocalIsTV.current
    Box(
        modifier = Modifier
            .tvPressKeys(isTV, onToggle, onSettings)
            .tvFocusRing(isTV, TvCircleShape)
            .size(size)
            .clip(CircleShape)
            .combinedClickable(
                role = Role.Switch,
                onLongClickLabel = stringResource(R.string.autodj_quick_settings),
                onLongClick = onSettings,
                onClick = onToggle,
            )
            .semantics { toggleableState = ToggleableState(on) },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.Headphones,
            contentDescription = stringResource(if (on) R.string.player_autodj_on else R.string.player_autodj_off),
            modifier = Modifier.size(iconSize),
            tint = if (on) MaterialTheme.colorScheme.primary
                   else MaterialTheme.colorScheme.textSecondary.copy(alpha = 0.45f)
        )
    }
}

/**
 * The Auto-DJ settings worth changing while listening, saved as they are changed. They are
 * the same ones as on the full screen, which [onOpenAll] opens.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutoDjQuickSheet(
    autoDjOn: Boolean,
    onToggleAutoDj: () -> Unit,
    onOpenAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val viewModel: AutoDjSettingsViewModel =
        viewModel(key = "autoDjQuick", factory = AutoDjSettingsViewModelFactory(context))
    val s by viewModel.settings.collectAsState()
    val similarAvailable by viewModel.similarAvailable.collectAsState()
    val isTV = LocalIsTV.current
    val tvFirst = remember { FocusRequester() }
    TvInitialFocus(isTV, tvFirst)
    LaunchedEffect(Unit) { viewModel.refreshFromServer() }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 16.dp)
                .then(if (isTV) Modifier.focusRequester(tvFirst).focusGroup() else Modifier)
        ) {
            SettingRow(label = stringResource(R.string.autodj_title)) {
                Switch(checked = autoDjOn, onCheckedChange = { onToggleAutoDj() })
            }
            SectionDivider()
            SettingRow(
                label = stringResource(R.string.autodj_use_similar),
                description = if (similarAvailable) null else stringResource(R.string.autodj_similar_unavailable)
            ) {
                Switch(
                    checked = s.useSimilarArtists,
                    onCheckedChange = viewModel::setUseSimilarArtists,
                    enabled = similarAvailable
                )
            }
            SettingRow(label = stringResource(R.string.autodj_use_bpm)) {
                Switch(checked = s.useBpm, onCheckedChange = viewModel::setUseBpm)
            }
            SettingRow(label = stringResource(R.string.autodj_use_harmonic)) {
                Switch(checked = s.useHarmonicMixing, onCheckedChange = viewModel::setUseHarmonicMixing)
            }
            StarRatingPicker(rating = s.minRating, onRatingChange = viewModel::setMinRating)
            SliderSetting(
                label = if (s.crossfadeDurationSec == 0) stringResource(R.string.autodj_crossfade_off)
                        else stringResource(R.string.autodj_crossfade_value, s.crossfadeDurationSec),
                value = s.crossfadeDurationSec.toFloat(),
                onValueChange = { viewModel.setCrossfadeDuration(it.roundToInt()) },
                valueRange = 0f..12f,
                steps = 11
            )
            SectionDivider()
            LinkRow(
                label = stringResource(R.string.autodj_all_settings),
                description = stringResource(R.string.autodj_all_settings_desc),
                onClick = onOpenAll
            )
        }
    }
}
