package de.marcely.fytplusplus.ui.features.soundchip

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.QuestionMark
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.events.AppEvent
import de.marcely.fytplusplus.soundchip.SoundChipState
import de.marcely.fytplusplus.soundchip.SoundChipState.Phase
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.SectionLabel
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.components.color
import de.marcely.fytplusplus.ui.events.tone
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.FeatureToggle
import de.marcely.fytplusplus.ui.features.Privilege
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

object SoundChipFeature : Feature {
    override val id = "dead_sound_fix"
    override val title: String get() = str(R.string.sound_chip_dead_sound_fix)
    override val description: String get() =
        str(R.string.sound_chip_brings_sound_back_by_itself)
    override val icon: ImageVector = Icons.Rounded.HealthAndSafety
    override val category = FeatureCategory.STABILITY
    override val requires = Privilege.ROOT

    @Composable
    override fun state(): FeatureState {
        val viewModel: SoundChipViewModel = viewModel()
        val isEnabled by viewModel.isEnabled.collectAsStateWithLifecycle()
        val chip by viewModel.chip.collectAsStateWithLifecycle()
        val isAbsent by viewModel.isAbsent.collectAsStateWithLifecycle()
        val toggle = FeatureToggle(isEnabled, viewModel::setEnabled, isSupported = !isAbsent)
        if (!isEnabled) return FeatureState(stringResource(R.string.common_off), toggle = toggle)
        val (text, tone) = when (chip.phase) {
            Phase.CHECKING, Phase.SUSPICIOUS -> stringResource(R.string.common_checking) to StatusTone.NEUTRAL
            Phase.WORKING -> stringResource(R.string.sound_chip_sound_chip_works) to StatusTone.ACTIVE
            Phase.PAUSED -> stringResource(R.string.common_waiting_car) to StatusTone.NEUTRAL
            Phase.DROPPED -> stringResource(R.string.sound_chip_sound_chip_stopped) to StatusTone.ERROR
            Phase.REPAIRING -> stringResource(R.string.sound_chip_bringing_sound_back) to StatusTone.ACTIVE
            Phase.UNREADABLE -> stringResource(R.string.sound_chip_cant_read_sound_chip) to StatusTone.WARNING
            Phase.UNFAMILIAR -> stringResource(R.string.sound_chip_not_seen_working_yet) to StatusTone.WARNING
            Phase.UNSUPPORTED -> stringResource(R.string.common_not_supported) to StatusTone.UNSUPPORTED
        }
        return FeatureState(text, tone, toggle)
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: SoundChipViewModel = viewModel()
        val isEnabled by viewModel.isEnabled.collectAsStateWithLifecycle()
        val chip by viewModel.chip.collectAsStateWithLifecycle()
        val history by viewModel.history.collectAsStateWithLifecycle()

        if (isUnlocked) {
            // The chip is read while the page is in front, switched on or not.
            LifecycleResumeEffect(Unit) {
                viewModel.setPageOpen(true)
                onPauseOrDispose { viewModel.setPageOpen(false) }
            }
            val look = look(chip, isEnabled)
            StatusCard(title = look.title, text = look.text, tone = look.tone, icon = look.icon, isBusy = look.isBusy) {
                if (chip.phase == Phase.WORKING) Reading(chip)
                if (chip.phase == Phase.UNREADABLE) chip.problem?.let { Note(stringResource(R.string.sound_chip_answer, it)) }
            }
        }

        SectionLabel(stringResource(R.string.sound_chip_recent))
        SettingsCard {
            if (history.isEmpty()) {
                Note(if (isEnabled) stringResource(R.string.sound_chip_nothing_happened_so_far) else stringResource(R.string.sound_chip_nothing_recorded_while_this_off))
            }
            history.forEach { HistoryRow(it) }
        }

        HelpSection(
            stringResource(R.string.sound_chip_why_sound_disappears) to
                stringResource(R.string.sound_chip_everything_you_hear_passes_one),
            stringResource(R.string.common_what_this_does) to
                stringResource(R.string.sound_chip_fyt_plus_plus_looks_at),
            stringResource(R.string.sound_chip_limits) to
                stringResource(R.string.sound_chip_only_units_ak7739_sound_chip)
        )
    }

    private class Look(
        val icon: ImageVector,
        val title: String,
        val text: String,
        val tone: StatusTone,
        val isBusy: Boolean = false
    )

    private fun look(chip: SoundChipState, isEnabled: Boolean): Look = when (chip.phase) {
        Phase.CHECKING -> Look(Icons.Rounded.HourglassEmpty, str(R.string.sound_chip_checking_sound_chip), str(R.string.common_one_moment), StatusTone.NEUTRAL, isBusy = true)
        Phase.WORKING -> Look(
            Icons.AutoMirrored.Rounded.VolumeUp, str(R.string.sound_chip_sound_chip_works_2),
            if (chip.isSoundReturning) str(R.string.sound_chip_was_repaired_sound_back_few) else str(R.string.sound_chip_has_all_settings),
            StatusTone.ACTIVE
        )
        Phase.SUSPICIOUS -> Look(
            Icons.Rounded.HourglassEmpty, str(R.string.sound_chip_something_off), str(R.string.sound_chip_making_sure_before_doing_anything), StatusTone.NEUTRAL, isBusy = true
        )
        Phase.DROPPED -> Look(
            Icons.AutoMirrored.Rounded.VolumeOff, str(R.string.sound_chip_sound_chip_stopped_2),
            when {
                !isEnabled -> str(R.string.sound_chip_there_no_sound_now_switch)
                chip.hasGivenUp -> str(R.string.sound_chip_repairing_didnt_last_restart_head)
                else -> str(R.string.sound_chip_repaired_moment)
            },
            StatusTone.ERROR
        )
        Phase.REPAIRING -> Look(
            Icons.Rounded.Build, str(R.string.sound_chip_bringing_sound_back_2), str(R.string.sound_chip_this_takes_about_10_seconds), StatusTone.NEUTRAL, isBusy = true
        )
        Phase.PAUSED -> Look(
            Icons.Rounded.Pause, str(R.string.sound_chip_waiting), str(R.string.sound_chip_chip_only_checked_while_car), StatusTone.NEUTRAL
        )
        Phase.UNREADABLE -> Look(
            Icons.Rounded.QuestionMark, str(R.string.sound_chip_cant_read_sound_chip), str(R.string.sound_chip_keeps_trying_check_root_access),
            StatusTone.WARNING
        )
        Phase.UNFAMILIAR -> Look(
            Icons.Rounded.QuestionMark, str(R.string.sound_chip_not_seen_working_yet),
            str(R.string.sound_chip_if_there_no_sound_restart),
            StatusTone.WARNING
        )
        Phase.UNSUPPORTED -> Look(
            Icons.Rounded.Block, str(R.string.common_not_supported), str(R.string.sound_chip_this_unit_doesnt_have_ak7739), StatusTone.UNSUPPORTED
        )
    }

    /** Optical rate and age of the latest answer. */
    @Composable
    private fun Reading(chip: SoundChipState) {
        val now by produceState(SystemClock.elapsedRealtime()) {
            while (true) {
                value = SystemClock.elapsedRealtime()
                delay(1_000)
            }
        }
        val seconds = ((now - chip.readAt) / 1000).coerceAtLeast(0)
        val age = if (seconds < 2) stringResource(R.string.common_just_now) else stringResource(R.string.sound_chip_ago, seconds)
        Note(listOfNotNull(chip.opticalKhz?.let { stringResource(R.string.sound_chip_optical_output_khz, it) }, stringResource(R.string.sound_chip_checked, age)).joinToString(" · "))
    }

    @Composable
    private fun HistoryRow(event: AppEvent) {
        Row(modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(event.level.tone.color()))
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                val times = if (event.count > 1) pluralStringResource(R.plurals.sound_chip_times, event.count, event.count) else ""
                Text(event.title + times, style = MaterialTheme.typography.bodyMedium)
                // The raw values behind it are only of interest in the Events tab.
                event.detail?.let { Note(it.substringBefore(" (")) }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Note(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(event.lastAt)))
        }
    }
}
