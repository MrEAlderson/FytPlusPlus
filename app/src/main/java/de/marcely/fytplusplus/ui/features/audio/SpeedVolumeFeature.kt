package de.marcely.fytplusplus.ui.features.audio

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.ui.audio.SpeedCurve
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.FeatureToggle
import de.marcely.fytplusplus.ui.features.Privilege
import kotlin.math.roundToInt

object SpeedVolumeFeature : Feature {
    override val id = "speed_volume"
    override val title = "Speed-adaptive volume"
    override val description = "Turns the volume up as you drive faster, and back down as you slow."
    override val icon: ImageVector = Icons.Rounded.Speed
    override val category = FeatureCategory.AUDIO
    override val requires = Privilege.NONE

    @Composable
    override fun state(): FeatureState {
        val viewModel: SpeedVolumeViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val live by viewModel.live.collectAsStateWithLifecycle()
        val toggle = FeatureToggle(uiState.isEnabled, viewModel::setEnabled)
        return when {
            !uiState.isEnabled -> FeatureState("Off", toggle = toggle)
            live.isUnavailable -> FeatureState("Head unit not reachable", StatusTone.WARNING, toggle)
            else -> FeatureState(
                "On · up to +${uiState.curve.maxSteps} at ${uiState.curve.endKmh} km/h", StatusTone.ACTIVE, toggle
            )
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: SpeedVolumeViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val live by viewModel.live.collectAsStateWithLifecycle()
        val curve = uiState.curve

        if (uiState.isEnabled && live.isUnavailable) {
            Note("The head unit's service (com.syu.ms) could not be reached.", tone = StatusTone.WARNING)
        }

        SettingsCard {
            SpeedGraph(curve = curve, speedKmh = live.speedKmh, onChange = viewModel::setCurve)
            Note(
                "Drag the ends to set where it starts and how much it adds, and the middle to set how it rises. " +
                    "Now: ${curve.riseName()}."
            )
            if (uiState.isEnabled && !live.isUnavailable) {
                Note(
                    live.speedKmh?.let { "$it km/h · +${live.addedSteps} volume" }
                        ?: "Waiting for a speed from the head unit (GPS needs a moment outdoors)."
                )
            }
            if (curve != SpeedCurve()) {
                TextButton(onClick = { viewModel.setCurve(SpeedCurve()) }) { Text("Reset curve") }
            }
        }

        if (live.replacesStock) {
            Note(
                "The head unit's own speed compensation is switched off while this is on, so they don't add up. " +
                    "It comes back when you turn this off."
            )
        }

        HelpSection(
            "Road and wind noise grow with speed. This raises the head unit's real volume a step at a time, so it " +
                "works for every source: apps, radio and Bluetooth. Turn the knob whenever you like; the change is " +
                "kept and the speed only adds to it or takes its own steps back.\n\n" +
                "Nothing changes while muted. With loudness compensation on, the bass and treble lift follows the " +
                "volume you chose, not the steps added for speed."
        )
    }

    private fun SpeedCurve.riseName() = when {
        (bend * 100).roundToInt() < -20 -> "rises early"
        (bend * 100).roundToInt() > 20 -> "rises late"
        else -> "rises evenly"
    }
}
