package de.marcely.fytplusplus.ui.features.diagnostics

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.ui.components.ActionButton
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.LogSection
import de.marcely.fytplusplus.ui.components.Notice
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.Privilege

object DiagnosticsFeature : Feature {
    override val id = "diagnostics"
    override val title = "Generic diagnostics"
    override val description =
        "One-off snapshot of the audio pipeline (AudioFlinger, ALSA, props) and system info, saved to " +
            "Downloads. For a call problem use Call diagnostics instead."
    override val icon: ImageVector = Icons.Rounded.BugReport
    override val category = FeatureCategory.DEVELOPER
    override val requires = Privilege.SHELL

    @Composable
    override fun state(): FeatureState {
        val viewModel: DiagnosticsViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val result = uiState.lastResult
        return when {
            uiState.isRunning -> FeatureState("Collecting…", StatusTone.NEUTRAL)
            result?.success == true -> FeatureState("Saved to Downloads", StatusTone.ACTIVE)
            result != null -> FeatureState("Export failed", StatusTone.ERROR)
            else -> FeatureState("Save audio & system info")
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: DiagnosticsViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val result = uiState.lastResult

        SettingsCard {
            ActionButton(
                text = "Export to Downloads",
                onClick = viewModel::export,
                isRunning = uiState.isRunning,
                isEnabled = isUnlocked,
                status = if (uiState.isRunning) "Running dumpsys and reading /proc/asound…" else null
            )

            if (result != null && !uiState.isRunning) {
                if (result.success) {
                    val sizeText = result.sizeBytes?.let { " · ${(it + 1023) / 1024} KB" } ?: ""
                    Notice("Saved to Downloads", null, tone = StatusTone.ACTIVE, detail = "${result.filePath}$sizeText")
                } else {
                    Notice("Export failed", result.error, tone = StatusTone.ERROR)
                }
            }
        }

        if (result?.success == true && !result.summary.isNullOrBlank()) {
            LogSection(
                log = result.summary,
                emptyText = "No sample-rate lines found.",
                onRefresh = viewModel::export
            )
        }

        HelpSection(
            "Collects everything needed to reason about the audio path without a laptop plugged in: " +
                "`dumpsys media.audio_flinger` (the live primary mixer thread's sample rate and format — " +
                "this is what proves whether output runs at 96 kHz/32-bit or 48 kHz), `dumpsys media.audio_policy`, " +
                "every ALSA `hw_params`, `/proc/asound/cards` + `pcm`, and the audio `getprop`s. The summary above " +
                "pulls out the sample-rate/format lines for a quick glance; the full report is the file.\n\n" +
                "It writes to /sdcard/Download/fytplusplus-diag-<timestamp>.txt, which you can open in a file " +
                "manager on the unit or pull over adb/USB. Needs a shell or root access mode (set under Access), " +
                "because dumpsys requires the DUMP permission a plain app doesn't have; root also lets it read the " +
                "hw_params that are otherwise permission-locked."
        )
    }
}
