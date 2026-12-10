package de.marcely.fytplusplus.ui.features.audio

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.canbus.SyuSoundConnection
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.FeatureToggle
import de.marcely.fytplusplus.ui.features.Privilege
import kotlin.math.roundToInt

object DeEsserFeature : Feature {
    override val id = "de_esser"
    override val title = "De-esser"
    override val description =
        "Tames harsh \"ss\"/\"sh\" sibilance in music, car-tuned to leave the rest of the sound untouched."
    override val icon: ImageVector = Icons.Rounded.GraphicEq
    override val category = FeatureCategory.AUDIO

    // A plain output effect; no shell/root needed (only MODIFY_AUDIO_SETTINGS, granted at install).
    override val requires = Privilege.NONE

    @Composable
    override fun KeepFresh() {
        val viewModel: DeEsserViewModel = viewModel()
        LifecycleResumeEffect(Unit) {
            viewModel.refresh()
            onPauseOrDispose { }
        }
    }

    @Composable
    override fun state(): FeatureState {
        val viewModel: DeEsserViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val toggle = FeatureToggle(uiState.isEnabled, viewModel::setEnabled)
        return when {
            uiState.isEnabled && uiState.message != null ->
                FeatureState("Couldn't attach, see details", StatusTone.WARNING, toggle)
            !uiState.isEnabled -> FeatureState("Off", toggle = toggle)
            else -> FeatureState("On · ${uiState.strength}%", StatusTone.ACTIVE, toggle)
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: DeEsserViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()

        uiState.message?.let {
            Note(
                "Couldn't attach the effect to the audio output: $it\n" +
                    "This build may not be allowed to add a global output effect on this firmware.",
                tone = StatusTone.WARNING
            )
        }

        val (opticalText, opticalTone) = opticalStatus(uiState.opticalMode)
        Note(opticalText, tone = opticalTone)

        SettingsCard {
            Label("Strength")
            StrengthSlider(value = uiState.strength, onChange = viewModel::setStrength)
            Note(strengthHint(uiState.strength))
        }

        SettingsCard {
            Label("Sibilance range")
            // Here, so that the graph follows the thumbs while they are dragged.
            var range by remember { mutableStateOf(uiState.lowHz.toFloat()..uiState.highHz.toFloat()) }
            SibilanceSpectrum(range)
            BandSlider(range = range, onRangeChange = { range = it }, onCommit = viewModel::setBand)
            Note(
                "The band the de-esser acts on. Lower the bottom (~4 kHz) for deep male \"s\"; raise the top " +
                    "(~12–13 kHz) for hard \"t\" and bright/female voices. Default 5.0–12.0 kHz. To find yours, " +
                    "show the spectrum and play a track with a sharp \"s\": the markers above the bars jump where it is."
            )
        }

        HelpSection(
            "A de-esser is a compressor that only acts on the sibilance range. This one splits the sound " +
                "into three bands and compresses just the ~5–12 kHz band where harsh \"ss\"/\"sh\" sounds live; " +
                "everything below (warmth, vocals' body) and above (cymbal \"air\") passes through untouched. The " +
                "band reaches up to 12 kHz on purpose: a hard \"s\" and the \"t\"/\"ts\" burst (as in \"time\") carry " +
                "energy well above 9 kHz, so a narrower band would let those slip past no matter the strength. It " +
                "only reacts when sibilance crosses the threshold, so quiet or non-sibilant music is left alone — " +
                "no dulling.\n\n" +
                "Higher strength lowers that threshold and raises the ratio, so more of the sibilance is caught. " +
                "Car tuning is deliberately conservative: cabin treble is harsh, but road noise also masks detail, " +
                "so the goal is to take the edge off the loud esses without stripping the air you need to hear " +
                "clearly at speed. Start around the middle and raise it until \"ss\" stops stinging.\n\n" +
                "The effect sits on the head unit's own audio output (the speakers). It is live and reversible — " +
                "turning it off removes it, and nothing is written to firmware.\n\n" +
                "On the optical/coaxial output it depends on DUDU's \"SPDIF Pass-through\" mode: in the \"through " +
                "the DSP, sound-effects off\" mode these effects still apply, but in the full-bypass mode " +
                "(\"bypassing the built-in DSP… near-source\") the untouched source goes straight to the external " +
                "amp, so they don't reach it — do any de-essing on that amp instead. Phone calls also route " +
                "separately, so this shapes media only, not call audio."
        )
    }

    private fun opticalStatus(mode: Int?): Pair<String, StatusTone> = when (mode) {
        null ->
            "Optical/SPDIF output: current mode couldn't be read from the MCU." to StatusTone.NEUTRAL
        0 ->
            "Optical/SPDIF output: normal (built-in DSP on) — these effects reach it." to StatusTone.NEUTRAL
        1 ->
            "Optical/SPDIF output: pass-through with sound-effects off — these effects reach it." to StatusTone.ACTIVE
        SyuSoundConnection.MODE_FULL_BYPASS ->
            ("Optical/SPDIF output: FULL BYPASS is ON — these effects do NOT reach the optical output " +
                "(the speakers are unaffected). Switch DUDU's SPDIF Pass-through to the \"through the DSP, " +
                "effects off\" mode if you want them on optical.") to StatusTone.WARNING
        else ->
            "Optical/SPDIF output: mode $mode." to StatusTone.NEUTRAL
    }

    private fun strengthHint(value: Int): String = when {
        value == 0 -> "Minimal — only the very loudest esses are touched."
        value < 34 -> "Gentle — takes the sting off the harshest esses."
        value < 67 -> "Balanced — a good starting point for most music."
        else -> "Strong — for very sibilant or bright-sounding tracks."
    }
}

@Composable
private fun Label(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun BandSlider(
    range: ClosedFloatingPointRange<Float>,
    onRangeChange: (ClosedFloatingPointRange<Float>) -> Unit,
    onCommit: (Int, Int) -> Unit
) {
    fun khz(hz: Float) = "%.1f".format(hz / 1000f)
    Row {
        Text(
            text = "Range",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.width(96.dp)
        )
        Text(
            text = "${khz(range.start)} – ${khz(range.endInclusive)} kHz",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold
        )
    }
    RangeSlider(
        value = range,
        onValueChange = onRangeChange,
        onValueChangeFinished = { onCommit(range.start.roundToInt(), range.endInclusive.roundToInt()) },
        valueRange = 2000f..14000f,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun StrengthSlider(value: Int, onChange: (Int) -> Unit) {
    Row {
        Text(
            text = "Sensitivity",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.width(96.dp)
        )
        Text(text = "$value%", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
    }
    Slider(
        value = value.toFloat(),
        onValueChange = { onChange(it.roundToInt()) },
        valueRange = 0f..100f,
        modifier = Modifier.fillMaxWidth()
    )
}
