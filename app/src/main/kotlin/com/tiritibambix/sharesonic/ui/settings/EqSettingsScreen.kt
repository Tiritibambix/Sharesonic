package com.tiritibambix.sharesonic.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import com.tiritibambix.sharesonic.R
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tiritibambix.sharesonic.data.settings.SettingsRepository
import com.tiritibambix.sharesonic.playback.EqualizerController
import com.tiritibambix.sharesonic.ui.theme.textSecondary
import com.tiritibambix.sharesonic.utils.LocalIsTV
import com.tiritibambix.sharesonic.utils.TvCircleShape
import com.tiritibambix.sharesonic.utils.TvInitialFocus
import com.tiritibambix.sharesonic.utils.TvPillShape
import com.tiritibambix.sharesonic.utils.tvFocusRing
import com.tiritibambix.sharesonic.utils.tvSliderKeys
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class EqViewModel(private val repo: SettingsRepository) : ViewModel() {

    val available: Boolean = EqualizerController.available
    val bandCount: Int = EqualizerController.bandCount
    val levelRangeMb: Pair<Short, Short> =
        EqualizerController.levelRangeMb ?: ((-1500).toShort() to 1500.toShort())
    val centerFreqsHz: List<Int> = (0 until bandCount).map { EqualizerController.centerFreqHz(it) }

    val resumeOnBluetooth: StateFlow<Boolean> =
        repo.resumeOnBluetooth.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun setResumeOnBluetooth(value: Boolean) {
        viewModelScope.launch { repo.saveResumeOnBluetooth(value) }
    }

    private val _enabled = MutableStateFlow(EqualizerController.enabled)
    val enabled: StateFlow<Boolean> = _enabled

    private val _levelsMb = MutableStateFlow((0 until bandCount).map { EqualizerController.getBandLevelMb(it) })
    val levelsMb: StateFlow<List<Short>> = _levelsMb

    fun setEnabled(value: Boolean) {
        EqualizerController.enabled = value
        _enabled.value = value
        persist()
    }

    fun setBand(index: Int, levelMb: Short) {
        EqualizerController.setBandLevelMb(index, levelMb)
        _levelsMb.update { list ->
            list.toMutableList().also { if (index in it.indices) it[index] = levelMb }
        }
        persist()
    }

    fun reset() {
        for (i in 0 until bandCount) EqualizerController.setBandLevelMb(i, 0)
        _levelsMb.value = List(bandCount) { 0.toShort() }
        persist()
    }

    private fun persist() {
        viewModelScope.launch { repo.saveEqSettings(_enabled.value, _levelsMb.value) }
    }
}

class EqViewModelFactory(private val repo: SettingsRepository) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return EqViewModel(repo) as T
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EqSettingsScreen(
    viewModel: EqViewModel,
    onBack: () -> Unit,
    miniPlayerVisible: Boolean = false,
) {
    val isTV = LocalIsTV.current
    // TV: land on the first switch rather than the back arrow.
    val tvFirst = remember { FocusRequester() }
    TvInitialFocus(isTV, tvFirst)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.eq_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.tvFocusRing(isTV, TvCircleShape)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                }
            )
        }
    ) { padding ->
        val resumeOnBluetooth by viewModel.resumeOnBluetooth.collectAsState()
        val enabled by viewModel.enabled.collectAsState()
        val levels by viewModel.levelsMb.collectAsState()
        val (minMb, maxMb) = viewModel.levelRangeMb

        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.bluetooth_resume), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.bluetooth_resume_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.textSecondary
                    )
                }
                Switch(
                    checked = resumeOnBluetooth,
                    onCheckedChange = viewModel::setResumeOnBluetooth,
                    modifier = Modifier
                        .then(if (isTV) Modifier.focusRequester(tvFirst) else Modifier)
                        .tvFocusRing(isTV, TvPillShape)
                )
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            if (!viewModel.available) {
                Text(
                    stringResource(R.string.eq_unavailable),
                    color = MaterialTheme.colorScheme.textSecondary,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
                return@Column
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.eq_enable), style = MaterialTheme.typography.titleMedium)
                Switch(
                    checked = enabled,
                    onCheckedChange = viewModel::setEnabled,
                    modifier = Modifier.tvFocusRing(isTV, TvPillShape)
                )
            }
            TextButton(
                onClick = viewModel::reset,
                modifier = Modifier.tvFocusRing(isTV, TvPillShape)
            ) { Text(stringResource(R.string.eq_reset_flat)) }
            Spacer(Modifier.height(8.dp))

            viewModel.centerFreqsHz.forEachIndexed { index, freq ->
                val levelMb = levels.getOrElse(index) { 0.toShort() }
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(formatFreq(freq), style = MaterialTheme.typography.labelMedium)
                        Text(
                            formatGain(levelMb),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.textSecondary
                        )
                    }
                    // TV: Left / Right step the band by 1 dB (Material3 1.3.0's
                    // Slider takes focus but ignores the arrow keys).
                    Slider(
                        value = levelMb.toFloat(),
                        onValueChange = { v -> viewModel.setBand(index, v.toInt().toShort()) },
                        valueRange = minMb.toFloat()..maxMb.toFloat(),
                        enabled = enabled,
                        modifier = Modifier
                            .tvFocusRing(isTV, TvPillShape, 1f)
                            .tvSliderKeys(
                                isTV && enabled,
                                value = levelMb.toFloat(),
                                range = minMb.toFloat()..maxMb.toFloat(),
                                step = 100f,
                                onValueChange = { v -> viewModel.setBand(index, v.toInt().toShort()) },
                            )
                    )
                }
            }
            Spacer(Modifier.height(if (miniPlayerVisible) 96.dp else 24.dp))
        }
    }
}

private fun formatFreq(hz: Int): String =
    if (hz >= 1000) {
        val k = hz / 1000.0
        if (k % 1.0 == 0.0) "${k.toInt()} kHz" else "%.1f kHz".format(k)
    } else "$hz Hz"

/** Millibels → signed dB, e.g. "+6 dB", "-3 dB", "0 dB". */
private fun formatGain(levelMb: Short): String {
    val db = levelMb / 100
    return if (db > 0) "+$db dB" else "$db dB"
}
