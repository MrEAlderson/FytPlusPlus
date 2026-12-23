package de.marcely.fytplusplus.ui.features.deepsleep

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.LocalParking
import androidx.compose.material.icons.rounded.QuestionMark
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.deepsleep.RestartCause
import de.marcely.fytplusplus.deepsleep.SleepFacts
import de.marcely.fytplusplus.deepsleep.SleepRecord
import de.marcely.fytplusplus.deepsleep.SleepStore
import de.marcely.fytplusplus.deepsleep.SleepVerdict
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.Notice
import de.marcely.fytplusplus.ui.components.SectionLabel
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.components.SwitchRow
import de.marcely.fytplusplus.ui.components.vectorSteps
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.Privilege
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

/** Switch and status of [de.marcely.fytplusplus.deepsleep.DeepSleepHook]. */
object DeepSleepFeature : Feature {
    override val id = "deep_sleep"
    override val title = "Real sleep (experimental)"
    override val description = "Saves the car battery: lets the head unit really sleep while the car is parked."
    override val icon: ImageVector = Icons.Rounded.Bedtime
    override val category = FeatureCategory.DEVELOPER
    override val requires = Privilege.ROOT
    override val isSubpage = true

    @Composable
    override fun state(): FeatureState {
        val viewModel: DeepSleepViewModel = viewModel()
        val ui by viewModel.uiState.collectAsStateWithLifecycle()
        LifecycleResumeEffect(Unit) {
            viewModel.refresh()
            onPauseOrDispose { }
        }
        val facts = ui.facts ?: return FeatureState("Checking...")
        val look = look(SleepVerdict.of(facts), facts)
        return FeatureState(if (facts.isOn) "On: ${look.short}" else "Off: ${look.short}", look.tone)
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: DeepSleepViewModel = viewModel()
        val ui by viewModel.uiState.collectAsStateWithLifecycle()
        var isAsking by rememberSaveable { mutableStateOf(false) }
        LifecycleResumeEffect(Unit) {
            viewModel.refresh()
            onPauseOrDispose { }
        }

        val facts = ui.facts
        if (facts == null) {
            StatusCard("Checking this unit", "One moment.", StatusTone.NEUTRAL, icon = Icons.Rounded.HourglassEmpty, isBusy = true)
        } else {
            val look = look(SleepVerdict.of(facts), facts)
            StatusCard(look.title, look.text, look.tone, icon = look.icon, steps = look.steps)
        }

        SettingsCard {
            SwitchRow(
                title = "Let the unit really sleep",
                description = "Starts one minute after the unit goes to sleep and ends when the display turns on.",
                isChecked = facts?.isOn == true,
                isEnabled = isUnlocked && facts != null && !ui.isBusy,
                onCheckedChange = { if (it) isAsking = true else viewModel.setOn(false) }
            )
            ui.error?.let { Notice("That didn't work", it, tone = StatusTone.ERROR) }
        }

        SectionLabel("Asleep while parked")
        SettingsCard {
            val measured = facts?.records.orEmpty().filter { !it.isRestart }
            ShareRow("Without real sleep", measured.firstOrNull(SleepStore::isBaseline), MaterialTheme.colorScheme.error)
            ShareRow("With real sleep", measured.firstOrNull { it.wasReleased }, MaterialTheme.colorScheme.primary)
            Note(
                "Since the last start ${formatDuration(ui.startedMs)} ago, the processor slept " +
                    "${formatDuration(ui.startSleptMs)} in total."
            )
        }

        SectionLabel("Recently parked")
        SettingsCard {
            val records = facts?.records.orEmpty().take(MAX_HISTORY)
            if (records.isEmpty()) Note("Nothing measured yet. Every time the unit is off for 10 minutes or more is listed here.")
            records.forEach { HistoryRow(it) }
        }

        HelpSection(
            "Why units stay awake" to
                "When you switch the car off, the display, Wi-Fi, Bluetooth and GPS go off. But the firmware's main " +
                "service (com.syu.ms) keeps the processor awake until the power is cut after about 3 days.",
            "What this does" to
                "It releases exactly that lock while the unit is parked. Nothing is changed permanently: switched " +
                "off, the firmware behaves as before. It needs FYT++ active in the Vector (LSPosed) manager for " +
                "com.syu.ms.",
            "The percentages" to
                "They are measured and show how long the processor slept, not how much current the unit draws.",
            "If it doesn't wake up" to
                "If the unit has to start anew within a day of being parked, real sleep switches itself off. A full " +
                "start after about 3 days is normal and can't be avoided this way."
        )

        if (isAsking) {
            AlertDialog(
                onDismissRequest = { isAsking = false },
                icon = { Icon(icon, contentDescription = null) },
                title = { Text("Switch on real sleep?") },
                text = {
                    Text(
                        "This is new and depends on the hardware waking up properly. Please try it at home first: " +
                            "switch the car off for 15 minutes, then on again.\n\n" +
                            "If the display stays black, restart the unit with its reset button. Real sleep then " +
                            "switches itself off."
                    )
                },
                confirmButton = {
                    Button(onClick = { isAsking = false; viewModel.setOn(true) }) { Text("Switch on") }
                },
                dismissButton = { TextButton(onClick = { isAsking = false }) { Text("Cancel") } }
            )
        }
    }

    /** @param short for the list, after "On: " or "Off: " */
    private class Look(
        val icon: ImageVector,
        val short: String,
        val title: String,
        val text: String,
        val tone: StatusTone = StatusTone.NEUTRAL,
        val steps: List<String> = emptyList()
    )

    private fun look(verdict: SleepVerdict, facts: SleepFacts): Look {
        val measured = facts.records.filter { !it.isRestart }
        val alone = measured.firstOrNull(SleepStore::isBaseline)
        val latest = measured.firstOrNull()
        val held = facts.locks?.firmwareHeldMs?.takeIf { it >= 60_000 }?.let { " It has been held for ${formatDuration(it)} now." }.orEmpty()
        return when (verdict) {
            SleepVerdict.PROBLEM_LIKELY -> Look(
                Icons.Rounded.BatteryAlert, "this unit has the problem", "This unit has the problem",
                "The firmware keeps the processor awake, also while parked.$held", StatusTone.WARNING
            )
            SleepVerdict.PROBLEM_CONFIRMED -> Look(
                Icons.Rounded.BatteryAlert, "stays awake while parked", "It stays awake while parked",
                "${alone?.let(::summary)}, because the firmware keeps it awake.$held", StatusTone.WARNING
            )
            SleepVerdict.OTHER_CAUSE -> Look(
                Icons.Rounded.QuestionMark, "something else keeps it awake", "Something else keeps it awake",
                "${alone?.let(::summary)}. The firmware's lock isn't the reason, so real sleep won't help." +
                    blockers(alone), StatusTone.WARNING
            )
            SleepVerdict.NO_PROBLEM -> Look(
                Icons.Rounded.CheckCircle, "not needed", "You don't need this",
                alone?.let { "This unit sleeps by itself. ${summary(it)}." }
                    ?: "The firmware doesn't hold the lock that keeps other units awake.",
                StatusTone.ACTIVE
            )
            SleepVerdict.UNKNOWN -> Look(
                Icons.Rounded.QuestionMark, "couldn't check", "Couldn't check this unit",
                "FYT++ needs root access to see what keeps the processor awake."
            )
            SleepVerdict.TRIPPED -> Look(
                Icons.Rounded.Shield, "switched off for safety", "Switched off for safety",
                "The unit started anew instead of waking up. You can try again, but if it happens twice, please " +
                    "leave this off.", StatusTone.WARNING
            )
            SleepVerdict.MODULE_INACTIVE -> Look(
                Icons.Rounded.Extension, "not active yet", "Not active yet",
                "Part of FYT++ runs inside the firmware and has to be set up once:", StatusTone.WARNING,
                vectorSteps("com.syu.ms")
            )
            SleepVerdict.UNSUPPORTED -> Look(
                Icons.Rounded.Block, "not supported", "Not supported",
                "This firmware works differently, so there is nothing to do here. You can switch this off again.",
                StatusTone.UNSUPPORTED
            )
            SleepVerdict.WAITING -> Look(
                Icons.Rounded.LocalParking, "park once to see the result", "Ready: park it once",
                "Switch the car off for 15 minutes or more. The result is shown here afterwards."
            )
            SleepVerdict.HELPED -> Look(
                Icons.Rounded.CheckCircle, "it works", "It works",
                "${latest?.let(::summary)}." + alone?.let { " Without real sleep it was ${percent(it)}." }.orEmpty(),
                StatusTone.ACTIVE
            )
            SleepVerdict.HELPED_PARTLY -> Look(
                Icons.Rounded.Bedtime, "helps a little", "It helps a little",
                "${latest?.let(::summary)}. Something else wakes it up at times." + blockers(latest)
            )
            SleepVerdict.NOT_HELPING -> Look(
                Icons.Rounded.BatteryAlert, "doesn't help yet", "It doesn't help yet",
                "Something else kept the processor awake. ${latest?.let(::summary)}." +
                    blockers(latest), StatusTone.WARNING
            )
            SleepVerdict.NOT_RELEASED -> Look(
                Icons.Rounded.QuestionMark, "had no effect last time", "No effect last time",
                "That is normal if only the display was off while the car was still on.", StatusTone.WARNING
            )
        }
    }

    /** "Last time it was parked for 8 h 12 min and slept 97% of it" */
    private fun summary(record: SleepRecord) =
        "Last time it was parked for ${formatDuration(record.durationMs)} and slept ${percent(record)} of it"

    private fun blockers(record: SleepRecord?): String =
        record?.blockers?.takeIf { it.isNotEmpty() }?.let { " Also held: ${it.joinToString()}." }.orEmpty()

    private fun percent(record: SleepRecord) = "${(record.share * 100).roundToInt()}%"

    /** The latest measurement as a bar. */
    @Composable
    private fun ShareRow(label: String, record: SleepRecord?, color: Color) {
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(
                    record?.let(::percent) ?: "Not measured yet",
                    style = if (record != null) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodySmall,
                    fontWeight = if (record != null) FontWeight.Bold else FontWeight.Normal,
                    color = if (record != null) color else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            LinearProgressIndicator(
                progress = { record?.share ?: 0f },
                modifier = Modifier.fillMaxWidth().height(8.dp),
                color = color,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                strokeCap = StrokeCap.Round,
                drawStopIndicator = {}
            )
            record?.let { Note("${formatDuration(it.sleptMs)} asleep of ${formatDuration(it.durationMs)} parked") }
        }
    }

    @Composable
    private fun HistoryRow(record: SleepRecord) {
        val scheme = MaterialTheme.colorScheme
        val (color, title, detail) = when {
            record.isRestart -> Triple(
                if (RestartCause.of(record.durationMs) == RestartCause.POWER_CUT) scheme.outline else scheme.error,
                "Full start after ${formatDuration(record.durationMs)}",
                when (RestartCause.of(record.durationMs)) {
                    RestartCause.POWER_CUT -> "Normal after about 3 days"
                    RestartCause.SUSPICIOUS -> "It lost its power or didn't wake up"
                    RestartCause.UNCLEAR -> "Earlier than the usual 3 days"
                }
            )
            else -> Triple(
                if (record.share >= SleepVerdict.GOOD_SHARE) scheme.primary else scheme.error,
                "Slept ${percent(record)} of ${formatDuration(record.durationMs)}",
                if (record.wasReleased) "With real sleep" else "Without real sleep"
            )
        }
        Row(modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(color))
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyMedium)
                Note(detail)
            }
            Spacer(modifier = Modifier.width(12.dp))
            Note(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(record.endedAt)))
        }
    }

    private const val MAX_HISTORY = 6
}

/** The two largest units, e.g. "1 d 23 h", "8 h 12 min" or "0 min". */
internal fun formatDuration(ms: Long): String {
    val minutes = ms.coerceAtLeast(0) / 60_000
    val hours = minutes / 60
    val days = hours / 24
    return when {
        days > 0 -> if (hours % 24 > 0) "$days d ${hours % 24} h" else "$days d"
        hours > 0 -> if (minutes % 60 > 0) "$hours h ${minutes % 60} min" else "$hours h"
        else -> "$minutes min"
    }
}
