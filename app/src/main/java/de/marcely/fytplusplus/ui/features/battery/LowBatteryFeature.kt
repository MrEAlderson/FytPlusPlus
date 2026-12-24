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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.R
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
import de.marcely.fytplusplus.util.str
import kotlin.math.roundToInt

object LowBatteryFeature : Feature {
    override val id = "low_battery"
    override val title: String get() = str(R.string.low_battery_low_battery_warning)
    override val description: String get() = str(R.string.low_battery_warns_you_when_car_battery)
    override val icon: ImageVector = Icons.Rounded.BatteryAlert
    override val category = FeatureCategory.SYSTEM

    @Composable
    override fun state(): FeatureState {
        val viewModel: LowBatteryViewModel = viewModel()
        val ui by viewModel.uiState.collectAsStateWithLifecycle()
        val battery by viewModel.battery.collectAsStateWithLifecycle()
        val toggle = FeatureToggle(ui.isEnabled, viewModel::setEnabled, isSupported = rememberHasHeadUnit())
        if (!ui.isEnabled) return FeatureState(stringResource(R.string.common_off), toggle = toggle)
        val tenths = battery.tenths
        return when {
            tenths != null && tenths < ui.limit ->
                FeatureState(stringResource(R.string.low_battery_low, CarBattery.format(tenths)), StatusTone.ERROR, toggle)
            tenths != null -> FeatureState(CarBattery.format(tenths), StatusTone.ACTIVE, toggle)
            battery.isMissing -> FeatureState(stringResource(R.string.low_battery_voltage_not_available), StatusTone.WARNING, toggle)
            else -> FeatureState(stringResource(R.string.low_battery_reading_voltage), toggle = toggle)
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
                title = stringResource(R.string.low_battery_voltage_not_available),
                text = stringResource(R.string.low_battery_this_head_unit_doesnt_report),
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
                title = stringResource(R.string.low_battery_only_when_car_running),
                description = stringResource(R.string.low_battery_no_warning_while_engine_off),
                isChecked = ui.isOnlyWhenRunning,
                onCheckedChange = viewModel::setOnlyWhenRunning
            )
        }

        SectionLabel(stringResource(R.string.low_battery_last_7_days))
        SettingsCard {
            SwitchRow(
                title = stringResource(R.string.low_battery_keep_history),
                description = if (ui.isEnabled) {
                    stringResource(R.string.low_battery_notes_voltage_every_5_minutes)
                } else {
                    stringResource(R.string.low_battery_only_while_low_battery_warning)
                },
                isChecked = ui.isHistoryEnabled,
                isEnabled = ui.isEnabled,
                onCheckedChange = viewModel::setHistoryEnabled
            )
            when {
                ui.week.any { it.records.isNotEmpty() } -> BatteryHistoryCharts(ui.week, ui.limit)
                ui.isEnabled && ui.isHistoryEnabled -> Note(stringResource(R.string.low_battery_nothing_noted_yet_first_entry))
            }
        }

        HelpSection(
            stringResource(R.string.low_battery_when_warns) to
                stringResource(R.string.low_battery_if_voltage_stays_below_your),
            stringResource(R.string.low_battery_what_normal) to
                stringResource(R.string.low_battery_engine_off_about_12_7),
            stringResource(R.string.low_battery_only_when_car_running) to
                stringResource(R.string.low_battery_you_arent_warned_engine_off),
            stringResource(R.string.low_battery_does_use_battery) to
                stringResource(R.string.low_battery_no_while_car_off_nothing)
        )
    }

    @Composable
    private fun CurrentVoltage(battery: BatteryState, limit: Int) {
        val scheme = MaterialTheme.colorScheme
        val tenths = battery.tenths
        val isLow = tenths != null && tenths < limit
        val (symbol, text) = when {

            tenths == null -> Icons.Rounded.BatteryUnknown to stringResource(R.string.low_battery_reading_voltage)
            isLow -> Icons.Rounded.BatteryAlert to stringResource(R.string.low_battery_below_your_limit, CarBattery.format(limit))
            tenths >= CarBattery.CHARGING -> Icons.Rounded.BatteryChargingFull to stringResource(R.string.low_battery_battery_being_charged)
            else -> Icons.Rounded.BatteryFull to stringResource(R.string.low_battery_above_your_limit, CarBattery.format(limit))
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
            title = stringResource(R.string.low_battery_allow_display_over_other_apps),
            text = if (hasNoSetting) {
                stringResource(R.string.low_battery_this_firmware_has_no_setting)
            } else {
                stringResource(R.string.low_battery_until_then_warning_only_short)
            }
        ) {
            NoticeAction(stringResource(R.string.common_allow)) {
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
            Text(stringResource(R.string.low_battery_warn_below), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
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
            OutlinedButton(onClick = onTest) { Text(stringResource(R.string.low_battery_show_test_warning)) }
            Spacer(modifier = Modifier.weight(1f))
            TextButton(
                onClick = { onChange(CarBattery.DEFAULT_LIMIT) },
                enabled = limit != CarBattery.DEFAULT_LIMIT
            ) { Text(stringResource(R.string.low_battery_reset, CarBattery.format(CarBattery.DEFAULT_LIMIT))) }
        }
    }
}
