package de.marcely.fytplusplus.ui.features.audio

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.ui.audio.AudioProcessor
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.FeatureToggle
import de.marcely.fytplusplus.ui.features.Privilege

object LoudnessFeature : Feature {
    override val id = "audio_loudness"
    override val title = "Loudness compensation"
    override val description =
        "Keeps bass and treble full at low volume and fades to flat as you turn up — your ears lose both when it's quiet."
    override val icon: ImageVector = Icons.Rounded.Hearing
    override val category = FeatureCategory.AUDIO
    override val requires = Privilege.NONE

    @Composable
    override fun KeepFresh() {
        val viewModel: LoudnessViewModel = viewModel()
        LifecycleResumeEffect(Unit) {
            viewModel.refresh()
            onPauseOrDispose { }
        }
    }

    @Composable
    override fun state(): FeatureState {
        val viewModel: LoudnessViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val toggle = FeatureToggle(uiState.isEnabled, viewModel::setEnabled)
        return when {
            uiState.isEnabled && uiState.message != null ->
                FeatureState("Couldn't attach, see details", StatusTone.WARNING, toggle)
            !uiState.isEnabled -> FeatureState("Off", toggle = toggle)
            else -> FeatureState("On · ${uiState.strength}%", StatusTone.ACTIVE, toggle)
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: LoudnessViewModel = viewModel()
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
            StrengthSliderRow("Strength", uiState.strength, viewModel::setStrength)
            Note(strengthHint(uiState.strength))
            if (uiState.isEnabled) HoldToCompare(AudioProcessor.LOUDNESS)
        }

        SettingsCard {
            AudioLabel("Normal volume")
            Note(
                "Turn the volume to where music sounds full to you, then press the button. Below it bass and " +
                    "treble are lifted, from there on nothing is changed.\n" +
                    "Normal: ${uiState.normalVolume}%" +
                    (uiState.volume?.let { " · now: $it%" } ?: "")
            )
            Button(onClick = viewModel::useCurrentVolume, enabled = uiState.isEnabled && uiState.volume != null) {
                Text("This volume sounds full")
            }
        }

        HelpSection(
            "Human hearing loses bass and (to a lesser degree) treble as things get quieter. This lifts both, " +
                "more the further the volume is below your normal one. So that the lift can't distort, it is made " +
                "by turning everything else down, so the overall level drops a little while it is active.\n\n" +
                "It follows the volume the physical knob sets, read from the head unit's amplifier, or Android's " +
                "media volume if that isn't available."
        )
    }

    private fun strengthHint(value: Int): String = when {
        value == 0 -> "Off — no compensation."
        value < 34 -> "Light — a subtle lift at low volume."
        value < 67 -> "Medium — noticeably fuller when listening quietly."
        else -> "Strong — maximum low-volume bass/treble lift."
    }
}
