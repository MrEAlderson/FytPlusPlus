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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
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

/** Measures how fast the unit scans and joins the hotspot, to find what is worth speeding up. */
object WifiLabFeature : Feature {
    override val id = "wifi_lab"
    override val title = "Wi-Fi lab"
    override val description =
        "Measures how fast this unit scans for and joins your hotspot, and saves the numbers to Downloads. " +
            "Nothing it does is permanent."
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
            !uiState.data.isEmpty -> FeatureState("Results ready")
            else -> FeatureState("Benchmark scans and connects")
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
                title = "Nothing here is permanent",
                text = "Steps 1 and 2 only read and scan. Step 3 switches Wi-Fi off and on, asks first and always puts " +
                    "it back on.",
                tone = StatusTone.ACTIVE
            )
            SectionLabel("Hotspot")
            if (ui.hotspots.isEmpty()) {
                Notice("No hotspot yet", "Add one under Features > Wi-Fi with Bluetooth first.")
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
            Note("Turn the hotspot on at the phone before step 2 and 3.")
        }

        SettingsCard {
            SectionLabel("1. What can this unit do")
            Note("Looks for tools (iw, wpa_cli), the cmd wifi commands and Wi-Fi settings. Only reads.")
            Button(onClick = viewModel::runChecks, enabled = canStart) { Text("Run checks") }
        }

        SettingsCard {
            SectionLabel("2. Scan speed")
            Note("How long one full scan takes, and whether your hotspot is in it. Runs:")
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
                title = "Also try a one-channel scan (iw)",
                description = "Experimental. Only if the checks found iw. May just answer with an error.",
                isSelected = ui.tryIw,
                onClick = { viewModel.setTryIw(!ui.tryIw) },
                isEnabled = canStart
            )
            Button(onClick = viewModel::runScans, enabled = canStart) { Text("Measure scans") }
        }

        SettingsCard {
            SectionLabel("3. Connect speed")
            Note(
                "Switches Wi-Fi off, then on, and times how long until the hotspot is joined: once with only " +
                    "Android's own search (STOCK) and once with FYT++'s scans (DRIVEN). Runs per mode:"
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
                    title = "Switch Wi-Fi off and on ${ui.connectRuns * 2} times?",
                    text = "This takes about ${ui.connectRuns * 2} minutes. Your hotspot connection drops each time."
                ) {
                    Button(onClick = viewModel::runConnect, enabled = canStart) { Text("Yes, run it") }
                    OutlinedButton(onClick = viewModel::dismissConnect) { Text("No") }
                }
            } else {
                Button(onClick = viewModel::askConnect, enabled = canStart && ui.selectedSsid != null) {
                    Text("Measure connects")
                }
            }
        }

        SettingsCard {
            SectionLabel("Progress")
            if (ui.isRunning) {
                Note("${ui.runningStep}...", tone = StatusTone.ACTIVE)
                OutlinedButton(onClick = viewModel::cancel) { Text("Stop (Wi-Fi is restored)") }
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
            SectionLabel("Results")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = viewModel::export, enabled = !ui.data.isEmpty && !ui.isRunning) { Text("Save to Downloads") }
                OutlinedButton(onClick = viewModel::clear, enabled = !ui.data.isEmpty && !ui.isRunning) { Text("Clear") }
            }
            ui.exportedPath?.let { Notice("Saved to Downloads", null, tone = StatusTone.ACTIVE, detail = it) }
            ui.exportError?.let { Notice("Couldn't save it", it, tone = StatusTone.ERROR) }
            if (!ui.data.isEmpty) {
                ExpandableSection(title = "Preview") {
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
            "Why these numbers: a connect is the phone's hotspot coming up, then one scan that catches it, then " +
                "association and DHCP. Step 2 shows how long that scan takes (the part that can be shortened) and how " +
                "strongly and on which band the hotspot shows up. Step 3 compares Android alone with FYT++'s dense " +
                "scans from a clean Wi-Fi start, which is the best test of the current approach.\n\n" +
                "What it touches: only `cmd wifi start-scan` and `cmd wifi set-wifi-enabled`, which fast connect already " +
                "uses. Every command has a time limit, and it stops by itself when the car is switched off. Bluetooth " +
                "triggered fast connect stands aside while it runs. The report holds timings and device info; " +
                "hardware addresses are masked and other networks' names are not recorded.",
            title = "What it does"
        )
    }
}
