package de.marcely.fytplusplus.ui.features.battery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.BatteryUnknown
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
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
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.SectionLabel
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.components.SwitchRow
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.FeatureToggle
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
        val toggle = FeatureToggle(ui.isEnabled, viewModel::setEnabled)
        if (!ui.isEnabled) return FeatureState("Off", toggle = toggle)
        val tenths = battery.tenths
        return when {
            tenths != null && tenths < ui.limit ->
                FeatureState("${CarBattery.format(tenths)}, low", StatusTone.WARNING, toggle)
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

        SettingsCard { CurrentVoltage(battery, ui.limit) }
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
            "The head unit measures the voltage it is supplied with. If it stays below your limit for half a minute, a " +
                "warning is shown above whatever is on the screen. That happens a minute after the start at the " +
                "earliest, and once per drive. Short dips, like those from the starter, don't count.\n\n" +
                "Swipe the warning away or tap OK, which is on the driver's side. That side comes from the head unit's " +
                "own settings.\n\n" +
                "With \"Only when car is running\", you aren't warned when the battery gets low with the engine off, e.g. " +
                "while you listen to music. If your canbox doesn't report the engine speed, the car only counts as " +
                "running while it drives.\n\n" +
                "A 12 V battery that isn't in use has about 12.7 V when full and 11.8 V when almost empty. While the " +
                "engine runs it is charged, usually with 13.5 to 14.5 V. If that stays low during a drive, the " +
                "alternator may be the problem.\n\n" +
                "The head unit often shows 0.1 to 0.3 V less than there is at the battery itself. If yours is further " +
                "off, choose a limit that fits what is shown here.\n\n" +
                "This doesn't use the battery itself: while the car is off, nothing is measured and nothing wakes " +
                "the head unit up."
        )
    }

    @Composable
    private fun CurrentVoltage(battery: BatteryState, limit: Int) {
        val scheme = MaterialTheme.colorScheme
        val tenths = battery.tenths
        val isLow = tenths != null && tenths < limit
        val (symbol, text) = when {
            tenths == null && battery.isMissing ->
                Icons.Rounded.BatteryUnknown to "This head unit doesn't tell the voltage, so there can't be a warning."
            tenths == null -> Icons.Rounded.BatteryUnknown to "Reading the voltage..."
            isLow -> Icons.Rounded.BatteryAlert to "Below your limit of ${CarBattery.format(limit)}."
            tenths >= CarBattery.CHARGING -> Icons.Rounded.BatteryChargingFull to "The battery is being charged."
            else -> Icons.Rounded.BatteryFull to "Above your limit of ${CarBattery.format(limit)}."
        }
        val (badge, tint) = when {
            isLow -> scheme.errorContainer to scheme.onErrorContainer
            tenths != null -> scheme.primaryContainer to scheme.onPrimaryContainer
            else -> scheme.surfaceContainerHighest to scheme.onSurfaceVariant
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.size(56.dp).clip(CircleShape).background(badge), contentAlignment = Alignment.Center) {
                Icon(symbol, contentDescription = null, tint = tint, modifier = Modifier.size(30.dp))
            }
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
        var problem by remember { mutableStateOf<String?>(null) }
        SettingsCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Note(
                    problem ?: "FYT++ may not display over other apps yet. Until then the warning is only a short message.",
                    modifier = Modifier.weight(1f), tone = StatusTone.WARNING
                )
                Spacer(modifier = Modifier.width(12.dp))
                OutlinedButton(
                    onClick = {
                        viewModel.allowOverlay(onRefused = {
                            problem = if (openOverlaySettings(context)) null else {
                                "This firmware has no setting for it. With access set up in Settings, FYT++ can do it itself."
                            }
                        })
                    }
                ) { Text("Allow") }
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
