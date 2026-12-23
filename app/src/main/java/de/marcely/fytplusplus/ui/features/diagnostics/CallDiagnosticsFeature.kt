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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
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

/** Records the audio state during a phone call, to find out why loud speech distorts. */
object CallDiagnosticsFeature : Feature {
    override val id = "call_diagnostics"
    override val title = "Call diagnostics"
    override val description =
        "Records what the audio system does during a phone call, for finding out why loud speech or " +
            "laughing sounds harsh. Saved to Downloads."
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
                "Recording, ${uiState.elapsedSeconds} of ${uiState.durationSeconds} s", StatusTone.ACTIVE
            )
            uiState.isFinishing -> FeatureState("Finishing the report…")
            result?.success == true -> FeatureState("Saved to Downloads", StatusTone.ACTIVE)
            result != null -> FeatureState("Recording failed", StatusTone.ERROR)
            else -> FeatureState("Record during a call")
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
                    "Start a call.",
                    "Press Record.",
                    "Talk until the other side gets loud or laughs. Press Mark the moment it sounds wrong."
                )
            )
            SectionLabel("Length")
            Column(modifier = Modifier.selectableGroup()) {
                DURATIONS.forEach { seconds ->
                    OptionRow(
                        title = "$seconds seconds",
                        isSelected = uiState.durationSeconds == seconds,
                        onClick = { viewModel.setDuration(seconds) },
                        isEnabled = isUnlocked && !isBusy
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                if (uiState.isRecording) {
                    Button(onClick = viewModel::mark) { Text("Mark now (${uiState.marks})") }
                    OutlinedButton(onClick = viewModel::stop) { Text("Stop") }
                }
            }
            if (!uiState.isRecording) {
                ActionButton(
                    text = "Record",
                    onClick = viewModel::start,
                    isRunning = uiState.isFinishing,
                    isEnabled = isUnlocked,
                    status = if (uiState.isFinishing) "Collecting the log and masking numbers…" else null
                )
            }
            if (uiState.isRecording) {
                Note("Recording: ${uiState.elapsedSeconds} of ${uiState.durationSeconds} s.", tone = StatusTone.ACTIVE)
            }
            if (result != null && !isBusy) {
                if (result.success) {
                    val sizeText = result.sizeBytes?.let { " · ${(it + 1023) / 1024} KB" } ?: ""
                    Notice("Saved to Downloads", null, tone = StatusTone.ACTIVE, detail = "${result.filePath}$sizeText")
                } else {
                    Notice("Recording failed", result.error, tone = StatusTone.ERROR)
                }
            }
        }

        val shown = if (isBusy) uiState.samples.joinToString("\n") { it.toLine() } else result?.summary
        if (!shown.isNullOrBlank()) {
            ExpandableSection(title = "Samples") {
                Text(
                    text = shown,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        HelpSection(
            "Looks at the audio state every 3 seconds, and fully at the start, at every mark and at the end. " +
                "Per look: Android's audio mode (MODE_IN_CALL or MODE_IN_COMMUNICATION means Android carries the call), " +
                "the Bluetooth SCO state, the volume of the call streams, every running ALSA stream with its sample " +
                "rate (8000 Hz is narrowband CVSD, 16000 Hz is mSBC), and the head unit's sound properties " +
                "(persist.btmic.gain, dsp gains, sys.lsec.*). Each full snapshot adds the AudioFlinger threads, tracks " +
                "and effects, the audio policy, the mixer controls and the Bluetooth and Telecom audio lines. At the " +
                "end the log since the start is added, with the head unit's own sound module (volume writes, mic and " +
                "reference gain, noise-reduction setting).\n\n" +
                "The sample list shows two things quickly. No ALSA stream running while the call is on means the " +
                "Bluetooth module feeds the DSP directly and Android never sees the voice, so no Android audio effect " +
                "can shape it. A running stream at 8000 or 16000 Hz means Android does carry it.\n\n" +
                "Phone numbers (7 or more digits) in the Bluetooth, Telecom and log parts and all Bluetooth addresses are masked, and the Bluetooth " +
                "and Telecom dumps are cut down to their audio lines, so contact names stay out. Everything else in " +
                "the file is device and audio state. Needs a shell or root access mode (set under Access); root " +
                "also reads the ALSA parameters that are otherwise permission-locked."
        )
    }
}
