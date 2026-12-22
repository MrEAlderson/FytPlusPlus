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
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.SectionLabel
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.Privilege

object CanboxFeature : Feature {
    override val id = "canbox_extras"
    override val title = "Canbox extras (Raise, Hyundai i30 PD)"
    override val description =
        "Only for a Raise canbox in a Hyundai i30 PD: it was written for that car alone. Sends the car what " +
            "your OEM head unit sent and the canbox leaves out. Needs the patched canbox firmware."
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

        Note(
            "Any other canbox or car: leave everything here off. The frames are meant for that one car and may " +
                "do nothing or confuse the cluster.",
            tone = StatusTone.WARNING,
        )
        if (uiState.extras.isNotEmpty()) StatusNote(status)

        FilledTonalButton(onClick = { context.open(Intent(context, CanboxTestActivity::class.java)) }) {
            Text("Connection check and tests")
        }

        if (uiState.extras.any { it.needsNotifications } && !uiState.hasNotificationAccess) {
            SettingsCard {
                Note(
                    "Titles need the notification access, and so does navigation from the notification. Only " +
                        "media and navigation apps are read.",
                    tone = StatusTone.WARNING,
                )
                TextButton(onClick = { context.open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) {
                    Text("Allow notification access")
                }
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
            SettingsCard {
                CanboxExtra.entries.filter { it.group == group }.forEach { extra ->
                    CheckRow(
                        title = extra.title,
                        description = "${extra.description} (${extra.ids.summary()})",
                        isChecked = extra in uiState.extras,
                        onCheckedChange = { viewModel.setEnabled(extra, it) },
                    )
                    if (extra == CanboxExtra.LANGUAGE_VOLUME && extra in uiState.extras) {
                        LanguageChoice(uiState.language, viewModel::setLanguage)
                    }
                }
                if (group == CanboxExtra.Group.NAVIGATION) {
                    CheckRow(
                        title = "Count the distance down when an update is late",
                        description = "When the navigation app's next distance to the turn takes longer than 1.5 " +
                            "seconds, FYT++ counts it down with the car's speed, until 3 seconds after the last one.",
                        isChecked = uiState.distanceCountdown,
                        onCheckedChange = viewModel::setDistanceCountdown,
                    )
                    CheckRow(
                        title = "Round the distance to the turn",
                        description = "Changes the number less often: in steps of 100 m above 1 km, 50 m above " +
                            "300 m, else 10 m. In miles mode the cluster converts these steps.",
                        isChecked = uiState.distanceRounding,
                        onCheckedChange = viewModel::setDistanceRounding,
                    )
                }
            }
        }

        SectionLabel("Car bus")
        SettingsCard {
            CheckRow(
                title = "Pause when the car goes to sleep",
                description = "The cluster announces a few seconds before the bus falls silent. FYT++ then stops " +
                    "sending, so the canbox does not keep the bus awake, and sends everything again after waking. " +
                    "Untick it if you see no benefit or something misbehaves.",
                isChecked = uiState.pauseOnSleep,
                onCheckedChange = viewModel::setPauseOnSleep,
            )
        }

        HelpSection(
            "Built for one setup: a Raise canbox in a Hyundai i30 PD. Nothing here has been checked on any other " +
                "car or canbox brand.\n\n" +
                "Each box sends one thing your OEM head unit put on the car's bus. While it is ticked, the canbox stops " +
                "sending its own version of that frame; unticked, or a few seconds after FYT++ stops, the canbox " +
                "behaves as before.\n\n" +
                "This needs the patched canbox firmware and a Raise Hyundai/Kia profile of protocol 362, such as " +
                "Sorento 2018. It has been tested only in an emulator: try one box at a time, with the car parked.\n\n" +
                "Titles come from Android's media sessions (music, radio and video apps) and, for a phone's music over " +
                "Bluetooth, from the head unit. Navigation comes from the sources listed under Navigation: Driveby " +
                "Auto while Maps runs on its car screen, otherwise Google Maps' own screen and the navigation " +
                "notification (Google Maps, patched builds too, OsmAnd; Waze shows too little to rely on). Speed " +
                "cameras come from Blitzer.de PRO running on the head unit; through Android Auto its warnings are " +
                "only a picture.\n\n" +
                "Other apps can send a speed limit (broadcast de.marcely.fytplusplus.CANBOX_SPEED_LIMIT, extra kmh or " +
                "mph) and a destination (de.marcely.fytplusplus.CANBOX_DESTINATION, extra text)."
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
            SourceState.FAILED, SourceState.NEEDS_ACCESS -> StatusTone.WARNING
            SourceState.READY, SourceState.UNAVAILABLE -> StatusTone.NEUTRAL
        }
        val state = when (status.state) {
            SourceState.UNAVAILABLE -> "Not available"
            SourceState.NEEDS_ACCESS -> "Needs access"
            SourceState.READY -> "Ready"
            SourceState.WORKING -> "Working"
            SourceState.FAILED -> "Not working"
        }
        Text(source.title, style = androidx.compose.material3.MaterialTheme.typography.titleSmall)
        Note("$state: ${status.detail}", tone = tone)
        Text(source.provides, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
    }

    private fun List<Int>.summary() =
        if (size > 3) "$size IDs" else joinToString { "0x%03X".format(it) }

    @Composable
    private fun StatusNote(status: CanboxStatus) {
        val (text, tone) = when (status) {
            CanboxStatus.RUNNING -> "Connected to the canbox." to StatusTone.ACTIVE
            CanboxStatus.BUS_ASLEEP -> "Connected. The car's bus takes no frames right now, or the car just announced that it goes to sleep." to StatusTone.NEUTRAL
            CanboxStatus.OFF, CanboxStatus.CONNECTING -> "Connecting to the head unit..." to StatusTone.NEUTRAL
            CanboxStatus.NO_HEAD_UNIT -> "The head unit's service (com.syu.ms) could not be reached." to StatusTone.WARNING
            CanboxStatus.WRONG_PROFILE ->
                "The head unit's car profile doesn't work with this. Pick a Raise Hyundai/Kia profile of protocol 362, " +
                    "such as Sorento 2018." to StatusTone.WARNING
            CanboxStatus.OLD_FIRMWARE ->
                "The canbox runs another version of the patched firmware. Flash the current file." to StatusTone.WARNING
            CanboxStatus.NO_ANSWER ->
                "The canbox doesn't answer. It needs the patched firmware; nothing else is sent until it does." to
                    StatusTone.WARNING
        }
        Note(text, tone = tone)
    }

    /** Where navigation comes from: each source, what it tells and whether it works. */
    @Composable
    private fun SourcesCard(sources: List<Pair<NavigationSource, SourceStatus>>, viewModel: CanboxViewModel) {
        val context = LocalContext.current
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            viewModel.onPermissionsChanged()
        }
        SettingsCard {
            Note("Navigation and speed cameras come from these, the first that guides first. Each works on its own.")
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
                "Which sources the audio view may show. A source that is off is treated as not playing. Apps " +
                    "appear here once they have played with this page or the canbox running.",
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
        SettingsCard {
            Note(
                "The heading needs the location permission, set to \"Allow all the time\".",
                tone = StatusTone.WARNING,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { launcher.launch(
                        arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
                    ) }) {
                    Text("Allow location")
                }
                TextButton(onClick = {
                    context.open(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                    )
                }) { Text("App settings") }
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
