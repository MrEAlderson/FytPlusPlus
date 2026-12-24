package de.marcely.fytplusplus.ui.features.canbox

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.canbus.tunnel.CanboxFrames
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.canbus.tunnel.CanboxExtra
import de.marcely.fytplusplus.canbus.tunnel.CanboxStatus
import de.marcely.fytplusplus.canbus.tunnel.DrivebyNavigation
import de.marcely.fytplusplus.canbus.tunnel.MediaSources
import de.marcely.fytplusplus.canbus.tunnel.NavigationSource
import de.marcely.fytplusplus.canbus.tunnel.SourceState
import de.marcely.fytplusplus.canbus.tunnel.SourceStatus
import de.marcely.fytplusplus.ui.components.CheckRow
import de.marcely.fytplusplus.ui.components.HeadUnitNotice
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.LocalSettingsUsable
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.NoticeAction
import de.marcely.fytplusplus.ui.components.NoticeCard
import de.marcely.fytplusplus.ui.components.SectionLabel
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.components.Tag
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.Privilege
import de.marcely.fytplusplus.ui.features.rememberHasHeadUnit
import de.marcely.fytplusplus.util.str

object CanboxFeature : Feature {
    override val id = "canbox_extras"
    override val title: String get() = str(R.string.canbox_canbox_extras_raise_hyundai_i30)
    override val description: String get() =
        str(R.string.canbox_sends_car_what_your_original)
    override val icon: ImageVector = Icons.Rounded.DirectionsCar
    override val category = FeatureCategory.DEVELOPER
    override val requires = Privilege.NONE
    override val isSubpage = true

    @Composable
    override fun KeepFresh() {
        val viewModel: CanboxViewModel = viewModel()
        LifecycleResumeEffect(Unit) {
            viewModel.refresh()
            onPauseOrDispose { }
        }
    }

    @Composable
    override fun state(): FeatureState {
        val viewModel: CanboxViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val status by viewModel.status.collectAsStateWithLifecycle()
        val count = uiState.extras.size
        if (!rememberHasHeadUnit()) return FeatureState(stringResource(R.string.common_not_supported), StatusTone.UNSUPPORTED, isSupported = false)
        if (count == 0) return FeatureState(stringResource(R.string.common_off))
        return when (status) {
            CanboxStatus.RUNNING -> FeatureState(stringResource(R.string.canbox_of_on, count, CanboxExtra.entries.size), StatusTone.ACTIVE)
            CanboxStatus.BUS_ASLEEP -> FeatureState(stringResource(R.string.common_waiting_car))
            CanboxStatus.OFF, CanboxStatus.CONNECTING -> FeatureState(stringResource(R.string.common_connecting))
            CanboxStatus.NO_HEAD_UNIT -> FeatureState(stringResource(R.string.common_head_unit_not_reachable), StatusTone.WARNING)
            CanboxStatus.WRONG_PROFILE -> FeatureState(stringResource(R.string.canbox_wrong_car_profile), StatusTone.WARNING)
            CanboxStatus.NO_ANSWER -> FeatureState(stringResource(R.string.canbox_canbox_doesnt_answer), StatusTone.WARNING)
            CanboxStatus.OLD_FIRMWARE -> FeatureState(stringResource(R.string.canbox_canbox_firmware_outdated), StatusTone.WARNING)
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: CanboxViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val status by viewModel.status.collectAsStateWithLifecycle()
        val context = LocalContext.current

        NoticeCard(
            title = stringResource(R.string.canbox_only_raise_canbox_hyundai_i30),
            text = stringResource(R.string.canbox_any_other_car_or_canbox)
        )
        val hasHeadUnit = rememberHasHeadUnit()
        if (!hasHeadUnit) HeadUnitNotice() else if (uiState.extras.isNotEmpty()) ConnectionStatus(status)

        FilledTonalButton(onClick = { context.open(Intent(context, CanboxTestActivity::class.java)) }) {
            Text(stringResource(R.string.canbox_connection_check_tests))
        }

        if (uiState.extras.any { it.needsNotifications } && !uiState.hasNotificationAccess) {
            NoticeCard(
                title = stringResource(R.string.common_allow_notification_access),
                text = stringResource(R.string.canbox_titles_navigation_need_only_media)
            ) {
                NoticeAction(stringResource(R.string.common_allow)) { context.open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            }
        }
        if (CanboxExtra.HEADING in uiState.extras && !uiState.hasLocation) {
            LocationCard(context, viewModel::onPermissionsChanged)
        }

        CanboxExtra.Group.entries.forEach { group ->
            SectionLabel(group.title)
            if (group == CanboxExtra.Group.NAVIGATION) SourcesCard(uiState.sources, viewModel)
            if (group == CanboxExtra.Group.AUDIO) {
                MediaSourcesCard(uiState.seenMedia, uiState.disabledMedia, viewModel::setMediaEnabled)
            }
            // What is ticked can always be unticked.
            val hasTicked = uiState.extras.any { it.group == group }
            CompositionLocalProvider(LocalSettingsUsable provides (hasHeadUnit || hasTicked)) {
                SettingsCard {
                    CanboxExtra.entries.filter { it.group == group }.forEach { extra ->
                        CheckRow(
                            title = extra.title,
                            description = "${extra.description} (${extra.ids.summary()})",
                            isChecked = extra in uiState.extras,
                            isEnabled = hasHeadUnit || extra in uiState.extras,
                            onCheckedChange = { viewModel.setEnabled(extra, it) },
                        )
                        if (extra == CanboxExtra.LANGUAGE_VOLUME && extra in uiState.extras) {
                            LanguageChoice(uiState.language, viewModel::setLanguage)
                        }
                    }
                    if (group == CanboxExtra.Group.NAVIGATION) {
                        CheckRow(
                            title = stringResource(R.string.canbox_count_distance_down_when_update),
                            description = stringResource(R.string.canbox_uses_cars_speed_when_navigation),
                            isChecked = uiState.distanceCountdown,
                            isEnabled = hasHeadUnit,
                            onCheckedChange = viewModel::setDistanceCountdown,
                        )
                        CheckRow(
                            title = stringResource(R.string.canbox_round_distance_turn),
                            description = stringResource(R.string.canbox_steps_100_m_above_1),
                            isChecked = uiState.distanceRounding,
                            isEnabled = hasHeadUnit,
                            onCheckedChange = viewModel::setDistanceRounding,
                        )
                    }
                }
            }
        }

        SectionLabel(stringResource(R.string.canbox_car_bus))
        SettingsCard {
            CheckRow(
                title = stringResource(R.string.canbox_pause_when_car_goes_sleep),
                description = stringResource(R.string.canbox_stops_sending_so_canbox_doesnt),
                isChecked = uiState.pauseOnSleep,
                onCheckedChange = viewModel::setPauseOnSleep,
            )
        }

        HelpSection(
            stringResource(R.string.canbox_how_start) to
                stringResource(R.string.canbox_this_has_been_tested_only),
            stringResource(R.string.canbox_what_box_does) to
                stringResource(R.string.canbox_each_one_sends_one_thing),
            stringResource(R.string.canbox_where_data_comes_from) to
                stringResource(R.string.canbox_titles_music_radio_video_apps),
            stringResource(R.string.canbox_other_apps) to
                stringResource(R.string.canbox_speed_limit_broadcast_de_marcely)
        )
    }

    /** Which language the cluster is told; unconfirmed values may show another language or none. */
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun LanguageChoice(language: String?, onChoose: (String?) -> Unit) {
        var isOpen by remember { mutableStateOf(false) }
        val chosen = CanboxFrames.LANGUAGES.firstOrNull { it.code == language }
        fun title(option: CanboxFrames.ClusterLanguage?) = when {
            option == null -> str(R.string.canbox_system_language)
            option.isConfirmed -> option.title
            else -> str(R.string.canbox_unconfirmed, option.title)
        }
        Column(Modifier.padding(start = 56.dp, end = 8.dp, bottom = 8.dp)) {
            ExposedDropdownMenuBox(expanded = isOpen, onExpandedChange = { isOpen = it }) {
                OutlinedTextField(
                    value = title(chosen),
                    onValueChange = {},
                    readOnly = true,
                    singleLine = true,
                    label = { Text(stringResource(R.string.canbox_cluster_language)) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = isOpen) },
                    modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
                )
                ExposedDropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
                    (listOf(null) + CanboxFrames.LANGUAGES).forEach { option ->
                        DropdownMenuItem(
                            text = { Text(title(option)) },
                            onClick = {
                                isOpen = false
                                onChoose(option?.code)
                            },
                            contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                        )
                    }
                }
            }
            Text(
                when {
                    chosen == null -> stringResource(R.string.canbox_languages_cluster_isnt_known_have)
                    !chosen.isConfirmed -> stringResource(R.string.canbox_unconfirmed_cluster_may_show_another)
                    else -> ""
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    @Composable
    internal fun SourceRow(source: NavigationSource, status: SourceStatus) {
        val tone = when (status.state) {
            SourceState.WORKING -> StatusTone.ACTIVE
            SourceState.FAILED -> StatusTone.ERROR
            SourceState.NEEDS_ACCESS -> StatusTone.WARNING
            SourceState.READY, SourceState.UNAVAILABLE -> StatusTone.NEUTRAL
        }
        val state = when (status.state) {
            SourceState.UNAVAILABLE -> stringResource(R.string.common_not_available)
            SourceState.NEEDS_ACCESS -> stringResource(R.string.common_needs_access)
            SourceState.READY -> stringResource(R.string.common_ready)
            SourceState.WORKING -> stringResource(R.string.common_working)
            SourceState.FAILED -> stringResource(R.string.common_not_working)
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(source.title, style = MaterialTheme.typography.titleSmall)
                Tag(state, tone)
            }
            Note(status.detail)
            Note(source.provides)
        }
    }

    private fun List<Int>.summary() =
        if (size > 3) str(R.string.canbox_ids, size) else joinToString { "0x%03X".format(it) }

    /** The connection to the canbox, while something is ticked. */
    @Composable
    private fun ConnectionStatus(status: CanboxStatus) = when (status) {
        CanboxStatus.RUNNING -> StatusCard(stringResource(R.string.common_connected), stringResource(R.string.canbox_canbox_answers), StatusTone.ACTIVE)
        CanboxStatus.BUS_ASLEEP -> StatusCard(
            stringResource(R.string.common_waiting_car), stringResource(R.string.canbox_canbox_connected_but_car_asleep),
            StatusTone.NEUTRAL, icon = Icons.Rounded.Pause
        )
        CanboxStatus.OFF, CanboxStatus.CONNECTING -> StatusCard(
            stringResource(R.string.common_connecting_2), stringResource(R.string.common_one_moment), StatusTone.NEUTRAL, icon = Icons.Rounded.HourglassEmpty, isBusy = true
        )
        CanboxStatus.NO_HEAD_UNIT -> HeadUnitNotice()
        CanboxStatus.WRONG_PROFILE -> StatusCard(
            stringResource(R.string.canbox_wrong_car_profile),
            stringResource(R.string.canbox_pick_raise_hyundai_kia_profile),
            StatusTone.WARNING
        )
        CanboxStatus.OLD_FIRMWARE -> StatusCard(
            stringResource(R.string.canbox_canbox_firmware_outdated), stringResource(R.string.canbox_flash_current_file_patched_firmware), StatusTone.WARNING
        )
        CanboxStatus.NO_ANSWER -> StatusCard(
            stringResource(R.string.canbox_canbox_doesnt_answer_2), stringResource(R.string.canbox_needs_patched_firmware_nothing_else),
            StatusTone.WARNING
        )
    }

    /** Where navigation comes from: each source, what it tells and whether it works. */
    @Composable
    private fun SourcesCard(sources: List<Pair<NavigationSource, SourceStatus>>, viewModel: CanboxViewModel) {
        val context = LocalContext.current
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            viewModel.onPermissionsChanged()
        }
        SettingsCard {
            Note(stringResource(R.string.canbox_navigation_speed_cameras_come_from))
            sources.forEach { (source, status) ->
                SourceRow(source, status)
                if (status.state == SourceState.NEEDS_ACCESS) {
                    TextButton(onClick = {
                        viewModel.allowWithShell(source) { granted ->
                            if (granted) return@allowWithShell
                            if (source == DrivebyNavigation) permission.launch(DrivebyNavigation.PERMISSION)
                            else source.accessIntent(context)?.let { context.open(it) }
                        }
                    }) { Text(stringResource(R.string.canbox_allow, source.title)) }
                }
            }
        }
    }

    /** Which audio sources the cluster is told about: the radio, Bluetooth audio and each media app seen playing. */
    @Composable
    private fun MediaSourcesCard(seen: Set<String>, disabled: Set<String>, onChange: (String, Boolean) -> Unit) {
        val context = LocalContext.current
        fun appName(packageName: String): String = try {
            val manager = context.packageManager
            manager.getApplicationLabel(manager.getApplicationInfo(packageName, 0)).toString()
        } catch (_: Exception) {
            packageName
        }
        SettingsCard {
            Note(
                stringResource(R.string.canbox_which_sources_audio_view_may),
            )
            CheckRow(
                title = stringResource(R.string.common_radio),
                description = stringResource(R.string.canbox_head_units_own_fm_am),
                isChecked = MediaSources.RADIO !in disabled,
                onCheckedChange = { onChange(MediaSources.RADIO, it) },
            )
            CheckRow(
                title = stringResource(R.string.canbox_bluetooth_audio),
                description = stringResource(R.string.canbox_music_from_phone_over_bluetooth),
                isChecked = MediaSources.BLUETOOTH !in disabled,
                onCheckedChange = { onChange(MediaSources.BLUETOOTH, it) },
            )
            (seen + disabled - setOf(MediaSources.RADIO, MediaSources.BLUETOOTH))
                .sortedBy { appName(it).lowercase() }
                .forEach { packageName ->
                    CheckRow(
                        title = appName(packageName),
                        description = packageName,
                        isChecked = packageName !in disabled,
                        onCheckedChange = { onChange(packageName, it) },
                    )
                }
        }
    }

    @Composable
    private fun LocationCard(context: Context, onChanged: () -> Unit) {
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onChanged() }
        NoticeCard(stringResource(R.string.canbox_allow_location_heading), stringResource(R.string.common_choose_allow_all_time)) {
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

    private fun Context.open(intent: Intent) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            // Some head units have no such settings page.
        }
    }
}
