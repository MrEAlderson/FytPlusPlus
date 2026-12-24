package de.marcely.fytplusplus.ui.features.audio

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.NoticeCard
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.FeatureToggle
import de.marcely.fytplusplus.ui.features.Privilege
import de.marcely.fytplusplus.util.str

object LoudnessFeature : Feature {
    override val id = "audio_loudness"
    override val title: String get() = str(R.string.loudness_loudness_compensation)
    override val description: String get() =
        str(R.string.loudness_keeps_bass_treble_full_at)
    override val icon: ImageVector = Icons.Rounded.Hearing
    override val category = FeatureCategory.SOUND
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
                FeatureState(stringResource(R.string.common_problem_see_details), StatusTone.ERROR, toggle)
            !uiState.isEnabled -> FeatureState(stringResource(R.string.common_off), toggle = toggle)
            else -> FeatureState(stringResource(R.string.loudness_on, uiState.strength), StatusTone.ACTIVE, toggle)
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: LoudnessViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()

        uiState.message?.let {
            NoticeCard(
                title = stringResource(R.string.common_couldnt_change_sound),
                text = stringResource(R.string.common_this_firmware_may_not_allow),
                tone = StatusTone.ERROR,
                detail = it
            )
        }

        SettingsCard {
            AudioLabel(stringResource(R.string.loudness_amount))
            StrengthSliderRow(stringResource(R.string.common_strength), uiState.strength, viewModel::setStrength)
            Note(strengthHint(uiState.strength))
        }

        SettingsCard {
            TuningSlider(
                stringResource(R.string.loudness_normal_volume), uiState.normalVolume, 10, 100, "%",
                stringResource(R.string.loudness_bass_treble_are_lifted_below) +
                    (uiState.volume?.let { stringResource(R.string.loudness_volume_now, it) } ?: ""),
                viewModel::setNormalVolume
            )
            Button(onClick = viewModel::useCurrentVolume, enabled = uiState.isEnabled && uiState.volume != null) {
                Text(stringResource(R.string.loudness_this_volume_sounds_full))
            }
        }

        HelpSection(
            stringResource(R.string.loudness_human_hearing_loses_bass_lesser)
        )
    }

    private fun strengthHint(value: Int): String = when {
        value == 0 -> str(R.string.loudness_off_no_compensation)
        value < 34 -> str(R.string.loudness_light_subtle_lift_at_low)
        value < 67 -> str(R.string.loudness_medium_noticeably_fuller_when_listening)
        else -> str(R.string.loudness_strong_maximum_low_volume_bass)
    }
}
