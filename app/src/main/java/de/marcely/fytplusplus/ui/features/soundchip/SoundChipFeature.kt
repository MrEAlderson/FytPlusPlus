package de.marcely.fytplusplus.ui.features.soundchip

import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.QuestionMark
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.events.AppEvent
import de.marcely.fytplusplus.events.EventLevel
import de.marcely.fytplusplus.soundchip.SoundChipState
import de.marcely.fytplusplus.soundchip.SoundChipState.Phase
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.SectionLabel
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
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
        val toggle = FeatureToggle(isEnabled, viewModel::setEnabled)
        if (!isEnabled) return FeatureState("Off", toggle = toggle)
        val (text, tone) = when (chip.phase) {
            Phase.CHECKING, Phase.SUSPICIOUS -> "Checking..." to StatusTone.NEUTRAL
            Phase.WORKING -> "Sound chip works" to StatusTone.ACTIVE
            Phase.PAUSED -> "Waiting for the car" to StatusTone.NEUTRAL
            Phase.DROPPED -> "Sound chip stopped" to StatusTone.WARNING
            Phase.REPAIRING -> "Bringing the sound back..." to StatusTone.ACTIVE
            Phase.UNREADABLE -> "Can't read the sound chip" to StatusTone.WARNING
            Phase.UNFAMILIAR -> "Not seen working yet" to StatusTone.WARNING
            Phase.UNSUPPORTED -> "Not supported on this unit" to StatusTone.WARNING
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
            StatusCard(chip, isEnabled)
        }

        SectionLabel("Recent")
        SettingsCard {
            if (history.isEmpty()) {
                Note(if (isEnabled) "Nothing happened so far." else "Nothing is recorded while this is off.")
            }
            history.forEach { HistoryRow(it) }
        }

        HelpSection(
            "Everything you hear passes one chip in the head unit, whatever plays it and whether it leaves through " +
                "the speakers or the optical output. When the supply dips for a moment, typically while the engine " +
                "starts, this chip can lose its settings. The firmware doesn't notice, so it stays silent until the " +
                "next restart.\n\n" +
                "While switched on, FYT++ looks at the chip every 3 seconds, as long as the car is on. If its " +
                "settings are gone for more than 4 seconds, it tells the firmware to set the chip up again. The sound is " +
                "back about 10 seconds later, with your volume and sound settings as they were.\n\n" +
                "After 3 repairs within 10 minutes it stops trying until the next start of the car.\n\n" +
                "It has to see the chip working once before it repairs anything, and again after a firmware update. " +
                "It can't notice when the amplifier loses the optical signal although the chip works.\n\n" +
                "Only for units with the AK7739 sound chip. FYT++ only reads from the chip and never changes it itself."
        )
    }

    private class Look(
        val icon: ImageVector,
        val title: String,
        val text: String,
        val level: EventLevel,
        val isBusy: Boolean = false
    )

    private fun look(chip: SoundChipState, isEnabled: Boolean): Look = when (chip.phase) {
        Phase.CHECKING -> Look(Icons.Rounded.HourglassEmpty, "Checking the sound chip", "One moment.", EventLevel.INFO, isBusy = true)
        Phase.WORKING -> Look(
            Icons.AutoMirrored.Rounded.VolumeUp, "The sound chip works",
            if (chip.isSoundReturning) "It was repaired. The sound is back in a few seconds." else "It has all its settings.",
            EventLevel.SUCCESS
        )
        Phase.SUSPICIOUS -> Look(
            Icons.Rounded.HourglassEmpty, "Something is off", "Making sure before doing anything.", EventLevel.INFO, isBusy = true
        )
        Phase.DROPPED -> Look(
            Icons.AutoMirrored.Rounded.VolumeOff, "The sound chip stopped",
            when {
                !isEnabled -> "There is no sound now. Switch this on to bring it back."
                chip.hasGivenUp -> "Repairing it didn't last. Restart the head unit to get the sound back."
                else -> "It is repaired in a moment."
            },
            EventLevel.ERROR
        )
        Phase.REPAIRING -> Look(
            Icons.Rounded.Build, "Bringing the sound back", "This takes about 10 seconds.", EventLevel.INFO, isBusy = true
        )
        Phase.PAUSED -> Look(
            Icons.Rounded.Pause, "Waiting", "The chip is only checked while the car and the display are on.", EventLevel.INFO
        )
        Phase.UNREADABLE -> Look(
            Icons.Rounded.QuestionMark, "Can't read the sound chip", "It keeps trying. Please check that root access is still granted.",
            EventLevel.WARNING
        )
        Phase.UNFAMILIAR -> Look(
            Icons.Rounded.QuestionMark, "Not seen working yet",
            "The chip's settings are not the expected ones. If there is no sound, restart the head unit once. If there " +
                "is, this firmware uses other settings and it can't be watched.",
            EventLevel.WARNING
        )
        Phase.UNSUPPORTED -> Look(
            Icons.Rounded.Block, "Not supported", "This unit doesn't have an AK7739 sound chip.", EventLevel.WARNING
        )
    }

    @Composable
    private fun StatusCard(chip: SoundChipState, isEnabled: Boolean) {
        val look = look(chip, isEnabled)
        val (container, content) = with(MaterialTheme.colorScheme) {
            when (look.level) {
                EventLevel.INFO -> secondaryContainer to onSecondaryContainer
                EventLevel.SUCCESS -> primaryContainer to onPrimaryContainer
                EventLevel.WARNING -> tertiaryContainer to onTertiaryContainer
                EventLevel.ERROR -> errorContainer to onErrorContainer
            }
        }
        val badge by animateColorAsState(container, label = "badge")
        val symbol by animateColorAsState(content, label = "symbol")

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp).animateContentSize(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                        Box(
                            modifier = Modifier.size(56.dp).clip(CircleShape).background(badge),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(look.icon, contentDescription = null, tint = symbol, modifier = Modifier.size(30.dp))
                        }
                        if (look.isBusy) CircularProgressIndicator(modifier = Modifier.size(64.dp), strokeWidth = 3.dp)
                    }
                    Spacer(modifier = Modifier.width(16.dp))
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(look.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            look.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (chip.phase == Phase.WORKING) Reading(chip)
                        if (chip.phase == Phase.UNREADABLE) chip.problem?.let { Note("Answer: $it") }
                    }
                }
            }
        }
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
            val color = with(MaterialTheme.colorScheme) {
                when (event.level) {
                    EventLevel.INFO -> outline
                    EventLevel.SUCCESS -> primary
                    EventLevel.WARNING -> tertiary
                    EventLevel.ERROR -> error
                }
            }
            Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(color))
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
