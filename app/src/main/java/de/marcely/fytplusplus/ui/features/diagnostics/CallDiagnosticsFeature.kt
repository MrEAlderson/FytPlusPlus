package de.marcely.fytplusplus.ui.features.diagnostics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material3.Button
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.ui.components.ActionButton
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.ExpandableSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.Notice
import de.marcely.fytplusplus.ui.components.OptionRow
import de.marcely.fytplusplus.ui.components.SectionLabel
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.components.Steps
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.Privilege
import de.marcely.fytplusplus.util.str

/** Records the audio state during a phone call, to find out why loud speech distorts. */
object CallDiagnosticsFeature : Feature {
    override val id = "call_diagnostics"
    override val title: String get() = str(R.string.call_diagnostics_call_diagnostics)
    override val description: String get() =
        str(R.string.call_diagnostics_records_what_audio_system_does)
    override val icon: ImageVector = Icons.Rounded.Call
    override val category = FeatureCategory.DEVELOPER
    override val requires = Privilege.SHELL

    private val DURATIONS = listOf(30, 60, 120)

    @Composable
    override fun state(): FeatureState {
        val viewModel: CallDiagnosticsViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val result = uiState.lastResult
        return when {
            uiState.isRecording -> FeatureState(
                stringResource(R.string.call_diagnostics_recording, uiState.elapsedSeconds, uiState.durationSeconds), StatusTone.ACTIVE
            )
            uiState.isFinishing -> FeatureState(stringResource(R.string.call_diagnostics_finishing_report))
            result?.success == true -> FeatureState(stringResource(R.string.common_saved_downloads), StatusTone.ACTIVE)
            result != null -> FeatureState(stringResource(R.string.call_diagnostics_recording_failed), StatusTone.ERROR)
            else -> FeatureState(stringResource(R.string.call_diagnostics_record_during_call))
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: CallDiagnosticsViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val result = uiState.lastResult
        val isBusy = uiState.isRecording || uiState.isFinishing

        SettingsCard {
            Steps(
                listOf(
                    stringResource(R.string.call_diagnostics_start_call),
                    stringResource(R.string.call_diagnostics_press_record),
                    stringResource(R.string.call_diagnostics_talk_until_other_side_gets)
                )
            )
            SectionLabel(stringResource(R.string.call_diagnostics_length))
            Column(modifier = Modifier.selectableGroup()) {
                DURATIONS.forEach { seconds ->
                    OptionRow(
                        title = stringResource(R.string.common_seconds, seconds),
                        isSelected = uiState.durationSeconds == seconds,
                        onClick = { viewModel.setDuration(seconds) },
                        isEnabled = isUnlocked && !isBusy
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                if (uiState.isRecording) {
                    Button(onClick = viewModel::mark) { Text(stringResource(R.string.call_diagnostics_mark_now, uiState.marks)) }
                    OutlinedButton(onClick = viewModel::stop) { Text(stringResource(R.string.common_stop)) }
                }
            }
            if (!uiState.isRecording) {
                ActionButton(
                    text = stringResource(R.string.call_diagnostics_record),
                    onClick = viewModel::start,
                    isRunning = uiState.isFinishing,
                    isEnabled = isUnlocked,
                    status = if (uiState.isFinishing) stringResource(R.string.call_diagnostics_collecting_log_masking_numbers) else null
                )
            }
            if (uiState.isRecording) {
                Note(stringResource(R.string.call_diagnostics_recording_2, uiState.elapsedSeconds, uiState.durationSeconds), tone = StatusTone.ACTIVE)
            }
            if (result != null && !isBusy) {
                if (result.success) {
                    val sizeText = result.sizeBytes?.let { " · ${(it + 1023) / 1024} KB" } ?: ""
                    Notice(stringResource(R.string.common_saved_downloads), null, tone = StatusTone.ACTIVE, detail = "${result.filePath}$sizeText")
                } else {
                    Notice(stringResource(R.string.call_diagnostics_recording_failed), result.error, tone = StatusTone.ERROR)
                }
            }
        }

        val shown = if (isBusy) uiState.samples.joinToString("\n") { it.toLine() } else result?.summary
        if (!shown.isNullOrBlank()) {
            ExpandableSection(title = stringResource(R.string.call_diagnostics_samples)) {
                Text(
                    text = shown,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        HelpSection(
            stringResource(R.string.call_diagnostics_looks_at_audio_state_every)
        )
    }
}
