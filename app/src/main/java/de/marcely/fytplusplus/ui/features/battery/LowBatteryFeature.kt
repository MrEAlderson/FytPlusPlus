package de.marcely.fytplusplus.ui.features.battery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.BatteryUnknown
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.battery.BatteryState
import de.marcely.fytplusplus.battery.CarBattery
import de.marcely.fytplusplus.ui.common.openOverlaySettings
import de.marcely.fytplusplus.ui.components.HeadUnitNotice
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.NoticeAction
import de.marcely.fytplusplus.ui.components.NoticeCard
import de.marcely.fytplusplus.ui.components.SectionLabel
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusBadge
import de.marcely.fytplusplus.ui.components.StatusCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.components.SwitchRow
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.FeatureToggle
import de.marcely.fytplusplus.ui.features.rememberHasHeadUnit
import kotlin.math.roundToInt

object LowBatteryFeature : Feature {
    override val id = "low_battery"
    override val title = "Low battery warning"
    override val description = "Warns you when the car battery is getting empty, before the engine won't start anymore."
    override val icon: ImageVector = Icons.Rounded.BatteryAlert
    override val category = FeatureCategory.SYSTEM

    @Composable
    override fun state(): FeatureState {
        val viewModel: LowBatteryViewModel = viewModel()
        val ui by viewModel.uiState.collectAsStateWithLifecycle()
        val battery by viewModel.battery.collectAsStateWithLifecycle()
        val toggle = FeatureToggle(ui.isEnabled, viewModel::setEnabled, isSupported = rememberHasHeadUnit())
        if (!ui.isEnabled) return FeatureState("Off", toggle = toggle)
        val tenths = battery.tenths
        return when {
            tenths != null && tenths < ui.limit ->
                FeatureState("${CarBattery.format(tenths)}, low", StatusTone.ERROR, toggle)
            tenths != null -> FeatureState(CarBattery.format(tenths), StatusTone.ACTIVE, toggle)
            battery.isMissing -> FeatureState("Voltage not available", StatusTone.WARNING, toggle)
            else -> FeatureState("Reading the voltage...", toggle = toggle)
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: LowBatteryViewModel = viewModel()
        val ui by viewModel.uiState.collectAsStateWithLifecycle()
        val battery by viewModel.battery.collectAsStateWithLifecycle()
        LifecycleResumeEffect(Unit) {
            viewModel.setPageOpen(true)
            onPauseOrDispose { viewModel.setPageOpen(false) }
        }

        if (!rememberHasHeadUnit()) {
            HeadUnitNotice()
        } else if (battery.tenths == null && battery.isMissing) {
            StatusCard(
                title = "Voltage not available",
                text = "This head unit doesn't report it, so there can't be a warning.",
                tone = StatusTone.WARNING,
                icon = Icons.Rounded.BatteryUnknown
            )
        } else {
            val isLow = battery.tenths?.let { it < ui.limit } == true
            SettingsCard(tone = if (isLow) StatusTone.ERROR else StatusTone.NEUTRAL) { CurrentVoltage(battery, ui.limit) }
        }
        if (ui.isEnabled && !ui.isOverlayAllowed) OverlayHint(viewModel)
        SettingsCard { LimitControl(ui.limit, viewModel::setLimit, viewModel::showTest) }
        SettingsCard {
            SwitchRow(
                title = "Only when car is running",
                description = "No warning while the engine is off.",
                isChecked = ui.isOnlyWhenRunning,
                onCheckedChange = viewModel::setOnlyWhenRunning
            )
        }

        SectionLabel("Last 7 days")
        SettingsCard {
            SwitchRow(
                title = "Keep a history",
                description = if (ui.isEnabled) {
                    "Notes the voltage every 5 minutes while the car is on."
                } else {
                    "Only while the low battery warning is on."
                },
                isChecked = ui.isHistoryEnabled,
                isEnabled = ui.isEnabled,
                onCheckedChange = viewModel::setHistoryEnabled
            )
            when {
                ui.week.any { it.records.isNotEmpty() } -> BatteryHistoryCharts(ui.week, ui.limit)
                ui.isEnabled && ui.isHistoryEnabled -> Note("Nothing noted yet. The first entry comes about a minute after the start.")
            }
        }

        HelpSection(
            "When it warns" to
                "If the voltage stays below your limit for half a minute, a warning is shown above whatever is on the " +
                "screen: a minute after the start at the earliest, and once per drive. Short dips, like those from " +
                "the starter, don't count.\n\n" +
                "Swipe the warning away or tap OK, which is on the driver's side.",
            "What is normal" to
                "• Engine off: about 12.7 V when full, 11.8 V when almost empty.\n" +
                "• Engine on: usually 13.5 to 14.5 V. If it stays low during a drive, the alternator may be the problem.\n" +
                "• The head unit often shows 0.1 to 0.3 V less than there is at the battery. If yours is further off, " +
                "choose a limit that fits what is shown here.",
            "Only when car is running" to
                "You aren't warned with the engine off, e.g. while you listen to music. If your canbox doesn't report " +
                "the engine speed, the car only counts as running while it drives.",
            "Does it use the battery?" to
                "No. While the car is off, nothing is measured and nothing wakes the head unit up."
        )
    }

    @Composable
    private fun CurrentVoltage(battery: BatteryState, limit: Int) {
        val scheme = MaterialTheme.colorScheme
        val tenths = battery.tenths
        val isLow = tenths != null && tenths < limit
        val (symbol, text) = when {

            tenths == null -> Icons.Rounded.BatteryUnknown to "Reading the voltage..."
            isLow -> Icons.Rounded.BatteryAlert to "Below your limit of ${CarBattery.format(limit)}."
            tenths >= CarBattery.CHARGING -> Icons.Rounded.BatteryChargingFull to "The battery is being charged."
            else -> Icons.Rounded.BatteryFull to "Above your limit of ${CarBattery.format(limit)}."
        }
        val tone = when {
            isLow -> StatusTone.ERROR
            tenths != null -> StatusTone.ACTIVE
            else -> StatusTone.NEUTRAL
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusBadge(symbol, tone, isLarge = true)
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    tenths?.let(CarBattery::format) ?: "–",
                    style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold
                )
                Text(text, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            }
        }
    }

    @Composable
    private fun OverlayHint(viewModel: LowBatteryViewModel) {
        val context = LocalContext.current
        var hasNoSetting by remember { mutableStateOf(false) }
        NoticeCard(
            title = "Allow display over other apps",
            text = if (hasNoSetting) {
                "This firmware has no setting for it. Set up access in Settings, then FYT++ can allow it itself."
            } else {
                "Until then the warning is only a short message."
            }
        ) {
            NoticeAction("Allow") {
                viewModel.allowOverlay(onRefused = { hasNoSetting = !openOverlaySettings(context) })
            }
        }
    }

    @Composable
    private fun LimitControl(limit: Int, onChange: (Int) -> Unit, onTest: () -> Unit) {
        // While a finger is on it; stored only once it is let go.
        var dragged by remember { mutableStateOf<Int?>(null) }
        val shown = dragged ?: limit
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Warn below", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(CarBattery.format(shown), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Slider(
            value = shown.toFloat(),
            onValueChange = { dragged = it.roundToInt() },
            onValueChangeFinished = {
                dragged?.let(onChange)
                dragged = null
            },
            valueRange = CarBattery.LIMITS.first.toFloat()..CarBattery.LIMITS.last.toFloat(),
            steps = CarBattery.LIMITS.last - CarBattery.LIMITS.first - 1,
            modifier = Modifier.fillMaxWidth().testTag("battery_limit")
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onTest) { Text("Show a test warning") }
            Spacer(modifier = Modifier.weight(1f))
            TextButton(
                onClick = { onChange(CarBattery.DEFAULT_LIMIT) },
                enabled = limit != CarBattery.DEFAULT_LIMIT
            ) { Text("Reset to ${CarBattery.format(CarBattery.DEFAULT_LIMIT)}") }
        }
    }
}
