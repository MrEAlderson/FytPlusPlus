package de.marcely.fytplusplus.ui.features.diagnostics

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.R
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
import de.marcely.fytplusplus.util.str

object DiagnosticsFeature : Feature {
    override val id = "diagnostics"
    override val title: String get() = str(R.string.diagnostics_generic_diagnostics)
    override val description: String get() =
        str(R.string.diagnostics_one_off_snapshot_audio_pipeline)
    override val icon: ImageVector = Icons.Rounded.BugReport
    override val category = FeatureCategory.DEVELOPER
    override val requires = Privilege.SHELL

    @Composable
    override fun state(): FeatureState {
        val viewModel: DiagnosticsViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val result = uiState.lastResult
        return when {
            uiState.isRunning -> FeatureState(stringResource(R.string.diagnostics_collecting), StatusTone.NEUTRAL)
            result?.success == true -> FeatureState(stringResource(R.string.common_saved_downloads), StatusTone.ACTIVE)
            result != null -> FeatureState(stringResource(R.string.diagnostics_export_failed), StatusTone.ERROR)
            else -> FeatureState(stringResource(R.string.diagnostics_save_audio_system_info))
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: DiagnosticsViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val result = uiState.lastResult

        SettingsCard {
            ActionButton(
                text = stringResource(R.string.diagnostics_export_downloads),
                onClick = viewModel::export,
                isRunning = uiState.isRunning,
                isEnabled = isUnlocked,
                status = if (uiState.isRunning) stringResource(R.string.diagnostics_running_dumpsys_reading_proc_asound) else null
            )

            if (result != null && !uiState.isRunning) {
                if (result.success) {
                    val sizeText = result.sizeBytes?.let { " · ${(it + 1023) / 1024} KB" } ?: ""
                    Notice(stringResource(R.string.common_saved_downloads), null, tone = StatusTone.ACTIVE, detail = "${result.filePath}$sizeText")
                } else {
                    Notice(stringResource(R.string.diagnostics_export_failed), result.error, tone = StatusTone.ERROR)
                }
            }
        }

        if (result?.success == true && !result.summary.isNullOrBlank()) {
            LogSection(
                log = result.summary,
                emptyText = stringResource(R.string.diagnostics_no_sample_rate_lines_found),
                onRefresh = viewModel::export
            )
        }

        HelpSection(
            stringResource(R.string.diagnostics_collects_everything_needed_reason_about)
        )
    }
}
