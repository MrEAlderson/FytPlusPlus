package de.marcely.fytplusplus.ui.features.audio

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Extension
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
import de.marcely.fytplusplus.ui.components.HeadUnitNotice
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.InlineOptions
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.Notice
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.components.SwitchRow
import de.marcely.fytplusplus.ui.components.vectorSteps
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.FeatureToggle
import de.marcely.fytplusplus.ui.features.Privilege
import de.marcely.fytplusplus.ui.features.rememberHasHeadUnit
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
        val toggle = FeatureToggle(uiState.isEnabled, viewModel::setEnabled, isSupported = rememberHasHeadUnit())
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

        if (uiState.isEnabled && live.isUnavailable || !rememberHasHeadUnit()) HeadUnitNotice()

        SettingsCard {
            InlineOptions(
                title = "Speed source",
                options = SpeedMode.entries,
                selected = uiState.mode,
                onSelect = viewModel::setMode,
                name = SpeedMode::title
            )
            if (uiState.isEnabled && live.isCarIgnored) {
                Notice("Using GPS instead", "The speed your canbox reports doesn't match it.")
            }
            SwitchRow(
                title = "Enhanced smoothness",
                description = "Glides between the volume steps instead of jumping.",
                isChecked = uiState.isSmooth,
                onCheckedChange = viewModel::setSmooth
            )
            if (uiState.isEnabled && uiState.isSmooth) live.smooth?.let { SmoothNote(it) }
        }

        SettingsCard {
            SpeedGraph(curve = curve, speedKmh = live.speedKmh, onChange = viewModel::setCurve)
            Note(
                "Drag the ends to set where it starts and how much it adds. Drag the middle to change how it rises " +
                    "(now ${curve.riseName()})."
            )
            if (uiState.isEnabled && !live.isUnavailable) {
                Note(
                    live.speedKmh?.let { "$it km/h from ${live.source.label()} · +${formatSteps(live)} volume" }
                        ?: if (uiState.mode == SpeedMode.CAN) "No speed from your canbox yet. Nothing is added."
                        else "Waiting for a speed. GPS needs a moment outdoors."
                )
            }
            if (curve != SpeedCurve()) {
                TextButton(onClick = { viewModel.setCurve(SpeedCurve()) }) { Text("Reset curve") }
            }
        }

        if (live.replacesStock) {
            Note("The head unit's own speed compensation pauses while this is on, so they don't add up.")
        }

        HelpSection(
            "What it does" to
                "Road and wind noise grow with speed, so this raises the head unit's real volume step by step. It " +
                "works for every source: apps, radio and Bluetooth.\n\n" +
                "Turn the knob whenever you like. Your change is kept, and the speed only adds to it or takes its own " +
                "steps back. Nothing changes while muted.",
            "Speed source" to
                "The car's speed reacts faster than GPS and also works in tunnels, but not every canbox reports it. " +
                "\"Automatic\" uses it when it is there and matches GPS.",
            "Enhanced smoothness" to
                "Adds the volume inside the head unit's sound driver, in steps too small to hear. The volume number " +
                "then stays where you set it.\n\n" +
                "It needs the AK7739 sound chip and FYT++ active in the Vector (LSPosed) manager for com.syu.ms. " +
                "Without them, the volume changes in whole steps.",
            "With loudness compensation" to
                "The bass and treble lift follows the volume you chose, not the steps added for speed."
        )
    }

    @Composable
    private fun SmoothNote(state: SmoothState) = when (state) {
        SmoothState.CONNECTING -> Note("Connecting to the sound driver. Whole steps until then.")
        SmoothState.INACTIVE -> Notice(
            title = "Not active yet",
            text = "Until then the volume changes in whole steps.",
            icon = Icons.Rounded.Extension,
            steps = vectorSteps("com.syu.ms")
        )
        SmoothState.UNSUPPORTED -> Notice(
            title = "Not supported",
            text = "This firmware or sound chip can't do it. The volume changes in whole steps.",
            icon = Icons.Rounded.Block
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
