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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.speedfusion.CanSpeed
import de.marcely.fytplusplus.speedfusion.Calibration
import de.marcely.fytplusplus.speedfusion.Errors
import de.marcely.fytplusplus.speedfusion.FusionController
import de.marcely.fytplusplus.speedfusion.GnssFusion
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
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

object SpeedFusionFeature : Feature {
    override val id = "speed_fusion"
    override val title = "Tunnel positioning"
    override val description =
        "Keeps your position moving in every navigation app when GPS is lost, using the car's speed."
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
        if (!isEnabled) return FeatureState("Off", toggle = toggle)
        val (text, tone) = summary(status)
        return FeatureState(text, tone, toggle)
    }

    private fun summary(status: SpeedFusionStatus): Pair<String, StatusTone> = when {
        !status.headUnitReachable -> "Head unit not reachable" to StatusTone.WARNING
        status.needsSetup -> "Needs setup" to StatusTone.WARNING
        status.support == CanSpeed.Support.UNSUPPORTED -> "Canbox has no speed" to StatusTone.WARNING
        status.support != CanSpeed.Support.SUPPORTED -> "Waiting for speed" to StatusTone.NEUTRAL
        status.data.calibration.quality == Calibration.Quality.POOR -> "Canbox speed inaccurate" to StatusTone.WARNING
        status.phase != FusionController.Phase.GPS || status.moduleMode == GnssFusion.Mode.ESTIMATE ->
            "Bridging a GPS gap" to StatusTone.ACTIVE
        status.moduleMode == GnssFusion.Mode.BLEND -> "Blending into GPS" to StatusTone.ACTIVE
        status.advanced && !status.moduleActive -> "Basic mode (Vector module off)" to StatusTone.WARNING
        else -> "Ready" to StatusTone.ACTIVE
    }

    /** The module needs no mock location app; the basic mode does. */
    private val SpeedFusionStatus.needsSetup
        get() = !hasLocationAccess || (!canReplaceLocation && !(advanced && moduleActive))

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
                title = "Check the speed first",
                text = "Compare the dial with the GPS mark and your speedometer. A wrong speed makes the position worse.",
                tone = StatusTone.NEUTRAL
            )
            Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Speedometer(status.canboxKmh, status.gpsKmh)
            }
            Accuracy(status.data.calibration)
        }

        SectionLabel("How much it helps")
        SettingsCard {
            Result(
                title = "Real GPS gaps",
                errors = status.data.gaps,
                empty = "None bridged yet. Switch this on and drive through a tunnel.",
            )
            Result(
                title = "Test runs (30 s each, while GPS works)",
                errors = status.data.practice,
                empty = "Keep this page open while driving; nothing changes for other apps.",
            )
            if (status.data.gaps.count + status.data.practice.count > 0) {
                TextButton(onClick = viewModel::clearStatistics) { Text("Reset statistics") }
            }
        }

        val handover = seconds(status.handoverMs)
        HelpSection(
            "Basic mode" to
                "While GPS works, nothing is touched. When it goes silent while you drive, FYT++ moves your last " +
                "position on with the car's speed and hands that to all apps.\n\n" +
                "Meanwhile it can't hear the GPS receiver. So it steps aside for $handover, first after 15 seconds " +
                "and then every 20, to see whether GPS is back. The position pauses during these checks.\n\n" +
                "Apps may notice that this is a \"mock location\"; a few refuse those.",
            "Advanced mode" to
                "FYT++ works inside Android's location service, through a Vector module, and GPS keeps running. A gap " +
                "ends the moment GPS is back, short gaps under bridges are bridged too, and GPS is steadied with the " +
                "car's speed.\n\n" +
                "Apps see ordinary GPS. Should FYT++ stop, GPS goes on unchanged within 3 seconds.",
            "Turns" to
                "They are followed only once the head unit's gyroscope has proven to agree with GPS" +
                (if (status.followsTurns) " (it has)" else " (not yet)") +
                ". Until then a gap is assumed to go straight on. Bridging stops after 5 minutes.",
            "Good to know" to
                "• Works with every canbox whose profile reports the car's speed; many do.\n" +
                "• Navigation apps with their own tunnel estimate may gain little.\n" +
                "• \"Without\" in the statistics is the last GPS position before the gap, where the map would have stayed."
        )
    }

    @Composable
    private fun ModeCard(status: SpeedFusionStatus, viewModel: SpeedFusionViewModel) {
        val advanced by viewModel.isAdvanced.collectAsStateWithLifecycle()
        val handoverMs by viewModel.handoverMs.collectAsStateWithLifecycle()
        SettingsCard {
            SwitchRow(
                title = "Advanced mode",
                description = "Blends the speed into Android's own GPS. Needs root and the Vector module.",
                isChecked = advanced,
                onCheckedChange = viewModel::setAdvanced,
            )
            if (advanced) {
                if (status.moduleActive) {
                    Notice(
                        title = "Active",
                        text = when (status.moduleMode) {
                            GnssFusion.Mode.ESTIMATE -> "Bridging a GPS gap."
                            GnssFusion.Mode.BLEND -> "Steadying GPS with the car's speed."
                            else -> "GPS passes unchanged until you drive and the gyroscope agrees with it."
                        },
                        tone = StatusTone.ACTIVE
                    )
                } else {
                    Notice(
                        title = "Not active yet",
                        text = "Until then the basic mode is used.",
                        icon = Icons.Rounded.Extension,
                        steps = vectorSteps()
                    )
                }
            } else {
                Text("Time to find GPS again: ${seconds(handoverMs.toLong())}", style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = handoverMs / 1000f,
                    onValueChange = { viewModel.setHandoverMs((it * 2).roundToInt() * 500) },
                    valueRange = FusionController.HANDOVER_RANGE_MS.first / 1000f..FusionController.HANDOVER_RANGE_MS.last / 1000f,
                    steps = ((FusionController.HANDOVER_RANGE_MS.last - FusionController.HANDOVER_RANGE_MS.first) / 500 - 1).toInt(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Note(
                    "Raise it if your position lags after leaving a tunnel. Lower it if the position pauses too " +
                        "long inside."
                )
            }
        }
    }

    private fun seconds(ms: Long) =
        if (ms % 1000 == 0L) "${ms / 1000} seconds" else String.format(Locale.US, "%.1f seconds", ms / 1000.0)

    @Composable
    private fun Accuracy(calibration: Calibration) {
        val off = String.format(Locale.US, "%.1f", calibration.error)
        val percent = ((calibration.factor - 1) * 100).roundToInt()
        val scale = when {
            percent == 0 -> "no correction needed"
            else -> "corrected by ${if (percent > 0) "+" else "−"}${abs(percent)} %"
        }
        when (calibration.quality) {
            Calibration.Quality.LEARNING -> Notice(
                "Still comparing with GPS", "Drive faster than 30 km/h for a minute.",
                tone = StatusTone.NEUTRAL, icon = Icons.Rounded.HourglassEmpty
            )
            Calibration.Quality.GOOD ->
                Notice("Accurate", "Within $off km/h of GPS, $scale.", tone = StatusTone.ACTIVE)
            Calibration.Quality.POOR ->
                Notice("Too inaccurate", "$off km/h off GPS even after correction. It isn't used until this improves.")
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
                "${errors.count} × ${meters(errors.distance / errors.count)} on average: " +
                    "${meters(errors.averageWith)} off, without ${meters(errors.averageWithout)}."
            )
        }
    }

    private fun meters(value: Double) =
        if (value >= 1000) String.format(Locale.US, "%.1f km", value / 1000) else "${value.roundToInt()} m"

    /** Whether the canbox delivers what all of this needs. */
    @Composable
    private fun SupportCard(status: SpeedFusionStatus) {
        val profile = status.canbusId?.let { " (ID $it)" }.orEmpty()
        when {
            !status.headUnitReachable -> HeadUnitNotice()
            status.support == CanSpeed.Support.UNKNOWN -> StatusCard(
                title = "Waiting for the head unit",
                text = "It hasn't reported its canbox profile yet.",
                tone = StatusTone.NEUTRAL,
                icon = Icons.Rounded.HourglassEmpty,
                isBusy = true
            )
            status.support == CanSpeed.Support.UNSUPPORTED -> StatusCard(
                title = "No speed from your canbox",
                text = "GPS saw you driving, but the canbox sent no speed. This feature stays inactive.",
                tone = StatusTone.WARNING,
                icon = Icons.Rounded.Block
            ) { if (profile.isNotEmpty()) Note("Canbox profile$profile") }
            status.support == CanSpeed.Support.WAITING -> StatusCard(
                title = "Drive off to check",
                text = "This becomes active once your canbox$profile reports a speed. Some never do.",
                tone = StatusTone.NEUTRAL,
                icon = Icons.Rounded.Speed
            )
            else -> StatusCard(
                title = "Your canbox reports the speed",
                text = "Tunnel positioning can use it$profile.",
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
            NoticeCard("Setup needed", "FYT++ can allow everything it needs itself.") {
                NoticeAction("Set up for me", viewModel::setUp)
            }
            return
        }
        SettingsCard {
            if (!status.hasLocationAccess) {
                Notice("Allow location", "Choose \"Allow all the time\".") {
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
            if (!status.canReplaceLocation) {
                Notice("Choose the mock location app", "Pick FYT++ for it in the Developer options.") {
                    NoticeAction("Developer options") {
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
