package de.marcely.fytplusplus.ui.features.audio

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.ui.audio.AudioProcessor
import de.marcely.fytplusplus.ui.audio.LevelerAmount
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.Note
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
        val toggle = FeatureToggle(uiState.isEnabled, viewModel::setEnabled)
        return when {
            uiState.isEnabled && uiState.message != null ->
                FeatureState("Couldn't attach, see details", StatusTone.WARNING, toggle)
            !uiState.isEnabled -> FeatureState("Off", toggle = toggle)
            else -> FeatureState("On · ${uiState.amount.title}", StatusTone.ACTIVE, toggle)
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: LevelerViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()

        uiState.message?.let {
            Note(
                "Couldn't attach the effect to the audio output: $it\n" +
                    "This build may not be allowed to add a global output effect on this firmware.",
                tone = StatusTone.WARNING
            )
        }

        SettingsCard {
            AudioLabel("Amount")
            Column(modifier = Modifier.selectableGroup()) {
                LevelerAmount.entries.forEach { amount ->
                    OptionRow(
                        title = amount.title,
                        description = amount.summary,
                        isSelected = uiState.amount == amount,
                        onClick = { viewModel.setAmount(amount) }
                    )
                }
            }
            if (uiState.isEnabled) HoldToCompare(AudioProcessor.LEVELER)
        }

        HelpSection(
            "A car cabin has a high, changing noise floor, so quiet passages disappear and loud ones jump out. " +
                "The leveler turns the loud parts down and lifts everything by a fixed amount, so the quiet ones " +
                "come up. It acts on the whole sound at once, so the tone stays as it is.\n\n" +
                "Short spikes in very dynamic recordings can still clip. It shapes the head unit's speakers (and " +
                "optical, except in full-bypass pass-through)."
        )
    }
}
