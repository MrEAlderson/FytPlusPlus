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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.R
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
import de.marcely.fytplusplus.util.str
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

/** Switch and status of [de.marcely.fytplusplus.deepsleep.DeepSleepHook]. */
object DeepSleepFeature : Feature {
    override val id = "deep_sleep"
    override val title: String get() = str(R.string.deep_sleep_real_sleep_experimental)
    override val description: String get() = str(R.string.deep_sleep_saves_car_battery_lets_head)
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
        val facts = ui.facts ?: return FeatureState(stringResource(R.string.common_checking))
        val look = look(SleepVerdict.of(facts), facts)
        return FeatureState(if (facts.isOn) stringResource(R.string.deep_sleep_on, look.short) else stringResource(R.string.deep_sleep_off, look.short), look.tone)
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
            StatusCard(stringResource(R.string.deep_sleep_checking_this_unit), stringResource(R.string.common_one_moment), StatusTone.NEUTRAL, icon = Icons.Rounded.HourglassEmpty, isBusy = true)
        } else {
            val look = look(SleepVerdict.of(facts), facts)
            StatusCard(look.title, look.text, look.tone, icon = look.icon, steps = look.steps)
        }

        SettingsCard {
            SwitchRow(
                title = stringResource(R.string.deep_sleep_let_unit_really_sleep),
                description = stringResource(R.string.deep_sleep_starts_one_minute_after_unit),
                isChecked = facts?.isOn == true,
                isEnabled = isUnlocked && facts != null && !ui.isBusy,
                onCheckedChange = { if (it) isAsking = true else viewModel.setOn(false) }
            )
            ui.error?.let { Notice(stringResource(R.string.common_didnt_work), it, tone = StatusTone.ERROR) }
        }

        SectionLabel(stringResource(R.string.deep_sleep_asleep_while_parked))
        SettingsCard {
            val measured = facts?.records.orEmpty().filter { !it.isRestart }
            ShareRow(stringResource(R.string.deep_sleep_without_real_sleep), measured.firstOrNull(SleepStore::isBaseline), MaterialTheme.colorScheme.error)
            ShareRow(stringResource(R.string.deep_sleep_real_sleep), measured.firstOrNull { it.wasReleased }, MaterialTheme.colorScheme.primary)
            Note(
                stringResource(R.string.deep_sleep_since_last_start_ago_processor, formatDuration(ui.startedMs), formatDuration(ui.startSleptMs))
            )
        }

        SectionLabel(stringResource(R.string.deep_sleep_recently_parked))
        SettingsCard {
            val records = facts?.records.orEmpty().take(MAX_HISTORY)
            if (records.isEmpty()) Note(stringResource(R.string.deep_sleep_nothing_measured_yet_every_time))
            records.forEach { HistoryRow(it) }
        }

        HelpSection(
            stringResource(R.string.deep_sleep_why_units_stay_awake) to
                stringResource(R.string.deep_sleep_when_you_switch_car_off),
            stringResource(R.string.common_what_this_does) to
                stringResource(R.string.deep_sleep_releases_exactly_lock_while_unit),
            stringResource(R.string.deep_sleep_percentages) to
                stringResource(R.string.deep_sleep_they_are_measured_show_how),
            stringResource(R.string.deep_sleep_if_doesnt_wake_up) to
                stringResource(R.string.deep_sleep_if_unit_has_start_anew)
        )

        if (isAsking) {
            AlertDialog(
                onDismissRequest = { isAsking = false },
                icon = { Icon(icon, contentDescription = null) },
                title = { Text(stringResource(R.string.deep_sleep_switch_real_sleep)) },
                text = {
                    Text(
                        stringResource(R.string.deep_sleep_this_new_depends_hardware_waking)
                    )
                },
                confirmButton = {
                    Button(onClick = { isAsking = false; viewModel.setOn(true) }) { Text(stringResource(R.string.deep_sleep_switch)) }
                },
                dismissButton = { TextButton(onClick = { isAsking = false }) { Text(stringResource(R.string.common_cancel)) } }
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
        val held = facts.locks?.firmwareHeldMs?.takeIf { it >= 60_000 }?.let { str(R.string.deep_sleep_has_been_held_now, formatDuration(it)) }.orEmpty()
        return when (verdict) {
            SleepVerdict.PROBLEM_LIKELY -> Look(
                Icons.Rounded.BatteryAlert, str(R.string.deep_sleep_this_unit_has_problem), str(R.string.deep_sleep_this_unit_has_problem_2),
                str(R.string.deep_sleep_firmware_keeps_processor_awake_also, held), StatusTone.WARNING
            )
            SleepVerdict.PROBLEM_CONFIRMED -> Look(
                Icons.Rounded.BatteryAlert, str(R.string.deep_sleep_stays_awake_while_parked), str(R.string.deep_sleep_stays_awake_while_parked_2),
                str(R.string.deep_sleep_because_firmware_keeps_awake, alone?.let(::summary), held), StatusTone.WARNING
            )
            SleepVerdict.OTHER_CAUSE -> Look(
                Icons.Rounded.QuestionMark, str(R.string.deep_sleep_something_else_keeps_awake), str(R.string.deep_sleep_something_else_keeps_awake_2),
                str(R.string.deep_sleep_firmwares_lock_isnt_reason_so, alone?.let(::summary)) +
                    blockers(alone), StatusTone.WARNING
            )
            SleepVerdict.NO_PROBLEM -> Look(
                Icons.Rounded.CheckCircle, str(R.string.deep_sleep_not_needed), str(R.string.deep_sleep_you_dont_need_this),
                alone?.let { str(R.string.deep_sleep_this_unit_sleeps_by_itself, summary(it)) }
                    ?: str(R.string.deep_sleep_firmware_doesnt_hold_lock_keeps),
                StatusTone.ACTIVE
            )
            SleepVerdict.UNKNOWN -> Look(
                Icons.Rounded.QuestionMark, str(R.string.deep_sleep_couldnt_check), str(R.string.deep_sleep_couldnt_check_this_unit),
                str(R.string.deep_sleep_fyt_plus_plus_needs_root)
            )
            SleepVerdict.TRIPPED -> Look(
                Icons.Rounded.Shield, str(R.string.deep_sleep_switched_off_safety), str(R.string.deep_sleep_switched_off_safety_2),
                str(R.string.deep_sleep_unit_started_anew_instead_waking), StatusTone.WARNING
            )
            SleepVerdict.MODULE_INACTIVE -> Look(
                Icons.Rounded.Extension, str(R.string.deep_sleep_not_active_yet), str(R.string.common_not_active_yet),
                str(R.string.deep_sleep_part_fyt_plus_plus_runs), StatusTone.WARNING,
                vectorSteps("com.syu.ms")
            )
            SleepVerdict.UNSUPPORTED -> Look(
                Icons.Rounded.Block, str(R.string.deep_sleep_not_supported), str(R.string.common_not_supported),
                str(R.string.deep_sleep_this_firmware_works_differently_so),
                StatusTone.UNSUPPORTED
            )
            SleepVerdict.WAITING -> Look(
                Icons.Rounded.LocalParking, str(R.string.deep_sleep_park_once_see_result), str(R.string.deep_sleep_ready_park_once),
                str(R.string.deep_sleep_switch_car_off_15_minutes)
            )
            SleepVerdict.HELPED -> Look(
                Icons.Rounded.CheckCircle, str(R.string.deep_sleep_works), str(R.string.deep_sleep_works_2),
                "${latest?.let(::summary)}." + alone?.let { str(R.string.deep_sleep_without_real_sleep_was, percent(it)) }.orEmpty(),
                StatusTone.ACTIVE
            )
            SleepVerdict.HELPED_PARTLY -> Look(
                Icons.Rounded.Bedtime, str(R.string.deep_sleep_helps_little), str(R.string.deep_sleep_helps_little_2),
                str(R.string.deep_sleep_something_else_wakes_up_at, latest?.let(::summary)) + blockers(latest)
            )
            SleepVerdict.NOT_HELPING -> Look(
                Icons.Rounded.BatteryAlert, str(R.string.deep_sleep_doesnt_help_yet), str(R.string.deep_sleep_doesnt_help_yet_2),
                str(R.string.deep_sleep_something_else_kept_processor_awake, latest?.let(::summary)) +
                    blockers(latest), StatusTone.WARNING
            )
            SleepVerdict.NOT_RELEASED -> Look(
                Icons.Rounded.QuestionMark, str(R.string.deep_sleep_had_no_effect_last_time), str(R.string.deep_sleep_no_effect_last_time),
                str(R.string.deep_sleep_normal_if_only_display_was), StatusTone.WARNING
            )
        }
    }

    /** "Last time it was parked for 8 h 12 min and slept 97% of it" */
    private fun summary(record: SleepRecord) =
        str(R.string.deep_sleep_last_time_was_parked_slept, formatDuration(record.durationMs), percent(record))

    private fun blockers(record: SleepRecord?): String =
        record?.blockers?.takeIf { it.isNotEmpty() }?.let { str(R.string.deep_sleep_also_held, it.joinToString()) }.orEmpty()

    private fun percent(record: SleepRecord) = "${(record.share * 100).roundToInt()}%"

    /** The latest measurement as a bar. */
    @Composable
    private fun ShareRow(label: String, record: SleepRecord?, color: Color) {
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(
                    record?.let(::percent) ?: stringResource(R.string.deep_sleep_not_measured_yet),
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
            record?.let { Note(stringResource(R.string.deep_sleep_asleep_parked, formatDuration(it.sleptMs), formatDuration(it.durationMs))) }
        }
    }

    @Composable
    private fun HistoryRow(record: SleepRecord) {
        val scheme = MaterialTheme.colorScheme
        val (color, title, detail) = when {
            record.isRestart -> Triple(
                if (RestartCause.of(record.durationMs) == RestartCause.POWER_CUT) scheme.outline else scheme.error,
                stringResource(R.string.deep_sleep_full_start_after, formatDuration(record.durationMs)),
                when (RestartCause.of(record.durationMs)) {
                    RestartCause.POWER_CUT -> stringResource(R.string.deep_sleep_normal_after_about_3_days)
                    RestartCause.SUSPICIOUS -> stringResource(R.string.deep_sleep_lost_power_or_didnt_wake)
                    RestartCause.UNCLEAR -> stringResource(R.string.deep_sleep_earlier_than_usual_3_days)
                }
            )
            else -> Triple(
                if (record.share >= SleepVerdict.GOOD_SHARE) scheme.primary else scheme.error,
                stringResource(R.string.deep_sleep_slept, percent(record), formatDuration(record.durationMs)),
                if (record.wasReleased) stringResource(R.string.deep_sleep_real_sleep) else stringResource(R.string.deep_sleep_without_real_sleep)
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
        days > 0 -> if (hours % 24 > 0) str(R.string.deep_sleep_d_h, days, hours % 24) else str(R.string.deep_sleep_d, days)
        hours > 0 -> if (minutes % 60 > 0) str(R.string.deep_sleep_h_min, hours, minutes % 60) else str(R.string.deep_sleep_h, hours)
        else -> str(R.string.deep_sleep_min, minutes)
    }
}
