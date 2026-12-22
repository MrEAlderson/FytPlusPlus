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
import de.marcely.fytplusplus.mic.MicKind
import de.marcely.fytplusplus.mic.MicMeter
import de.marcely.fytplusplus.mic.MicRecorder
import de.marcely.fytplusplus.mic.MicTestResult
import de.marcely.fytplusplus.mic.RecordedMic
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
import kotlin.math.roundToInt

object MicFeature : Feature {
    override val id = "microphone"
    override val title = "Microphone"
    override val description =
        "See who is using the microphone and test which of the unit's mics picks you up. Switch between the internal " +
            "and external mic and turn on USB mics."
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

        StatusHero(MicSummary.of(uiState))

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
                uiState.recordsBothMics -> Note(
                    "The test below recorded two mics at once, so this unit doesn't pick one of them for apps. " +
                        "The switch may change nothing. Test in both positions to compare.",
                    tone = StatusTone.WARNING
                )
                else -> Note(
                    "This is the same switch as \"Back MIC switch\" in the stock settings. Not every unit reacts to it: " +
                        "test below in both positions to compare."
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

        // Below the test: it appears as soon as the test records and would push the level bars away.
        if (uiState.recorders.isNotEmpty()) RecordersCard(uiState.recorders, uiState.canNameApps)

        HelpSection(
            "The head unit has an internal mic and an input for an external one on the back. The switch above " +
                "(the stock \"Back MIC switch\") is meant to choose between them. Some units confirm the change but " +
                "always record both, each on its own channel. The test shows every mic it finds separately.\n\n" +
                "To find out which bar belongs to which mic, record and tap one of the mics with a finger. Its bar jumps.\n\n" +
                "Android lets only one app really record at a time. The others keep \"recording\" but get " +
                "silence. The \"Recording now\" list shows who is recording and who is being silenced. Voice assistants " +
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
                detail = "Apps will record from $route.",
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
                when {
                    state.recordsBothMics -> "the unit's two mics at once"
                    // The switch position is all that is known; not every unit follows it.
                    state.isBackMic == true -> "the unit's mic (set to external)"
                    state.isBackMic == false -> "the unit's mic (set to internal)"
                    else -> "the unit's mic"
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
        // Nothing to choose from while there is only the unit's own input.
        if (state.inputs.size > 1) {
            Text("Listen to", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                InputChip("What apps get", state.testInputId == null, !state.isTesting) { viewModel.selectTestInput(null) }
                state.inputs.forEach { input ->
                    InputChip(input.name, state.testInputId == input.device.id, !state.isTesting) {
                        viewModel.selectTestInput(input.device.id)
                    }
                }
            }
        }

        Button(onClick = ::startTest, enabled = !state.isTesting && state.playingMic == null) {
            Icon(Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (state.isTesting) "Listening..." else "Record 4 s", maxLines = 1)
        }
        Note(if (state.isTesting) "Say something." else "Records what you say and shows which mic picks it up.")

        if (state.isTesting) {
            state.levels.forEachIndexed { index, level ->
                MicLevelRow(micName(index, state.levels.size), level, detail = null)
            }
        } else {
            val mics = state.testResult?.mics.orEmpty().takeIf { state.testResult?.wasSilenced == false }.orEmpty()
            mics.forEachIndexed { index, mic ->
                MicLevelRow(micName(index, mics.size), mic.peak, mic.describe(), mic.verdict == RecordedMic.Verdict.HEARD) {
                    PlayButton(isPlaying = state.playingMic == index) { viewModel.togglePlayback(index) }
                }
            }
        }
        if (wasDenied) Note("Allow microphone access for FYT++ to run the test.", tone = StatusTone.WARNING)
        if (state.hasPlaybackFailed) Note("Couldn't play it back. Try again in a moment.", tone = StatusTone.WARNING)
        state.testResult?.let { TestResultNote(it, state) }
    }
}

/** The unit's two mics can't be told apart from here, so they only get a number. */
private fun micName(index: Int, count: Int): String = if (count > 1) "Mic ${index + 1}" else "Mic"

private fun RecordedMic.describe(): String {
    val db = MicMeter.toDb(peak).roundToInt()
    return when (verdict) {
        RecordedMic.Verdict.HEARD -> "Heard you. Loudest point $db dB."
        RecordedMic.Verdict.FAINT -> "Only very quiet sound ($db dB). Speak up or get closer."
        RecordedMic.Verdict.NOTHING -> "Heard nothing ($db dB). Not connected, or not used by this unit."
    }
}

/** One mic of the test: its name, how loud it is and, once finished, what it heard. */
@Composable
private fun MicLevelRow(
    name: String,
    level: Float,
    detail: String?,
    isHeard: Boolean = false,
    action: @Composable () -> Unit = {}
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            LinearProgressIndicator(
                progress = { MicMeter.barPosition(level) },
                modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)),
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                drawStopIndicator = {}
            )
            if (detail != null) Note(detail, tone = if (isHeard) StatusTone.ACTIVE else StatusTone.NEUTRAL)
        }
        action()
    }
}

@Composable
private fun PlayButton(isPlaying: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.padding(start = 16.dp)) {
        Icon(
            if (isPlaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
            contentDescription = null,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(if (isPlaying) "Stop" else "Play back", maxLines = 1)
    }
}

@Composable
private fun InputChip(label: String, isSelected: Boolean, isEnabled: Boolean, onClick: () -> Unit) {
    FilterChip(selected = isSelected, onClick = onClick, enabled = isEnabled, label = { Text(label) })
}

/** Why a test has nothing to show, if it doesn't. */
@Composable
private fun TestResultNote(result: MicTestResult, state: MicUiState) {
    when {
        result.error != null -> Note(result.error, tone = StatusTone.WARNING)
        result.wasSilenced -> {
            val holders = state.recorders.filter { !it.isSilenced && it.app?.isSelf != true }
            val who = holders.mapNotNull { it.app?.label }.distinct().joinToString(" and ")
            Note(
                "Blocked: Android gave this test silence because " +
                    (if (who.isNotEmpty()) who else "another app") + " has the mic.",
                tone = StatusTone.WARNING
            )
        }
    }
}
