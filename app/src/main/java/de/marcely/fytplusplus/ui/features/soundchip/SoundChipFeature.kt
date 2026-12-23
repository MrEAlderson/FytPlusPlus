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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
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
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

object SoundChipFeature : Feature {
    override val id = "dead_sound_fix"
    override val title = "Dead sound fix"
    override val description =
        "Brings the sound back by itself when it disappears, for example after starting the engine."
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
        if (!isEnabled) return FeatureState("Off", toggle = toggle)
        val (text, tone) = when (chip.phase) {
            Phase.CHECKING, Phase.SUSPICIOUS -> "Checking..." to StatusTone.NEUTRAL
            Phase.WORKING -> "Sound chip works" to StatusTone.ACTIVE
            Phase.PAUSED -> "Waiting for the car" to StatusTone.NEUTRAL
            Phase.DROPPED -> "Sound chip stopped" to StatusTone.ERROR
            Phase.REPAIRING -> "Bringing the sound back..." to StatusTone.ACTIVE
            Phase.UNREADABLE -> "Can't read the sound chip" to StatusTone.WARNING
            Phase.UNFAMILIAR -> "Not seen working yet" to StatusTone.WARNING
            Phase.UNSUPPORTED -> "Not supported" to StatusTone.UNSUPPORTED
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
                if (chip.phase == Phase.UNREADABLE) chip.problem?.let { Note("Answer: $it") }
            }
        }

        SectionLabel("Recent")
        SettingsCard {
            if (history.isEmpty()) {
                Note(if (isEnabled) "Nothing happened so far." else "Nothing is recorded while this is off.")
            }
            history.forEach { HistoryRow(it) }
        }

        HelpSection(
            "Why the sound disappears" to
                "Everything you hear passes one chip in the head unit. When the power dips for a moment, typically " +
                "while the engine starts, this chip can lose its settings. The firmware doesn't notice, so it stays " +
                "silent until the next restart.",
            "What this does" to
                "FYT++ looks at the chip every 3 seconds while the car is on. If its settings are gone for more than " +
                "4 seconds, it tells the firmware to set the chip up again. About 10 seconds later the sound is back, " +
                "with your volume and sound settings as they were.",
            "Limits" to
                "• Only for units with the AK7739 sound chip.\n" +
                "• It has to see the chip working once first, and again after a firmware update.\n" +
                "• After 3 repairs within 10 minutes it stops until the next start of the car.\n" +
                "• It can't notice when only the amplifier loses the optical signal.\n" +
                "• FYT++ only reads from the chip and never changes it itself."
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
        Phase.CHECKING -> Look(Icons.Rounded.HourglassEmpty, "Checking the sound chip", "One moment.", StatusTone.NEUTRAL, isBusy = true)
        Phase.WORKING -> Look(
            Icons.AutoMirrored.Rounded.VolumeUp, "The sound chip works",
            if (chip.isSoundReturning) "It was repaired. The sound is back in a few seconds." else "It has all its settings.",
            StatusTone.ACTIVE
        )
        Phase.SUSPICIOUS -> Look(
            Icons.Rounded.HourglassEmpty, "Something is off", "Making sure before doing anything.", StatusTone.NEUTRAL, isBusy = true
        )
        Phase.DROPPED -> Look(
            Icons.AutoMirrored.Rounded.VolumeOff, "The sound chip stopped",
            when {
                !isEnabled -> "There is no sound now. Switch this on to bring it back."
                chip.hasGivenUp -> "Repairing it didn't last. Restart the head unit to get the sound back."
                else -> "It is repaired in a moment."
            },
            StatusTone.ERROR
        )
        Phase.REPAIRING -> Look(
            Icons.Rounded.Build, "Bringing the sound back", "This takes about 10 seconds.", StatusTone.NEUTRAL, isBusy = true
        )
        Phase.PAUSED -> Look(
            Icons.Rounded.Pause, "Waiting", "The chip is only checked while the car and the display are on.", StatusTone.NEUTRAL
        )
        Phase.UNREADABLE -> Look(
            Icons.Rounded.QuestionMark, "Can't read the sound chip", "It keeps trying. Check that root access is still granted.",
            StatusTone.WARNING
        )
        Phase.UNFAMILIAR -> Look(
            Icons.Rounded.QuestionMark, "Not seen working yet",
            "If there is no sound, restart the head unit once. If there is sound, this firmware uses other settings " +
                "and can't be watched.",
            StatusTone.WARNING
        )
        Phase.UNSUPPORTED -> Look(
            Icons.Rounded.Block, "Not supported", "This unit doesn't have an AK7739 sound chip.", StatusTone.UNSUPPORTED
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
        val age = if (seconds < 2) "just now" else "$seconds s ago"
        Note(listOfNotNull(chip.opticalKhz?.let { "Optical output $it kHz" }, "checked $age").joinToString(" · "))
    }

    @Composable
    private fun HistoryRow(event: AppEvent) {
        Row(modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(event.level.tone.color()))
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                val times = if (event.count > 1) " (${event.count} times)" else ""
                Text(event.title + times, style = MaterialTheme.typography.bodyMedium)
                // The raw values behind it are only of interest in the Events tab.
                event.detail?.let { Note(it.substringBefore(" (")) }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Note(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(event.lastAt)))
        }
    }
}
