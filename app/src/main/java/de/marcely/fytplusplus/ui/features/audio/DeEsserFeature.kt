package de.marcely.fytplusplus.ui.features.audio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.canbus.SyuSoundConnection
import de.marcely.fytplusplus.ui.audio.DeEsserMethod
import de.marcely.fytplusplus.ui.audio.EngineState
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.NoticeCard
import de.marcely.fytplusplus.ui.components.OptionRow
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.components.SwitchRow
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.FeatureToggle
import de.marcely.fytplusplus.ui.features.Privilege
import de.marcely.fytplusplus.util.str
import kotlin.math.roundToInt

object DeEsserFeature : Feature {
    override val id = "de_esser"
    override val title: String get() = str(R.string.de_esser_de_esser)
    override val description: String get() = str(R.string.de_esser_softens_harsh_sounds_your_music)
    override val icon: ImageVector = Icons.Rounded.GraphicEq
    override val category = FeatureCategory.SOUND

    // Only some of its methods need root, so the feature itself does not.
    override val requires = Privilege.NONE

    @Composable
    override fun KeepFresh() {
        val viewModel: DeEsserViewModel = viewModel()
        LifecycleResumeEffect(Unit) {
            viewModel.refresh()
            onPauseOrDispose { }
        }
    }

    @Composable
    override fun state(): FeatureState {
        val viewModel: DeEsserViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val toggle = FeatureToggle(uiState.isEnabled, viewModel::setEnabled, isLoading = uiState.work != null)
        val problem = (uiState.engine as? EngineState.Failed)?.deEsser == true ||
            (uiState.method == DeEsserMethod.SIMPLE && uiState.message != null)
        return when {
            !uiState.isEnabled -> FeatureState(stringResource(R.string.common_off), toggle = toggle)
            problem -> FeatureState(stringResource(R.string.common_problem_see_details), StatusTone.ERROR, toggle)
            else -> FeatureState(stringResource(R.string.common_on_2, uiState.method.title), StatusTone.ACTIVE, toggle)
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: DeEsserViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()

        // Listening to the removed part ends with leaving this screen.
        LifecycleResumeEffect(Unit) {
            onPauseOrDispose { viewModel.setOnlyRemoved(false) }
        }

        if (uiState.opticalMode == SyuSoundConnection.MODE_FULL_BYPASS) {
            NoticeCard(
                title = stringResource(R.string.de_esser_doesnt_reach_optical_output),
                text = stringResource(R.string.de_esser_full_bypass_change_set_dudus)
            )
        }

        SettingsCard {
            AudioLabel(stringResource(R.string.common_method))
            // The method waiting for the warning to be confirmed.
            var asked by remember { mutableStateOf<DeEsserMethod?>(null) }
            Column(modifier = Modifier.selectableGroup()) {
                DeEsserMethod.entries.forEach { method ->
                    val isAvailable = !method.needsRoot || !uiState.isRootMissing
                    OptionRow(
                        title = method.title,
                        description = method.summary,
                        isSelected = uiState.method == method,
                        isEnabled = isAvailable && uiState.work == null,
                        tag = if (method.needsRoot) stringResource(R.string.common_system_effect) else null,
                        warning = if (isAvailable) null else stringResource(R.string.common_needs_root),
                        onClick = {
                            // Between the two system effects nothing new happens to the system.
                            if (method.needsRoot && !uiState.method.needsRoot) asked = method
                            else viewModel.setMethod(method)
                        }
                    )
                }
            }
            asked?.let { method ->
                SystemEffectDialog(
                    name = method.title,
                    onConfirm = {
                        viewModel.setMethod(method)
                        asked = null
                    },
                    onCancel = { asked = null }
                )
            }
            SystemEffectStatus(
                engine = uiState.engine,
                isConcerned = (uiState.engine as? EngineState.Failed)?.deEsser == true,
                isUsed = uiState.method.needsRoot,
                isEnabled = uiState.isEnabled,
                message = uiState.message.takeIf { !uiState.method.needsRoot },
                offHint = stringResource(R.string.de_esser_switch_de_esser_hear)
            )
        }

        // The simple method has no way to play what it takes away.
        if (uiState.method.needsRoot) {
            SettingsCard {
                SwitchRow(
                    title = stringResource(R.string.de_esser_hear_only_whats_removed),
                    description = stringResource(R.string.de_esser_testing_switches_off_when_you),
                    isChecked = uiState.onlyRemoved,
                    onCheckedChange = viewModel::setOnlyRemoved,
                    isEnabled = uiState.isEnabled && uiState.engine == EngineState.Running && uiState.work == null
                )
            }
        }

        SettingsCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) { AudioLabel(stringResource(R.string.common_fine_tuning)) }
                // Kept in place while hidden, so that the card does not jump when a setting changes.
                TextButton(
                    onClick = viewModel::reset,
                    enabled = !uiState.isDefault,
                    modifier = Modifier.alpha(if (uiState.isDefault) 0f else 1f)
                ) { Text(stringResource(R.string.common_reset)) }
            }
            Tuning(uiState, viewModel)
        }

        // DeBess finds the "s" by itself.
        if (uiState.method != DeEsserMethod.DEBESS) {
            SettingsCard {
                // Here, so that the graph follows the thumbs while they are dragged.
                var range by remember(uiState.lowHz, uiState.highHz) {
                    mutableStateOf(uiState.lowHz.toFloat()..uiState.highHz.toFloat())
                }
                BandSlider(range = range, onRangeChange = { range = it }, onCommit = viewModel::setBand)
                SibilanceSpectrum(range)
            }
        }

        UnloadSystemEffect(uiState.isLoaded, uiState.work, stringResource(R.string.de_esser_adaptive_leveler), viewModel::unload)

        HelpSection(help(uiState.method))
    }

    @Composable
    private fun Tuning(uiState: DeEsserUiState, viewModel: DeEsserViewModel) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when (uiState.method) {
                DeEsserMethod.SIMPLE ->
                    TuningSlider(stringResource(R.string.common_strength), uiState.strength, 0, 100, "%", stringResource(R.string.de_esser_higher_catches_more), viewModel::setStrength)

                DeEsserMethod.ADAPTIVE -> {
                    TuningSlider(
                        stringResource(R.string.common_strength), uiState.strength, 0, 100, "%",
                        stringResource(R.string.de_esser_higher_catches_more_but_also), viewModel::setStrength
                    )
                    TuningSlider(
                        stringResource(R.string.de_esser_largest_cut), uiState.maxCutDb, 3, 30, " dB",
                        stringResource(R.string.de_esser_most_ever_takes_away), viewModel::setMaxCut
                    )
                }

                DeEsserMethod.DEBESS -> {
                    TuningSlider(
                        stringResource(R.string.de_esser_intensity), uiState.intensity, 0, 100, "%",
                        stringResource(R.string.de_esser_how_readily_reacts), viewModel::setIntensity
                    )
                    TuningSlider(
                        stringResource(R.string.de_esser_sharpness), uiState.sharpness, 5, 100, "%",
                        stringResource(R.string.de_esser_how_picky_about_what_counts), viewModel::setSharpness
                    )
                    TuningSlider(
                        stringResource(R.string.de_esser_depth), uiState.depth, 0, 100, "%",
                        stringResource(R.string.de_esser_lower_cuts_more), viewModel::setDepth
                    )
                    TuningSlider(
                        stringResource(R.string.de_esser_filter), uiState.filter, 1, 100, "%",
                        stringResource(R.string.de_esser_lower_cuts_deeper_into_sound), viewModel::setFilter
                    )
                }
            }
        }
    }

    private fun help(method: DeEsserMethod): String {
        val common = str(R.string.de_esser_no_method_removes_every_without)
        val root = str(R.string.de_esser_this_method_runs_as_effect)
        return when (method) {
            DeEsserMethod.SIMPLE ->
                str(R.string.de_esser_androids_own_compressor_working_your) + common
            DeEsserMethod.ADAPTIVE ->
                str(R.string.de_esser_cuts_when_your_range_gets) + root + common
            DeEsserMethod.DEBESS ->
                str(R.string.de_esser_debess_by_chris_johnson_airwindows) +
                    root + common
        }
    }
}

@Composable
private fun BandSlider(
    range: ClosedFloatingPointRange<Float>,
    onRangeChange: (ClosedFloatingPointRange<Float>) -> Unit,
    onCommit: (Int, Int) -> Unit
) {
    fun khz(hz: Float) = "%.1f".format(hz / 1000f)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) { AudioLabel(stringResource(R.string.de_esser_where)) }
        Text(
            text = "${khz(range.start)} – ${khz(range.endInclusive)} kHz",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold
        )
    }
    RangeSlider(
        value = range,
        onValueChange = onRangeChange,
        onValueChangeFinished = { onCommit(range.start.roundToInt(), range.endInclusive.roundToInt()) },
        valueRange = 2000f..14000f,
        modifier = Modifier.fillMaxWidth()
    )
}
