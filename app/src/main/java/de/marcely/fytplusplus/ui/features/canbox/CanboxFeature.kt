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

object CanboxFeature : Feature {
    override val id = "canbox_extras"
    override val title = "Canbox extras (Raise, Hyundai i30 PD)"
    override val description =
        "Sends the car what your original head unit sent and the canbox leaves out. Needs the patched canbox firmware."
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
        if (!rememberHasHeadUnit()) return FeatureState("Not supported", StatusTone.UNSUPPORTED, isSupported = false)
        if (count == 0) return FeatureState("Off")
        return when (status) {
            CanboxStatus.RUNNING -> FeatureState("$count of ${CanboxExtra.entries.size} on", StatusTone.ACTIVE)
            CanboxStatus.BUS_ASLEEP -> FeatureState("Waiting for the car")
            CanboxStatus.OFF, CanboxStatus.CONNECTING -> FeatureState("Connecting...")
            CanboxStatus.NO_HEAD_UNIT -> FeatureState("Head unit not reachable", StatusTone.WARNING)
            CanboxStatus.WRONG_PROFILE -> FeatureState("Wrong car profile", StatusTone.WARNING)
            CanboxStatus.NO_ANSWER -> FeatureState("Canbox doesn't answer", StatusTone.WARNING)
            CanboxStatus.OLD_FIRMWARE -> FeatureState("Canbox firmware outdated", StatusTone.WARNING)
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: CanboxViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val status by viewModel.status.collectAsStateWithLifecycle()
        val context = LocalContext.current

        NoticeCard(
            title = "Only for a Raise canbox in a Hyundai i30 PD",
            text = "With any other car or canbox, leave everything here off. It may do nothing or confuse the cluster."
        )
        val hasHeadUnit = rememberHasHeadUnit()
        if (!hasHeadUnit) HeadUnitNotice() else if (uiState.extras.isNotEmpty()) ConnectionStatus(status)

        FilledTonalButton(onClick = { context.open(Intent(context, CanboxTestActivity::class.java)) }) {
            Text("Connection check and tests")
        }

        if (uiState.extras.any { it.needsNotifications } && !uiState.hasNotificationAccess) {
            NoticeCard(
                title = "Allow notification access",
                text = "Titles and navigation need it. Only media and navigation apps are read."
            ) {
                NoticeAction("Allow") { context.open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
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
                            title = "Count the distance down when an update is late",
                            description = "Uses the car's speed when the navigation app takes longer than 1.5 seconds, for up " +
                                "to 3 seconds.",
                            isChecked = uiState.distanceCountdown,
                            isEnabled = hasHeadUnit,
                            onCheckedChange = viewModel::setDistanceCountdown,
                        )
                        CheckRow(
                            title = "Round the distance to the turn",
                            description = "Steps of 100 m above 1 km, 50 m above 300 m, else 10 m.",
                            isChecked = uiState.distanceRounding,
                            isEnabled = hasHeadUnit,
                            onCheckedChange = viewModel::setDistanceRounding,
                        )
                    }
                }
            }
        }

        SectionLabel("Car bus")
        SettingsCard {
            CheckRow(
                title = "Pause when the car goes to sleep",
                description = "Stops sending, so the canbox doesn't keep the car awake. Untick it if something misbehaves.",
                isChecked = uiState.pauseOnSleep,
                onCheckedChange = viewModel::setPauseOnSleep,
            )
        }

        HelpSection(
            "How to start" to
                "This has been tested only in an emulator, and only for a Raise canbox in a Hyundai i30 PD. Try one box " +
                "at a time, with the car parked.\n\n" +
                "It needs the patched canbox firmware and a Raise Hyundai/Kia profile of protocol 362, such as " +
                "Sorento 2018.",
            "What a box does" to
                "Each one sends one thing your original head unit put on the car's bus, in place of the canbox's own " +
                "version. Unticked, or a few seconds after FYT++ stops, the canbox behaves as before.",
            "Where the data comes from" to
                "• Titles: music, radio and video apps, and the head unit for music over Bluetooth.\n" +
                "• Navigation: Driveby Auto while Maps runs on its car screen, otherwise Google Maps' own screen and " +
                "the notification of Google Maps or OsmAnd. Waze shows too little to rely on.\n" +
                "• Speed cameras: Blitzer.de PRO on the head unit. Through Android Auto its warnings are only a picture.",
            "For other apps" to
                "• Speed limit: broadcast de.marcely.fytplusplus.CANBOX_SPEED_LIMIT, extra kmh or mph.\n" +
                "• Destination: broadcast de.marcely.fytplusplus.CANBOX_DESTINATION, extra text."
        )
    }

    /** Which language the cluster is told; unconfirmed values may show another language or none. */
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun LanguageChoice(language: String?, onChoose: (String?) -> Unit) {
        var isOpen by remember { mutableStateOf(false) }
        val chosen = CanboxFrames.LANGUAGES.firstOrNull { it.code == language }
        fun title(option: CanboxFrames.ClusterLanguage?) = when {
            option == null -> "System language"
            option.isConfirmed -> option.title
            else -> "${option.title} (unconfirmed)"
        }
        Column(Modifier.padding(start = 56.dp, end = 8.dp, bottom = 8.dp)) {
            ExposedDropdownMenuBox(expanded = isOpen, onExpandedChange = { isOpen = it }) {
                OutlinedTextField(
                    value = title(chosen),
                    onValueChange = {},
                    readOnly = true,
                    singleLine = true,
                    label = { Text("Cluster language") },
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
                    chosen == null -> "Languages the cluster isn't known to have are sent as English."
                    !chosen.isConfirmed -> "Unconfirmed: the cluster may show another language."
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
            SourceState.UNAVAILABLE -> "Not available"
            SourceState.NEEDS_ACCESS -> "Needs access"
            SourceState.READY -> "Ready"
            SourceState.WORKING -> "Working"
            SourceState.FAILED -> "Not working"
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
        if (size > 3) "$size IDs" else joinToString { "0x%03X".format(it) }

    /** The connection to the canbox, while something is ticked. */
    @Composable
    private fun ConnectionStatus(status: CanboxStatus) = when (status) {
        CanboxStatus.RUNNING -> StatusCard("Connected", "The canbox answers.", StatusTone.ACTIVE)
        CanboxStatus.BUS_ASLEEP -> StatusCard(
            "Waiting for the car", "The canbox is connected, but the car is asleep or about to be.",
            StatusTone.NEUTRAL, icon = Icons.Rounded.Pause
        )
        CanboxStatus.OFF, CanboxStatus.CONNECTING -> StatusCard(
            "Connecting", "One moment.", StatusTone.NEUTRAL, icon = Icons.Rounded.HourglassEmpty, isBusy = true
        )
        CanboxStatus.NO_HEAD_UNIT -> HeadUnitNotice()
        CanboxStatus.WRONG_PROFILE -> StatusCard(
            "Wrong car profile",
            "Pick a Raise Hyundai/Kia profile of protocol 362 in the head unit's settings, such as Sorento 2018.",
            StatusTone.WARNING
        )
        CanboxStatus.OLD_FIRMWARE -> StatusCard(
            "Canbox firmware outdated", "Flash the current file of the patched firmware.", StatusTone.WARNING
        )
        CanboxStatus.NO_ANSWER -> StatusCard(
            "The canbox doesn't answer", "It needs the patched firmware. Nothing else is sent until it answers.",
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
            Note("Navigation and speed cameras come from these. The first one that guides is used.")
            sources.forEach { (source, status) ->
                SourceRow(source, status)
                if (status.state == SourceState.NEEDS_ACCESS) {
                    TextButton(onClick = {
                        viewModel.allowWithShell(source) { granted ->
                            if (granted) return@allowWithShell
                            if (source == DrivebyNavigation) permission.launch(DrivebyNavigation.PERMISSION)
                            else source.accessIntent(context)?.let { context.open(it) }
                        }
                    }) { Text("Allow ${source.title}") }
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
                "Which sources the audio view may show. Apps appear here once they have played something.",
            )
            CheckRow(
                title = "Radio",
                description = "The head unit's own FM and AM radio.",
                isChecked = MediaSources.RADIO !in disabled,
                onCheckedChange = { onChange(MediaSources.RADIO, it) },
            )
            CheckRow(
                title = "Bluetooth audio",
                description = "Music from a phone over Bluetooth.",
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
        NoticeCard("Allow location for the heading", "Choose \"Allow all the time\".") {
            NoticeAction("Allow location") {
                launcher.launch(
                    arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
                )
            }
            TextButton(onClick = {
                context.open(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                )
            }) { Text("App settings") }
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
