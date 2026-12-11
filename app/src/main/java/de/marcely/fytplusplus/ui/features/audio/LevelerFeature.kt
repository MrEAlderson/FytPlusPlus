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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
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

object LevelerFeature : Feature {
    override val id = "audio_leveler"
    override val title = "Adaptive leveler"
    override val description =
        "Evens out loud and quiet passages for the noisy cabin — quiet detail comes up, sudden peaks are held back."
    override val icon: ImageVector = Icons.Rounded.Compress
    override val category = FeatureCategory.AUDIO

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
            !uiState.isEnabled -> FeatureState("Off", toggle = toggle)
            problem -> FeatureState("Problem, see details", StatusTone.WARNING, toggle)
            else -> FeatureState("On · ${uiState.method.title}", StatusTone.ACTIVE, toggle)
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: LevelerViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()

        SettingsCard {
            AudioLabel("Method")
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
                        tag = if (method.needsRoot) "System effect" else null,
                        warning = if (isAvailable) null else "Requires root",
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
                offHint = "Switch the leveler on to hear it."
            )
        }

        SettingsCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) { AudioLabel("Fine tuning") }
                // Kept in place while hidden, so that the card does not jump when a setting changes.
                TextButton(
                    onClick = viewModel::reset,
                    enabled = !uiState.isDefault,
                    modifier = Modifier.alpha(if (uiState.isDefault) 0f else 1f)
                ) { Text("Reset") }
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
                    "Evening out", uiState.evening, 0, 100, "%",
                    "How close loud and quiet songs are brought together.", viewModel::setEvening
                )
                TuningSlider(
                    "Loudness", -uiState.targetDb, -24, -8, " dB",
                    "How loud it should end up. Closer to zero is louder.", viewModel::setTarget
                )
                TuningSlider(
                    "Largest boost", uiState.maxBoostDb, 0, 15, " dB",
                    "The most a quiet passage is ever turned up.", viewModel::setMaxBoost, prefix = "+"
                )
                TuningSlider(
                    "Reaction time", uiState.reactionSec, 1, 10, " s",
                    "Longer keeps the swings within a song.", viewModel::setReaction
                )
            }
        }
    }

    private fun help(method: LevelerMethod): String {
        val common = "\n\nIt shapes the head unit's speakers (and optical, except in full-bypass pass-through)."
        return when (method) {
            LevelerMethod.SIMPLE ->
                "A car cabin has a high, changing noise floor, so quiet passages disappear and loud ones jump " +
                    "out. This turns the loud parts down and lifts everything by a fixed amount, so the quiet " +
                    "ones come up. Short spikes in very dynamic recordings can still clip." + common
            LevelerMethod.LOOK_AHEAD ->
                "It follows the loudness over the last moments and moves the volume towards your target, " +
                    "judging it with the bass turned down so that a heavy beat doesn't pump it. A limiter sees " +
                    "peaks 5 ms early, so they don't clip. Silence is not turned up.\n\n" +
                    "It runs as an effect of FYT++'s own inside the head unit's audio service, shared with the " +
                    "de-esser. A reboot takes it out again and the app then loads it anew." + common
        }
    }
}
