package de.marcely.fytplusplus.ui.features.audio

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.marcely.fytplusplus.ui.audio.AudioDsp
import de.marcely.fytplusplus.ui.audio.AudioProcessor
import kotlin.math.roundToInt

/** Bold section label inside an audio feature's SettingsCard. */
@Composable
fun AudioLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary
    )
}

/** A labelled 0–100 % slider that applies live. */
@Composable
fun StrengthSliderRow(rowLabel: String, value: Int, onChange: (Int) -> Unit) {
    Row {
        Text(
            text = rowLabel,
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

/** While held, [processor] is out of the chain, to hear what it does. */
@Composable
fun HoldToCompare(processor: AudioProcessor) {
    val interactions = remember { MutableInteractionSource() }
    val isPressed by interactions.collectIsPressedAsState()
    DisposableEffect(isPressed) {
        // Copied, because on release isPressed already reads false when the old effect is disposed.
        val isHeld = isPressed
        if (isHeld) AudioDsp.setBypassed(processor, true)
        onDispose { if (isHeld) AudioDsp.setBypassed(processor, false) }
    }
    OutlinedButton(onClick = {}, interactionSource = interactions) {
        Text("Hold to hear without")
    }
}
