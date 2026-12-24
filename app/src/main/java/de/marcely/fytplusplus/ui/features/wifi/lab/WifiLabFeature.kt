package de.marcely.fytplusplus.ui.features.wifi.lab

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.ui.components.ExpandableSection
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.Notice
import de.marcely.fytplusplus.ui.components.OptionRow
import de.marcely.fytplusplus.ui.components.SectionLabel
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.Privilege
import de.marcely.fytplusplus.util.str

/** Measures how fast the unit scans and joins the hotspot, to find what is worth speeding up. */
object WifiLabFeature : Feature {
    override val id = "wifi_lab"
    override val title: String get() = str(R.string.wifi_lab_wi_fi_lab)
    override val description: String get() =
        str(R.string.wifi_lab_measures_how_fast_this_unit)
    override val icon: ImageVector = Icons.Rounded.Speed
    override val category = FeatureCategory.DEVELOPER
    override val requires = Privilege.SHELL
    override val isSubpage = true

    @Composable
    override fun state(): FeatureState {
        val viewModel: WifiLabViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        return when {
            uiState.isRunning -> FeatureState(uiState.runningStep.orEmpty(), StatusTone.ACTIVE)
            !uiState.data.isEmpty -> FeatureState(stringResource(R.string.wifi_lab_results_ready))
            else -> FeatureState(stringResource(R.string.wifi_lab_benchmark_scans_connects))
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: WifiLabViewModel = viewModel()
        val ui by viewModel.uiState.collectAsStateWithLifecycle()
        LifecycleStartEffect(Unit) {
            viewModel.refreshHotspots()
            onStopOrDispose { }
        }
        val canStart = isUnlocked && !ui.isRunning

        SettingsCard {
            Notice(
                title = stringResource(R.string.wifi_lab_nothing_here_permanent),
                text = stringResource(R.string.wifi_lab_steps_1_2_only_read),
                tone = StatusTone.ACTIVE
            )
            SectionLabel(stringResource(R.string.wifi_lab_hotspot))
            if (ui.hotspots.isEmpty()) {
                Notice(stringResource(R.string.wifi_lab_no_hotspot_yet), stringResource(R.string.wifi_lab_add_one_under_features_wi))
            } else {
                androidx.compose.foundation.layout.Column(modifier = Modifier.selectableGroup()) {
                    ui.hotspots.forEach { ssid ->
                        OptionRow(
                            title = ssid,
                            isSelected = ui.selectedSsid == ssid,
                            onClick = { viewModel.selectSsid(ssid) },
                            isEnabled = canStart
                        )
                    }
                }
            }
            Note(stringResource(R.string.wifi_lab_turn_hotspot_at_phone_before))
        }

        SettingsCard {
            SectionLabel(stringResource(R.string.wifi_lab_1_what_can_this_unit))
            Note(stringResource(R.string.wifi_lab_looks_tools_iw_wpa_cli))
            Button(onClick = viewModel::runChecks, enabled = canStart) { Text(stringResource(R.string.wifi_lab_run_checks)) }
        }

        SettingsCard {
            SectionLabel(stringResource(R.string.wifi_lab_2_scan_speed))
            Note(stringResource(R.string.wifi_lab_how_long_one_full_scan))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(3, 5, 10).forEach { n ->
                    FilterChip(
                        selected = ui.scanRuns == n,
                        onClick = { viewModel.setScanRuns(n) },
                        enabled = canStart,
                        label = { Text("$n") }
                    )
                }
            }
            OptionRow(
                title = stringResource(R.string.wifi_lab_also_try_one_channel_scan),
                description = stringResource(R.string.wifi_lab_experimental_only_if_checks_found),
                isSelected = ui.tryIw,
                onClick = { viewModel.setTryIw(!ui.tryIw) },
                isEnabled = canStart
            )
            Button(onClick = viewModel::runScans, enabled = canStart) { Text(stringResource(R.string.wifi_lab_measure_scans)) }
        }

        SettingsCard {
            SectionLabel(stringResource(R.string.wifi_lab_3_connect_speed))
            Note(
                stringResource(R.string.wifi_lab_switches_wi_fi_off_then)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (1..WifiLab.MAX_CONNECT_RUNS).forEach { n ->
                    FilterChip(
                        selected = ui.connectRuns == n,
                        onClick = { viewModel.setConnectRuns(n) },
                        enabled = canStart,
                        label = { Text("$n") }
                    )
                }
            }
            if (ui.isConfirmingConnect) {
                Notice(
                    title = stringResource(R.string.wifi_lab_switch_wi_fi_off_times, ui.connectRuns * 2),
                    text = stringResource(R.string.wifi_lab_this_takes_about_minutes_your, ui.connectRuns * 2)
                ) {
                    Button(onClick = viewModel::runConnect, enabled = canStart) { Text(stringResource(R.string.wifi_lab_yes_run)) }
                    OutlinedButton(onClick = viewModel::dismissConnect) { Text(stringResource(R.string.wifi_lab_no)) }
                }
            } else {
                Button(onClick = viewModel::askConnect, enabled = canStart && ui.selectedSsid != null) {
                    Text(stringResource(R.string.wifi_lab_measure_connects))
                }
            }
        }

        SettingsCard {
            SectionLabel(stringResource(R.string.wifi_lab_progress))
            if (ui.isRunning) {
                Note("${ui.runningStep}...", tone = StatusTone.ACTIVE)
                OutlinedButton(onClick = viewModel::cancel) { Text(stringResource(R.string.wifi_lab_stop_wi_fi_restored)) }
            }
            ui.message?.let { Note(it) }
            if (ui.log.isNotEmpty()) {
                Text(
                    text = ui.log.joinToString("\n"),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        SettingsCard {
            SectionLabel(stringResource(R.string.wifi_lab_results))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = viewModel::export, enabled = !ui.data.isEmpty && !ui.isRunning) { Text(stringResource(R.string.wifi_lab_save_downloads)) }
                OutlinedButton(onClick = viewModel::clear, enabled = !ui.data.isEmpty && !ui.isRunning) { Text(stringResource(R.string.common_clear)) }
            }
            ui.exportedPath?.let { Notice(stringResource(R.string.common_saved_downloads), null, tone = StatusTone.ACTIVE, detail = it) }
            ui.exportError?.let { Notice(stringResource(R.string.wifi_lab_couldnt_save), it, tone = StatusTone.ERROR) }
            if (!ui.data.isEmpty) {
                ExpandableSection(title = stringResource(R.string.wifi_lab_preview)) {
                    Text(
                        text = WifiLabReport.build(ui.data),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        HelpSection(
            stringResource(R.string.wifi_lab_why_these_numbers_connect_phones),
            title = stringResource(R.string.common_what_does)
        )
    }
}
