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
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.R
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
import de.marcely.fytplusplus.util.str
import java.util.Locale
import kotlin.math.roundToInt

object SpeedVolumeFeature : Feature {
    override val id = "speed_volume"
    override val title: String get() = str(R.string.speed_volume_speed_adaptive_volume)
    override val description: String get() = str(R.string.speed_volume_turns_volume_up_as_you)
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
            !uiState.isEnabled -> FeatureState(stringResource(R.string.common_off), toggle = toggle)
            live.isUnavailable -> FeatureState(stringResource(R.string.common_head_unit_not_reachable), StatusTone.WARNING, toggle)
            else -> FeatureState(
                stringResource(R.string.speed_volume_up_plus_at_km_h, uiState.curve.maxSteps, uiState.curve.endKmh), StatusTone.ACTIVE, toggle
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
                title = stringResource(R.string.speed_volume_speed_source),
                options = SpeedMode.entries,
                selected = uiState.mode,
                onSelect = viewModel::setMode,
                name = SpeedMode::title
            )
            if (uiState.isEnabled && live.isCarIgnored) {
                Notice(stringResource(R.string.speed_volume_using_gps_instead), stringResource(R.string.speed_volume_speed_your_canbox_reports_doesnt))
            }
            SwitchRow(
                title = stringResource(R.string.speed_volume_enhanced_smoothness),
                description = stringResource(R.string.speed_volume_glides_between_volume_steps_instead),
                isChecked = uiState.isSmooth,
                onCheckedChange = viewModel::setSmooth
            )
            if (uiState.isEnabled && uiState.isSmooth) live.smooth?.let { SmoothNote(it) }
        }

        SettingsCard {
            SpeedGraph(curve = curve, speedKmh = live.speedKmh, onChange = viewModel::setCurve)
            Note(
                stringResource(R.string.speed_volume_drag_ends_set_where_starts, curve.riseName())
            )
            if (uiState.isEnabled && !live.isUnavailable) {
                Note(
                    live.speedKmh?.let { stringResource(R.string.speed_volume_km_h_from_plus_volume, it, live.source.label(), formatSteps(live)) }
                        ?: if (uiState.mode == SpeedMode.CAN) stringResource(R.string.speed_volume_no_speed_from_your_canbox)
                        else stringResource(R.string.speed_volume_waiting_speed_gps_needs_moment)
                )
            }
            if (curve != SpeedCurve()) {
                TextButton(onClick = { viewModel.setCurve(SpeedCurve()) }) { Text(stringResource(R.string.speed_volume_reset_curve)) }
            }
        }

        if (live.replacesStock) {
            Note(stringResource(R.string.speed_volume_head_units_own_speed_compensation))
        }

        HelpSection(
            stringResource(R.string.common_what_does) to
                stringResource(R.string.speed_volume_road_wind_noise_grow_speed),
            stringResource(R.string.speed_volume_speed_source) to
                stringResource(R.string.speed_volume_cars_speed_reacts_faster_than),
            stringResource(R.string.speed_volume_enhanced_smoothness) to
                stringResource(R.string.speed_volume_adds_volume_inside_head_units),
            stringResource(R.string.speed_volume_loudness_compensation) to
                stringResource(R.string.speed_volume_bass_treble_lift_follows_volume)
        )
    }

    @Composable
    private fun SmoothNote(state: SmoothState) = when (state) {
        SmoothState.CONNECTING -> Note(stringResource(R.string.speed_volume_connecting_sound_driver_whole_steps))
        SmoothState.INACTIVE -> Notice(
            title = stringResource(R.string.common_not_active_yet),
            text = stringResource(R.string.speed_volume_until_then_volume_changes_whole),
            icon = Icons.Rounded.Extension,
            steps = vectorSteps("com.syu.ms")
        )
        SmoothState.UNSUPPORTED -> Notice(
            title = stringResource(R.string.common_not_supported),
            text = stringResource(R.string.speed_volume_this_firmware_or_sound_chip),
            icon = Icons.Rounded.Block
        )
        SmoothState.WAITING -> Note(stringResource(R.string.speed_volume_ready_starts_next_time_volume))
        SmoothState.ACTIVE -> Note(stringResource(R.string.speed_volume_active), tone = StatusTone.ACTIVE)
    }

    private fun SpeedSource.label() = when (this) {
        SpeedSource.CAR -> str(R.string.speed_volume_car)
        SpeedSource.GPS -> "GPS"
    }

    /** "2" as whole steps, "2.4" when gliding. */
    private fun formatSteps(live: SpeedVolumeState): String =
        if (live.smooth != SmoothState.ACTIVE) "${live.addedSteps}"
        else String.format(Locale.getDefault(), "%.1f", live.addedSteps + live.smoothSteps)

    private fun SpeedCurve.riseName() = when {
        (bend * 100).roundToInt() < -20 -> str(R.string.speed_volume_rises_early)
        (bend * 100).roundToInt() > 20 -> str(R.string.speed_volume_rises_late)
        else -> str(R.string.speed_volume_rises_evenly)
    }
}
