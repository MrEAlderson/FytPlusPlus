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
import de.marcely.fytplusplus.smoothvolume.SmoothState
import de.marcely.fytplusplus.ui.audio.SpeedCurve
import de.marcely.fytplusplus.ui.audio.SpeedMode
import de.marcely.fytplusplus.ui.audio.SpeedSource
import de.marcely.fytplusplus.ui.audio.SpeedVolumeState
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.InlineOptions
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.components.SwitchRow
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.FeatureToggle
import de.marcely.fytplusplus.ui.features.Privilege
import java.util.Locale
import kotlin.math.roundToInt

object SpeedVolumeFeature : Feature {
    override val id = "speed_volume"
    override val title = "Speed-adaptive volume"
    override val description = "Turns the volume up as you drive faster, and back down as you slow."
    override val icon: ImageVector = Icons.Rounded.Speed
    override val category = FeatureCategory.SOUND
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
            InlineOptions(
                title = "Speed source",
                options = SpeedMode.entries,
                selected = uiState.mode,
                onSelect = viewModel::setMode,
                name = SpeedMode::title
            )
            if (uiState.isEnabled && live.isCarIgnored) {
                Note("The speed your canbox reports doesn't fit GPS, so GPS is used.", tone = StatusTone.WARNING)
            }
            SwitchRow(
                title = "Enhanced smoothness",
                description = "Glides between the volume steps instead of jumping from one to the next.",
                isChecked = uiState.isSmooth,
                onCheckedChange = viewModel::setSmooth
            )
            if (uiState.isEnabled && uiState.isSmooth) live.smooth?.let { SmoothNote(it) }
        }

        SettingsCard {
            SpeedGraph(curve = curve, speedKmh = live.speedKmh, onChange = viewModel::setCurve)
            Note(
                "Drag the ends to set where it starts and how much it adds, and the middle to set how it rises. " +
                    "Now: ${curve.riseName()}."
            )
            if (uiState.isEnabled && !live.isUnavailable) {
                Note(
                    live.speedKmh?.let { "$it km/h from ${live.source.label()} · +${formatSteps(live)} volume" }
                        ?: if (uiState.mode == SpeedMode.CAN) "No speed from your canbox, so nothing is added."
                        else "Waiting for a speed from the head unit (GPS needs a moment outdoors)."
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
                "The car's speed reacts faster than GPS and also works in tunnels, but not every canbox reports it. " +
                "\"Automatic\" uses it when it is there and fits GPS.\n\n" +
                "Nothing changes while muted. With loudness compensation on, the bass and treble lift follows the " +
                "volume you chose, not the steps added for speed.\n\n" +
                "Enhanced smoothness adds the volume inside the head unit's sound driver, in steps too small to hear. The " +
                "volume number then stays where you set it. It needs the AK7739 sound chip and FYT++ active in the " +
                "Vector (LSPosed) module manager for com.syu.ms. Without them, the volume changes in whole steps."
        )
    }

    @Composable
    private fun SmoothNote(state: SmoothState) = when (state) {
        SmoothState.CONNECTING -> Note("Connecting to the sound driver. Whole steps until then.")
        SmoothState.INACTIVE -> Note(
            "Not active yet, so the volume changes in whole steps. Open the Vector (LSPosed) manager, enable FYT++ for " +
                "com.syu.ms and restart the head unit. The restart is also needed after an update of FYT++.",
            tone = StatusTone.WARNING
        )
        SmoothState.UNSUPPORTED -> Note(
            "Not supported by this firmware or sound chip, so the volume changes in whole steps.",
            tone = StatusTone.WARNING
        )
        SmoothState.WAITING -> Note("Ready. Starts the next time the volume changes.")
        SmoothState.ACTIVE -> Note("Active.", tone = StatusTone.ACTIVE)
    }

    private fun SpeedSource.label() = when (this) {
        SpeedSource.CAR -> "the car"
        SpeedSource.GPS -> "GPS"
    }

    /** "2" as whole steps, "2.4" when gliding. */
    private fun formatSteps(live: SpeedVolumeState): String =
        if (live.smooth != SmoothState.ACTIVE) "${live.addedSteps}"
        else String.format(Locale.getDefault(), "%.1f", live.addedSteps + live.smoothSteps)

    private fun SpeedCurve.riseName() = when {
        (bend * 100).roundToInt() < -20 -> "rises early"
        (bend * 100).roundToInt() > 20 -> "rises late"
        else -> "rises evenly"
    }
}
