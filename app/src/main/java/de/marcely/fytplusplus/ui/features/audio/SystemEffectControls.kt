package de.marcely.fytplusplus.ui.features.audio

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.marcely.fytplusplus.ui.audio.EngineState
import de.marcely.fytplusplus.ui.audio.EngineWork
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.Notice
import de.marcely.fytplusplus.ui.components.StatusTone
import kotlin.math.roundToInt

/** Asked before a feature changes from its simple method to one that runs in the system effect. */
@Composable
fun SystemEffectDialog(name: String, onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Use $name?") },
        text = {
            Text(
                "FYT++ loads its own effect into the head unit's audio system.\n\n" +
                    "• Sound cuts out for a few seconds while it loads.\n" +
                    "• A fault in it can stop all sound or, at worst, restart the head unit.\n" +
                    "• A reboot always takes it out again.\n\n" +
                    "Don't switch it on during navigation or a call."
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Use it") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
    )
}

/**
 * How the chosen method is doing, under the choice.
 *
 * @param isConcerned the failure in [engine] is one this feature ran into
 * @param isUsed this feature's method runs in the system effect
 * @param message why the simple method could not attach
 */
@Composable
fun SystemEffectStatus(
    engine: EngineState,
    isConcerned: Boolean,
    isUsed: Boolean,
    isEnabled: Boolean,
    message: String?,
    offHint: String
) {
    when {
        engine is EngineState.Failed && isConcerned ->
            Notice(title = "Using Simple for now", text = engine.reason, tone = StatusTone.ERROR)
        engine == EngineState.Loading && isUsed && isEnabled -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(modifier = Modifier.width(8.dp))
            Note("Loading, audio restarts for a few seconds…")
        }
        message != null -> Notice(
            title = "Couldn't change the sound",
            text = "This firmware may not allow it.",
            tone = StatusTone.ERROR,
            detail = message
        )
        !isEnabled -> Note(offHint)
        engine == EngineState.Running && isUsed -> Note("Running.", tone = StatusTone.ACTIVE)
    }
}

/**
 * Takes the system effect out of the audio service; shown while it is in there.
 *
 * @param other the other feature that shares it
 */
@Composable
fun UnloadSystemEffect(isLoaded: Boolean, work: EngineWork?, other: String, onUnload: () -> Unit) {
    val isUnloading = work == EngineWork.UNLOADING
    if (!isLoaded && !isUnloading) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = onUnload, enabled = work == null) {
            Text("Unload system effect")
        }
        Spacer(modifier = Modifier.width(12.dp))
        if (isUnloading) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            Spacer(modifier = Modifier.width(8.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Note(
                if (isUnloading) "Unloading, audio is restarting…"
                else "Restarts audio. The $other goes back to Simple too."
            )
        }
    }
}

/** A setting of a feature's fine tuning, applied live. */
@Composable
fun TuningSlider(
    label: String,
    value: Int,
    min: Int,
    max: Int,
    unit: String,
    hint: String,
    onChange: (Int) -> Unit,
    prefix: String = ""
) {
    Column {
        Row {
            Text(text = label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(
                text = "$prefix$value$unit",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold
            )
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.roundToInt()) },
            valueRange = min.toFloat()..max.toFloat(),
            modifier = Modifier.fillMaxWidth()
        )
        Note(hint)
    }
}
