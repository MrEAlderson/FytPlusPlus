package de.marcely.fytplusplus.ui.features.audio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.canbus.SyuSoundConnection
import de.marcely.fytplusplus.ui.audio.DeEsserMethod
import de.marcely.fytplusplus.ui.audio.EngineState
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.OptionRow
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.components.SwitchRow
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.FeatureToggle
import de.marcely.fytplusplus.ui.features.Privilege
import kotlin.math.roundToInt

object DeEsserFeature : Feature {
    override val id = "de_esser"
    override val title = "De-esser"
    override val description = "Softens harsh \"s\" sounds in your music."
    override val icon: ImageVector = Icons.Rounded.GraphicEq
    override val category = FeatureCategory.AUDIO

    // Only some of its methods need root, so the feature itself does not.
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
        val toggle = FeatureToggle(uiState.isEnabled, viewModel::setEnabled, isLoading = uiState.work != null)
        val problem = (uiState.engine as? EngineState.Failed)?.deEsser == true ||
            (uiState.method == DeEsserMethod.SIMPLE && uiState.message != null)
        return when {
            !uiState.isEnabled -> FeatureState("Off", toggle = toggle)
            problem -> FeatureState("Problem, see details", StatusTone.WARNING, toggle)
            else -> FeatureState("On · ${uiState.method.title}", StatusTone.ACTIVE, toggle)
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: DeEsserViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()

        // Listening to the removed part ends with leaving this screen.
        LifecycleResumeEffect(Unit) {
            onPauseOrDispose { viewModel.setOnlyRemoved(false) }
        }

        if (uiState.opticalMode == SyuSoundConnection.MODE_FULL_BYPASS) {
            Note(
                "The optical output is in full bypass, so the de-esser does not reach it. For it to, set " +
                    "DUDU's \"SPDIF Pass-through\" to the mode through the DSP with sound effects off.",
                tone = StatusTone.WARNING
            )
        }

        SettingsCard {
            AudioLabel("Method")
            // The method waiting for the warning to be confirmed.
            var asked by remember { mutableStateOf<DeEsserMethod?>(null) }
            Column(modifier = Modifier.selectableGroup()) {
                DeEsserMethod.entries.forEach { method ->
                    val isAvailable = !method.needsRoot || !uiState.isRootMissing
                    OptionRow(
                        title = method.title,
                        description = method.summary,
                        isSelected = uiState.method == method,
                        isEnabled = isAvailable && uiState.work == null,
                        tag = if (method.needsRoot) "System effect" else null,
                        warning = if (isAvailable) null else "Requires root",
                        onClick = {
                            // Between the two system effects nothing new happens to the system.
                            if (method.needsRoot && !uiState.method.needsRoot) asked = method
                            else viewModel.setMethod(method)
                        }
                    )
                }
            }
            asked?.let { method ->
                SystemEffectDialog(
                    name = method.title,
                    onConfirm = {
                        viewModel.setMethod(method)
                        asked = null
                    },
                    onCancel = { asked = null }
                )
            }
            SystemEffectStatus(
                engine = uiState.engine,
                isConcerned = (uiState.engine as? EngineState.Failed)?.deEsser == true,
                isUsed = uiState.method.needsRoot,
                isEnabled = uiState.isEnabled,
                message = uiState.message.takeIf { !uiState.method.needsRoot },
                offHint = "Switch the de-esser on to hear it."
            )
        }

        // The simple method has no way to play what it takes away.
        if (uiState.method.needsRoot) {
            SettingsCard {
                SwitchRow(
                    title = "Hear only what's removed",
                    description = "For testing: you hear what gets cut out instead of the music. Switches " +
                        "off when you leave this screen.",
                    isChecked = uiState.onlyRemoved,
                    onCheckedChange = viewModel::setOnlyRemoved,
                    isEnabled = uiState.isEnabled && uiState.engine == EngineState.Running && uiState.work == null
                )
            }
        }

        SettingsCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) { AudioLabel("Fine tuning") }
                // Kept in place while hidden, so that the card does not jump when a setting changes.
                TextButton(
                    onClick = viewModel::reset,
                    enabled = !uiState.isDefault,
                    modifier = Modifier.alpha(if (uiState.isDefault) 0f else 1f)
                ) { Text("Reset") }
            }
            Tuning(uiState, viewModel)
        }

        // DeBess finds the "s" by itself.
        if (uiState.method != DeEsserMethod.DEBESS) {
            SettingsCard {
                // Here, so that the graph follows the thumbs while they are dragged.
                var range by remember(uiState.lowHz, uiState.highHz) {
                    mutableStateOf(uiState.lowHz.toFloat()..uiState.highHz.toFloat())
                }
                BandSlider(range = range, onRangeChange = { range = it }, onCommit = viewModel::setBand)
                SibilanceSpectrum(range)
            }
        }

        UnloadSystemEffect(uiState.isLoaded, uiState.work, "adaptive leveler", viewModel::unload)

        HelpSection(help(uiState.method))
    }

    @Composable
    private fun Tuning(uiState: DeEsserUiState, viewModel: DeEsserViewModel) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when (uiState.method) {
                DeEsserMethod.SIMPLE ->
                    TuningSlider("Strength", uiState.strength, 0, 100, "%", "Higher catches more.", viewModel::setStrength)

                DeEsserMethod.ADAPTIVE -> {
                    TuningSlider(
                        "Strength", uiState.strength, 0, 100, "%",
                        "Higher catches more, but also dulls the beat.", viewModel::setStrength
                    )
                    TuningSlider(
                        "Largest cut", uiState.maxCutDb, 3, 30, " dB",
                        "The most it ever takes away.", viewModel::setMaxCut
                    )
                }

                DeEsserMethod.DEBESS -> {
                    TuningSlider(
                        "Intensity", uiState.intensity, 0, 100, "%",
                        "How readily it reacts.", viewModel::setIntensity
                    )
                    TuningSlider(
                        "Sharpness", uiState.sharpness, 5, 100, "%",
                        "How picky it is about what counts as an \"s\".", viewModel::setSharpness
                    )
                    TuningSlider(
                        "Depth", uiState.depth, 0, 100, "%",
                        "Lower cuts more.", viewModel::setDepth
                    )
                    TuningSlider(
                        "Filter", uiState.filter, 1, 100, "%",
                        "Lower cuts deeper into the sound. Try this one first.", viewModel::setFilter
                    )
                }
            }
        }
    }

    private fun help(method: DeEsserMethod): String {
        val common = "\n\nNo method removes every \"s\" without a trace: hi-hats and other sharp sounds are " +
            "turned down along with it. Switch the de-esser off and on to compare."
        val root = "\n\nThis method runs as an effect of FYT++'s own inside the head unit's audio service. A " +
            "reboot takes it out again and the app then loads it anew. It is also taken out if you uninstall " +
            "the app or if the audio service starts crashing."
        return when (method) {
            DeEsserMethod.SIMPLE ->
                "Android's own compressor, working on your range only. It acts above a fixed level, so very " +
                    "loud or very quiet songs are treated differently." + common
            DeEsserMethod.ADAPTIVE ->
                "Cuts when your range gets much stronger than it has been over the last seconds. The sound " +
                    "is delayed by about 20 ms." + root + common
            DeEsserMethod.DEBESS ->
                "DeBess by Chris Johnson (Airwindows, MIT license). It watches how abruptly the waveform " +
                    "changes. It has no delay and no range, and it reacts differently at other volumes." +
                    root + common
        }
    }
}

@Composable
private fun BandSlider(
    range: ClosedFloatingPointRange<Float>,
    onRangeChange: (ClosedFloatingPointRange<Float>) -> Unit,
    onCommit: (Int, Int) -> Unit
) {
    fun khz(hz: Float) = "%.1f".format(hz / 1000f)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) { AudioLabel("Where the \"s\" is") }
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
