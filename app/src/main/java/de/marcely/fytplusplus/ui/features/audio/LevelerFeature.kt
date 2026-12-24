package de.marcely.fytplusplus.ui.features.audio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.ui.audio.EngineState
import de.marcely.fytplusplus.ui.audio.LevelerAmount
import de.marcely.fytplusplus.ui.audio.LevelerMethod
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.OptionRow
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.FeatureToggle
import de.marcely.fytplusplus.ui.features.Privilege
import de.marcely.fytplusplus.util.str

object LevelerFeature : Feature {
    override val id = "audio_leveler"
    override val title: String get() = str(R.string.leveler_adaptive_leveler)
    override val description: String get() =
        str(R.string.leveler_evens_out_loud_quiet_passages)
    override val icon: ImageVector = Icons.Rounded.Compress
    override val category = FeatureCategory.SOUND

    // Only one of its methods needs root, so the feature itself does not.
    override val requires = Privilege.NONE

    @Composable
    override fun KeepFresh() {
        val viewModel: LevelerViewModel = viewModel()
        LifecycleResumeEffect(Unit) {
            viewModel.refresh()
            onPauseOrDispose { }
        }
    }

    @Composable
    override fun state(): FeatureState {
        val viewModel: LevelerViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val toggle = FeatureToggle(uiState.isEnabled, viewModel::setEnabled, isLoading = uiState.work != null)
        val problem = (uiState.engine as? EngineState.Failed)?.leveler == true ||
            (uiState.method == LevelerMethod.SIMPLE && uiState.message != null)
        return when {
            !uiState.isEnabled -> FeatureState(stringResource(R.string.common_off), toggle = toggle)
            problem -> FeatureState(stringResource(R.string.common_problem_see_details), StatusTone.ERROR, toggle)
            else -> FeatureState(stringResource(R.string.common_on_2, uiState.method.title), StatusTone.ACTIVE, toggle)
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: LevelerViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()

        SettingsCard {
            AudioLabel(stringResource(R.string.common_method))
            // The method waiting for the warning to be confirmed.
            var asked by remember { mutableStateOf<LevelerMethod?>(null) }
            Column(modifier = Modifier.selectableGroup()) {
                LevelerMethod.entries.forEach { method ->
                    val isAvailable = !method.needsRoot || !uiState.isRootMissing
                    OptionRow(
                        title = method.title,
                        description = method.summary,
                        isSelected = uiState.method == method,
                        isEnabled = isAvailable && uiState.work == null,
                        tag = if (method.needsRoot) stringResource(R.string.common_system_effect) else null,
                        warning = if (isAvailable) null else stringResource(R.string.common_needs_root),
                        onClick = {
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
                isConcerned = (uiState.engine as? EngineState.Failed)?.leveler == true,
                isUsed = uiState.method.needsRoot,
                isEnabled = uiState.isEnabled,
                message = uiState.message.takeIf { !uiState.method.needsRoot },
                offHint = stringResource(R.string.leveler_switch_leveler_hear)
            )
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

        UnloadSystemEffect(uiState.isLoaded, uiState.work, "de-esser", viewModel::unload)

        HelpSection(help(uiState.method))
    }

    @Composable
    private fun Tuning(uiState: LevelerUiState, viewModel: LevelerViewModel) {
        when (uiState.method) {
            LevelerMethod.SIMPLE -> Column(modifier = Modifier.selectableGroup()) {
                LevelerAmount.entries.forEach { amount ->
                    OptionRow(
                        title = amount.title,
                        description = amount.summary,
                        isSelected = uiState.amount == amount,
                        onClick = { viewModel.setAmount(amount) }
                    )
                }
            }

            LevelerMethod.LOOK_AHEAD -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TuningSlider(
                    stringResource(R.string.leveler_evening_out), uiState.evening, 0, 100, "%",
                    stringResource(R.string.leveler_how_close_loud_quiet_songs), viewModel::setEvening
                )
                TuningSlider(
                    stringResource(R.string.leveler_loudness), -uiState.targetDb, -24, -8, " dB",
                    stringResource(R.string.leveler_how_loud_should_end_up), viewModel::setTarget
                )
                TuningSlider(
                    stringResource(R.string.leveler_largest_boost), uiState.maxBoostDb, 0, 15, " dB",
                    stringResource(R.string.leveler_most_quiet_passage_ever_turned), viewModel::setMaxBoost, prefix = "+"
                )
                TuningSlider(
                    stringResource(R.string.leveler_reaction_time), uiState.reactionSec, 1, 10, stringResource(R.string.leveler_s),
                    stringResource(R.string.leveler_longer_keeps_swings_within_song), viewModel::setReaction
                )
            }
        }
    }

    private fun help(method: LevelerMethod): String {
        val common = str(R.string.leveler_shapes_head_units_speakers_optical)
        return when (method) {
            LevelerMethod.SIMPLE ->
                str(R.string.leveler_car_cabin_has_high_changing) + common
            LevelerMethod.LOOK_AHEAD ->
                str(R.string.leveler_follows_loudness_over_last_moments) + common
        }
    }
}
