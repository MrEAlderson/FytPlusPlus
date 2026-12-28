package de.marcely.fytplusplus.ui.features.speedfusion

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.speedfusion.CanSpeed
import de.marcely.fytplusplus.speedfusion.Calibration
import de.marcely.fytplusplus.speedfusion.Errors
import de.marcely.fytplusplus.speedfusion.FusionController
import de.marcely.fytplusplus.speedfusion.GnssFusion
import de.marcely.fytplusplus.speedfusion.ModuleState
import de.marcely.fytplusplus.speedfusion.SpeedFusionStatus
import de.marcely.fytplusplus.ui.components.HeadUnitNotice
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.Notice
import de.marcely.fytplusplus.ui.components.NoticeAction
import de.marcely.fytplusplus.ui.components.NoticeCard
import de.marcely.fytplusplus.ui.components.SectionLabel
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.components.SwitchRow
import de.marcely.fytplusplus.ui.components.color
import de.marcely.fytplusplus.ui.components.vectorSteps
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.FeatureToggle
import de.marcely.fytplusplus.ui.features.Privilege
import de.marcely.fytplusplus.ui.features.rememberHasHeadUnit
import de.marcely.fytplusplus.util.str
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

object SpeedFusionFeature : Feature {
    override val id = "speed_fusion"
    override val title: String get() = str(R.string.speed_fusion_tunnel_positioning)
    override val description: String get() =
        str(R.string.speed_fusion_keeps_your_position_moving_every)
    override val icon: ImageVector = Icons.Rounded.Speed
    override val category = FeatureCategory.SYSTEM
    override val requires = Privilege.NONE

    @Composable
    override fun KeepFresh() {
        val viewModel: SpeedFusionViewModel = viewModel()
        LifecycleResumeEffect(Unit) {
            viewModel.refresh()
            onPauseOrDispose { }
        }
    }

    @Composable
    override fun state(): FeatureState {
        val viewModel: SpeedFusionViewModel = viewModel()
        val isEnabled by viewModel.isEnabled.collectAsStateWithLifecycle()
        val status by viewModel.status.collectAsStateWithLifecycle()
        val toggle = FeatureToggle(isEnabled, viewModel::setEnabled, isSupported = rememberHasHeadUnit())
        if (!isEnabled) return FeatureState(stringResource(R.string.common_off), toggle = toggle)
        val (text, tone) = summary(status)
        return FeatureState(text, tone, toggle)
    }

    private fun summary(status: SpeedFusionStatus): Pair<String, StatusTone> = when {
        !status.headUnitReachable -> str(R.string.common_head_unit_not_reachable) to StatusTone.WARNING
        status.needsSetup -> str(R.string.speed_fusion_needs_setup) to StatusTone.WARNING
        status.support == CanSpeed.Support.UNSUPPORTED -> str(R.string.speed_fusion_canbox_has_no_speed) to StatusTone.WARNING
        status.support != CanSpeed.Support.SUPPORTED -> str(R.string.speed_fusion_waiting_speed) to StatusTone.NEUTRAL
        status.data.calibration.quality == Calibration.Quality.POOR -> str(R.string.speed_fusion_canbox_speed_inaccurate) to StatusTone.WARNING
        status.phase != FusionController.Phase.GPS || status.moduleMode == GnssFusion.Mode.ESTIMATE ->
            str(R.string.speed_fusion_bridging_gps_gap) to StatusTone.ACTIVE
        status.moduleMode == GnssFusion.Mode.BLEND -> str(R.string.speed_fusion_blending_into_gps) to StatusTone.ACTIVE
        status.advanced && status.moduleState == ModuleState.CHECKING -> str(R.string.common_checking) to StatusTone.NEUTRAL
        status.advanced && status.moduleState == ModuleState.MISSING -> str(R.string.speed_fusion_basic_mode_vector_module_off) to StatusTone.WARNING
        else -> str(R.string.common_ready) to StatusTone.ACTIVE
    }

    /** The module needs no mock location app; the basic mode does. */
    private val SpeedFusionStatus.needsSetup
        get() = !hasLocationAccess || (!canReplaceLocation && (!advanced || moduleState == ModuleState.MISSING))

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: SpeedFusionViewModel = viewModel()
        val status by viewModel.status.collectAsStateWithLifecycle()
        val context = LocalContext.current

        // Speed and GPS are read while the page is in front, switched on or not.
        LifecycleResumeEffect(Unit) {
            viewModel.setPageOpen(true)
            onPauseOrDispose { viewModel.setPageOpen(false) }
        }

        SupportCard(status)
        if (status.needsSetup) SetupCard(context, status, viewModel)

        ModeCard(status, viewModel)

        SettingsCard {
            Notice(
                title = stringResource(R.string.speed_fusion_check_speed_first),
                text = stringResource(R.string.speed_fusion_compare_dial_gps_mark_your),
                tone = StatusTone.NEUTRAL
            )
            Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Speedometer(status.canboxKmh, status.gpsKmh)
            }
            Accuracy(status.data.calibration)
        }

        SectionLabel(stringResource(R.string.speed_fusion_how_much_helps))
        SettingsCard {
            Result(
                title = stringResource(R.string.speed_fusion_real_gps_gaps),
                errors = status.data.gaps,
                empty = stringResource(R.string.speed_fusion_none_bridged_yet_switch_this),
            )
            Result(
                title = stringResource(R.string.speed_fusion_test_runs_30_each_while),
                errors = status.data.practice,
                empty = stringResource(R.string.speed_fusion_keep_this_page_open_while),
            )
            if (status.data.gaps.count + status.data.practice.count > 0) {
                TextButton(onClick = viewModel::clearStatistics) { Text(stringResource(R.string.speed_fusion_reset_statistics)) }
            }
        }

        val handover = seconds(status.handoverMs)
        HelpSection(
            stringResource(R.string.speed_fusion_basic_mode) to
                stringResource(R.string.speed_fusion_while_gps_works_nothing_touched, handover),
            stringResource(R.string.speed_fusion_advanced_mode) to
                stringResource(R.string.speed_fusion_fyt_plus_plus_works_inside),
            stringResource(R.string.speed_fusion_turns) to
                stringResource(R.string.speed_fusion_they_are_followed_only_once, if (status.followsTurns) stringResource(R.string.speed_fusion_has) else stringResource(R.string.speed_fusion_not_yet)),
            stringResource(R.string.speed_fusion_good_know) to
                stringResource(R.string.speed_fusion_works_every_canbox_whose_profile)
        )
    }

    @Composable
    private fun ModeCard(status: SpeedFusionStatus, viewModel: SpeedFusionViewModel) {
        val advanced by viewModel.isAdvanced.collectAsStateWithLifecycle()
        val handoverMs by viewModel.handoverMs.collectAsStateWithLifecycle()
        SettingsCard {
            SwitchRow(
                title = stringResource(R.string.speed_fusion_advanced_mode),
                description = stringResource(R.string.speed_fusion_blends_speed_into_androids_own),
                isChecked = advanced,
                onCheckedChange = viewModel::setAdvanced,
            )
            if (advanced) {
                when (status.moduleState) {
                    ModuleState.ACTIVE -> Notice(
                        title = stringResource(R.string.common_active),
                        text = when (status.moduleMode) {
                            GnssFusion.Mode.ESTIMATE -> stringResource(R.string.speed_fusion_bridging_gps_gap_2)
                            GnssFusion.Mode.BLEND -> stringResource(R.string.speed_fusion_steadying_gps_cars_speed)
                            else -> stringResource(R.string.speed_fusion_gps_passes_unchanged_until_you)
                        },
                        tone = StatusTone.ACTIVE
                    )
                    ModuleState.CHECKING -> Notice(
                        title = stringResource(R.string.common_checking),
                        text = null,
                        tone = StatusTone.NEUTRAL,
                        icon = Icons.Rounded.HourglassEmpty
                    )
                    ModuleState.MISSING -> Notice(
                        title = stringResource(R.string.common_not_active_yet),
                        text = stringResource(R.string.speed_fusion_until_then_basic_mode_used),
                        icon = Icons.Rounded.Extension,
                        steps = vectorSteps()
                    )
                }
            } else {
                Text(stringResource(R.string.speed_fusion_time_find_gps_again, seconds(handoverMs.toLong())), style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = handoverMs / 1000f,
                    onValueChange = { viewModel.setHandoverMs((it * 2).roundToInt() * 500) },
                    valueRange = FusionController.HANDOVER_RANGE_MS.first / 1000f..FusionController.HANDOVER_RANGE_MS.last / 1000f,
                    steps = ((FusionController.HANDOVER_RANGE_MS.last - FusionController.HANDOVER_RANGE_MS.first) / 500 - 1).toInt(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Note(
                    stringResource(R.string.speed_fusion_raise_if_your_position_lags)
                )
            }
        }
    }

    private fun seconds(ms: Long) =
        if (ms % 1000 == 0L) str(R.string.common_seconds, ms / 1000) else String.format(Locale.US, str(R.string.speed_fusion_1f_seconds), ms / 1000.0)

    @Composable
    private fun Accuracy(calibration: Calibration) {
        val off = String.format(Locale.US, "%.1f", calibration.error)
        val percent = ((calibration.factor - 1) * 100).roundToInt()
        val scale = when {
            percent == 0 -> stringResource(R.string.speed_fusion_no_correction_needed)
            else -> stringResource(R.string.speed_fusion_corrected_by, if (percent > 0) "+" else "−", abs(percent))
        }
        when (calibration.quality) {
            Calibration.Quality.LEARNING -> Notice(
                stringResource(R.string.speed_fusion_still_comparing_gps), stringResource(R.string.speed_fusion_drive_faster_than_30_km),
                tone = StatusTone.NEUTRAL, icon = Icons.Rounded.HourglassEmpty
            )
            Calibration.Quality.GOOD ->
                Notice(stringResource(R.string.speed_fusion_accurate), stringResource(R.string.speed_fusion_within_km_h_gps, off, scale), tone = StatusTone.ACTIVE)
            Calibration.Quality.POOR ->
                Notice(stringResource(R.string.speed_fusion_too_inaccurate), stringResource(R.string.speed_fusion_km_h_off_gps_even, off))
        }
    }

    @Composable
    private fun Result(title: String, errors: Errors, empty: String) {
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall)
            val improvement = errors.improvement
            if (errors.count == 0 || improvement == null) {
                Note(empty)
                return@Column
            }
            val better = improvement >= 0
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${abs(improvement)} % ${if (better) "better" else "worse"}",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = (if (better) StatusTone.ACTIVE else StatusTone.WARNING).color(),
                )
            }
            Note(
                stringResource(R.string.speed_fusion_average_off_without, errors.count, meters(errors.distance / errors.count), meters(errors.averageWith), meters(errors.averageWithout))
            )
        }
    }

    private fun meters(value: Double) =
        if (value >= 1000) String.format(Locale.US, str(R.string.speed_fusion_1f_km), value / 1000) else str(R.string.common_m_2, value.roundToInt())

    /** Whether the canbox delivers what all of this needs. */
    @Composable
    private fun SupportCard(status: SpeedFusionStatus) {
        val profile = status.canbusId?.let { stringResource(R.string.speed_fusion_id, it) }.orEmpty()
        when {
            !status.headUnitReachable -> HeadUnitNotice()
            status.support == CanSpeed.Support.UNKNOWN -> StatusCard(
                title = stringResource(R.string.speed_fusion_waiting_head_unit),
                text = stringResource(R.string.speed_fusion_hasnt_reported_canbox_profile_yet),
                tone = StatusTone.NEUTRAL,
                icon = Icons.Rounded.HourglassEmpty,
                isBusy = true
            )
            status.support == CanSpeed.Support.UNSUPPORTED -> StatusCard(
                title = stringResource(R.string.speed_fusion_no_speed_from_your_canbox),
                text = stringResource(R.string.speed_fusion_gps_saw_you_driving_but),
                tone = StatusTone.WARNING,
                icon = Icons.Rounded.Block
            ) { if (profile.isNotEmpty()) Note(stringResource(R.string.speed_fusion_canbox_profile, profile)) }
            status.support == CanSpeed.Support.WAITING -> StatusCard(
                title = stringResource(R.string.speed_fusion_drive_off_check),
                text = stringResource(R.string.speed_fusion_this_becomes_active_once_your, profile),
                tone = StatusTone.NEUTRAL,
                icon = Icons.Rounded.Speed
            )
            else -> StatusCard(
                title = stringResource(R.string.speed_fusion_your_canbox_reports_speed),
                text = stringResource(R.string.speed_fusion_tunnel_positioning_can_use, profile),
                tone = StatusTone.ACTIVE
            )
        }
    }

    @Composable
    private fun SetupCard(context: Context, status: SpeedFusionStatus, viewModel: SpeedFusionViewModel) {
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            viewModel.refresh()
        }
        val hasShell by SUExecutor.isAccessActive.collectAsStateWithLifecycle()

        if (hasShell) {
            NoticeCard(stringResource(R.string.speed_fusion_setup_needed), stringResource(R.string.speed_fusion_fyt_plus_plus_can_allow)) {
                NoticeAction(stringResource(R.string.speed_fusion_set_up_me), viewModel::setUp)
            }
            return
        }
        SettingsCard {
            if (!status.hasLocationAccess) {
                Notice(stringResource(R.string.common_allow_location), stringResource(R.string.common_choose_allow_all_time)) {
                    NoticeAction(stringResource(R.string.common_allow_location)) {
                        launcher.launch(
                            arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
                        )
                    }
                    TextButton(onClick = {
                        context.open(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                        )
                    }) { Text(stringResource(R.string.common_app_settings)) }
                }
            }
            if (!status.canReplaceLocation) {
                Notice(stringResource(R.string.speed_fusion_choose_mock_location_app), stringResource(R.string.speed_fusion_pick_fyt_plus_plus_developer)) {
                    NoticeAction(stringResource(R.string.speed_fusion_developer_options)) {
                        context.open(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                    }
                }
            }
        }
    }

    private fun Context.open(intent: Intent) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            // Some head units have no such settings page.
        }
    }
}
