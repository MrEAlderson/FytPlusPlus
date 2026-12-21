package de.marcely.fytplusplus.ui.features.mic

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.mic.MicInput
import de.marcely.fytplusplus.mic.MicKind
import de.marcely.fytplusplus.mic.MicRecorder
import de.marcely.fytplusplus.ui.common.rememberAppIconBitmap
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.SectionLabel
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.components.SwitchRow
import de.marcely.fytplusplus.ui.components.color
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.Privilege
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sqrt

object MicFeature : Feature {
    override val id = "microphone"
    override val title = "Microphone (broken)"
    override val description =
        "Doesn't work properly yet. See which microphone is used and who is holding it. Switch between the internal and external mic, " +
            "turn on USB mics and test each one."
    override val icon: ImageVector = Icons.Rounded.Mic
    override val category = FeatureCategory.DEVELOPER
    override val requires = Privilege.NONE

    // Follows the mic only while the Features screen is in front.
    @Composable
    override fun KeepFresh() {
        val viewModel: MicViewModel = viewModel()
        LifecycleResumeEffect(Unit) {
            viewModel.start()
            onPauseOrDispose { viewModel.stop() }
        }
    }

    @Composable
    override fun state(): FeatureState {
        val viewModel: MicViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val summary = MicSummary.of(uiState)
        return FeatureState(summary.title, summary.tone)
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: MicViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()

        Note("Broken: switching and testing the microphones doesn't work reliably yet.", tone = StatusTone.WARNING)
        StatusHero(MicSummary.of(uiState))
        if (uiState.recorders.isNotEmpty()) RecordersCard(uiState.recorders, uiState.canNameApps)

        // ---- internal / external
        SectionLabel("Which mic")
        SettingsCard {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MicChoiceTile(
                    title = "Internal",
                    subtitle = "Mic built into the unit",
                    isSelected = uiState.isBackMic == false,
                    isEnabled = uiState.isSwitchReachable,
                    onClick = { viewModel.selectBackMic(false) },
                    modifier = Modifier.weight(1f)
                )
                MicChoiceTile(
                    title = "External",
                    subtitle = "Mic plugged into the unit",
                    isSelected = uiState.isBackMic == true,
                    isEnabled = uiState.isSwitchReachable,
                    onClick = { viewModel.selectBackMic(true) },
                    modifier = Modifier.weight(1f)
                )
            }
            when {
                !uiState.isSwitchReachable -> Note(
                    "The head unit's service can't be reached, so the mic can't be switched here.",
                    tone = StatusTone.WARNING
                )
                uiState.isBackMic == null -> Note(
                    "The head unit hasn't said which mic is on. If switching does nothing, this model has no switchable mic.",
                    tone = StatusTone.WARNING
                )
                else -> Note(
                    "This is the same switch as \"Back MIC switch\" in the stock settings. Plug an external mic " +
                        "into the unit's mic input, choose External, then test it below."
                )
            }
            uiState.switchNote?.let { Note(it, tone = StatusTone.WARNING) }
        }

        // ---- USB
        SectionLabel("USB mic")
        SettingsCard {
            SwitchRow(
                title = "Support USB mics",
                description = "FYT firmware ignores USB sound devices unless this is on.",
                isChecked = uiState.usbEnabled == true,
                onCheckedChange = viewModel::setUsbEnabled,
                isEnabled = uiState.hasRoot && !uiState.isUsbBusy && uiState.usbEnabled != null
            )
            when {
                !uiState.hasRoot -> Note(
                    "Needs root. Grant it in Settings > Access.",
                    tone = StatusTone.WARNING
                )
                uiState.usbEnabled == null -> Note("Reading the current setting...")
            }
            uiState.usbMessage?.let { Note(it) }
            if (uiState.usbEnabled == true) {
                Note(
                    if (uiState.isUsbPresent) {
                        "A USB mic is connected. Android prefers it over the built-in mic."
                    } else {
                        "No USB mic detected yet."
                    },
                    tone = if (uiState.isUsbPresent) StatusTone.ACTIVE else StatusTone.NEUTRAL
                )
            }
        }

        // ---- test
        SectionLabel("Test")
        TestCard(viewModel, uiState)

        HelpSection(
            "The head unit has an internal mic and an input for an external one on the back. A hardware switch " +
                "(the stock \"Back MIC switch\") chooses which of the two reaches Android, " +
                "so Android only ever sees \"Built-in mic\". That is why the switch lives here and the test " +
                "listens to whatever it is set to.\n\n" +
                "Android lets only one app really record at a time. The others keep \"recording\" but get " +
                "silence. The list at the top shows who is recording and who is being silenced. Voice assistants " +
                "that listen all the time are the usual reason another app hears nothing.\n\n" +
                "Naming the apps needs shell access (Settings > Access). Without it you still see that the mic is busy."
        )
    }
}

// ---------------------------------------------------------------------- summary

/** The one-line answer to "what is the mic doing". */
data class MicSummary(
    val title: String,
    val detail: String,
    val tone: StatusTone,
    val icon: ImageVector
) {
    companion object {
        fun of(state: MicUiState): MicSummary {
            val blocked = state.recorders.filter { it.isSilenced }
            val holders = state.recorders.filter { !it.isSilenced }
            val route = routeText(state, holders.firstOrNull()?.kind)

            if (blocked.isNotEmpty()) {
                val victims = names(blocked, "An app")
                val blockers = if (holders.isEmpty()) "another app" else names(holders, "another app")
                return MicSummary(
                    title = "Blocked",
                    detail = "$victims hears silence because $blockers has the mic.",
                    tone = StatusTone.WARNING,
                    icon = Icons.Rounded.MicOff
                )
            }
            if (holders.isNotEmpty()) {
                return MicSummary(
                    title = "In use: ${names(holders, "an app")}",
                    detail = "Recording from $route.",
                    tone = StatusTone.ACTIVE,
                    icon = Icons.Rounded.GraphicEq
                )
            }
            return MicSummary(
                title = "Free",
                detail = "Apps will use $route.",
                tone = StatusTone.NEUTRAL,
                icon = Icons.Rounded.Mic
            )
        }

        /** Android prefers a plugged-in USB mic to the built-in one when an app doesn't ask for a device. */
        private fun routeText(state: MicUiState, kind: MicKind?): String {
            val effective = kind ?: when {
                state.isUsbPresent -> MicKind.USB
                else -> MicKind.BUILT_IN
            }
            return if (effective == MicKind.BUILT_IN) {
                when (state.isBackMic) {
                    true -> "the external mic"
                    false -> "the internal mic"
                    null -> "the built-in mic"
                }
            } else {
                "the ${effective.label.replaceFirstChar { it.lowercase() }}"
            }
        }

        private fun names(recorders: List<MicRecorder>, fallback: String): String =
            recorders.map { it.app?.label ?: fallback }.distinct().joinToString(" and ")
    }
}

@Composable
private fun StatusHero(summary: MicSummary) {
    val accent = when (summary.tone) {
        StatusTone.WARNING -> MaterialTheme.colorScheme.error
        StatusTone.ACTIVE -> MaterialTheme.colorScheme.primary
        StatusTone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = accent.copy(alpha = 0.12f),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
    ) {
        Row(modifier = Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(summary.icon, contentDescription = null, tint = accent, modifier = Modifier.size(30.dp))
            }
            Spacer(Modifier.width(16.dp))
            Column {
                Text(summary.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = accent)
                Text(summary.detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

// ---------------------------------------------------------------------- recorders

@Composable
private fun RecordersCard(recorders: List<MicRecorder>, canNameApps: Boolean) {
    SectionLabel("Recording now")
    SettingsCard {
        recorders.forEach { RecorderRow(it) }
        if (!canNameApps && recorders.any { it.app == null }) {
            Note("Grant shell access in Settings > Access to see the app names.")
        }
    }
}

@Composable
private fun RecorderRow(recorder: MicRecorder) {
    val app = recorder.app
    Row(modifier = Modifier.fillMaxWidth().heightMin(), verticalAlignment = Alignment.CenterVertically) {
        val icon = app?.let { rememberAppIconBitmap(it.packageName, 96).value }
        Box(
            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center
        ) {
            if (icon != null) {
                androidx.compose.foundation.Image(icon, contentDescription = null, modifier = Modifier.size(40.dp))
            } else {
                Icon(Icons.Rounded.Mic, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(app?.label ?: "Unknown app", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                "${recorder.sourceName.replaceFirstChar { it.uppercase() }}" +
                    (recorder.kind?.let { " · ${it.label}" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        StatusPill(
            text = if (recorder.isSilenced) "Silenced" else "Has the mic",
            tone = if (recorder.isSilenced) StatusTone.WARNING else StatusTone.ACTIVE
        )
    }
}

private fun Modifier.heightMin(): Modifier = this.then(Modifier.height(48.dp))

@Composable
private fun StatusPill(text: String, tone: StatusTone) {
    val color = tone.color()
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = color,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 10.dp, vertical = 4.dp)
    )
}

// ---------------------------------------------------------------------- internal / external tile

@Composable
private fun MicChoiceTile(
    title: String,
    subtitle: String,
    isSelected: Boolean,
    isEnabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(if (isSelected) accent.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(if (isSelected) 2.dp else 1.dp, if (isSelected) accent else MaterialTheme.colorScheme.outlineVariant, shape)
            .selectable(selected = isSelected, enabled = isEnabled, role = Role.RadioButton, onClick = onClick)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            Icons.Rounded.Mic,
            contentDescription = null,
            tint = if (isSelected) accent else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------------------------------------------------------------------- test

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TestCard(viewModel: MicViewModel, state: MicUiState) {
    val context = LocalContext.current
    var wasDenied by remember { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        wasDenied = !granted
        if (granted) viewModel.runTest()
    }
    fun startTest() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) viewModel.runTest() else request.launch(Manifest.permission.RECORD_AUDIO)
    }

    SettingsCard {
        Text("Listen to", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            InputChip("What apps get", state.testInputId == null, !state.isTesting) { viewModel.selectTestInput(null) }
            state.inputs.forEach { input ->
                InputChip(input.chipLabel(state), state.testInputId == input.device.id, !state.isTesting) {
                    viewModel.selectTestInput(input.device.id)
                }
            }
        }

        // Quiet rooms peak far below full scale; the square root makes the bar readable.
        val shown = sqrt(state.level).coerceIn(0f, 1f)
        LinearProgressIndicator(
            progress = { if (state.isTesting) shown else 0f },
            modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)),
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(onClick = ::startTest, enabled = !state.isTesting && !state.isPlaying) {
                Icon(Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (state.isTesting) "Listening..." else "Record 4 s", maxLines = 1)
            }
            val canPlay = state.testResult?.let { it.pcm.isNotEmpty() && !state.isTesting } == true
            OutlinedButton(onClick = viewModel::togglePlayback, enabled = canPlay) {
                Icon(
                    if (state.isPlaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(if (state.isPlaying) "Stop" else "Play back", maxLines = 1)
            }
        }
        if (state.isTesting) Note("Say something.")
        if (wasDenied) Note("Allow microphone access for FYT++ to run the test.", tone = StatusTone.WARNING)
        state.testResult?.let { TestResultNote(it, state) }
    }
}

private fun MicInput.chipLabel(state: MicUiState): String {
    if (kind != MicKind.BUILT_IN) return name
    return when (state.isBackMic) {
        true -> "Built-in mic (external)"
        false -> "Built-in mic (internal)"
        null -> name
    }
}

@Composable
private fun InputChip(label: String, isSelected: Boolean, isEnabled: Boolean, onClick: () -> Unit) {
    FilterChip(selected = isSelected, onClick = onClick, enabled = isEnabled, label = { Text(label) })
}

@Composable
private fun TestResultNote(result: de.marcely.fytplusplus.mic.MicTestResult, state: MicUiState) {
    val holders = state.recorders.filter { !it.isSilenced && it.app?.isSelf != true }
    val routed = result.routedTo?.let { MicKind.of(it.type).label }
    when {
        result.error != null -> Note(result.error, tone = StatusTone.WARNING)
        result.wasSilenced -> {
            val who = holders.mapNotNull { it.app?.label }.distinct().joinToString(" and ")
            Note(
                "Blocked: Android gave this test silence because " +
                    (if (who.isNotEmpty()) who else "another app") + " has the mic.",
                tone = StatusTone.WARNING
            )
        }
        result.isSilent -> Note(
            "Heard nothing" + (routed?.let { " from the $it" } ?: "") +
                ". Check that the mic is connected, or try the other input.",
            tone = StatusTone.WARNING
        )
        else -> {
            val db = (20 * log10(result.peak.coerceAtLeast(0.0001f))).roundToInt()
            Note(
                "Heard you" + (routed?.let { " on the $it" } ?: "") + ". Loudest point $db dB (0 dB is the maximum).",
                tone = StatusTone.ACTIVE
            )
        }
    }
}
