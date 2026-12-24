package de.marcely.fytplusplus.ui.features.audio

import android.Manifest
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.ui.audio.SpectrumMeter
import de.marcely.fytplusplus.ui.audio.SpectrumSnapshot
import de.marcely.fytplusplus.ui.audio.outputSpectrum
import de.marcely.fytplusplus.ui.common.openOverlaySettings
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.Notice
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.util.str

/**
 * The treble of what is playing, with the sibilance range marked on it. Its frequency axis matches the
 * range slider below it. Hidden until asked for, as moving bars draw a driver's eyes.
 */
@Composable
fun SibilanceSpectrum(range: ClosedFloatingPointRange<Float>) {
    val context = LocalContext.current
    fun isAllowed() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    // Not saved: the screen starts without it each time.
    var isShown by remember { mutableStateOf(false) }
    var wasDenied by remember { mutableStateOf(false) }
    var overlayProblem by remember { mutableStateOf<String?>(null) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        isShown = it
        wasDenied = !it
    }
    // It can also be taken away in Android's settings.
    LifecycleResumeEffect(Unit) {
        if (!isAllowed()) isShown = false
        onPauseOrDispose { }
    }
    SideEffect { SpectrumOverlay.range = range }

    if (SpectrumOverlay.isShown) {
        Note(stringResource(R.string.sibilance_spectrum_spectrum_open_as_overlay))
        OutlinedButton(onClick = SpectrumOverlay::close) { Text(stringResource(R.string.sibilance_spectrum_close_overlay)) }
        return
    }

    if (!isShown) {
        if (!isAllowed()) {
            Note(
                stringResource(R.string.sibilance_spectrum_see_where_sounds_your_music)
            )
        }
        if (wasDenied) {
            Notice(stringResource(R.string.common_microphone_not_allowed), stringResource(R.string.sibilance_spectrum_allow_fyt_plus_plus_androids))
        }
        OutlinedButton(
            onClick = { if (isAllowed()) isShown = true else request.launch(Manifest.permission.RECORD_AUDIO) }
        ) {
            Text(stringResource(R.string.sibilance_spectrum_show_live_spectrum))
        }
        return
    }

    LiveSpectrum(range, graphHeight = 160.dp)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { isShown = false }) { Text(stringResource(R.string.sibilance_spectrum_hide_spectrum)) }
        OutlinedButton(
            onClick = {
                overlayProblem = when {
                    !Settings.canDrawOverlays(context) -> if (openOverlaySettings(context)) {
                        str(R.string.sibilance_spectrum_allow_fyt_plus_plus_display)
                    } else {
                        str(R.string.sibilance_spectrum_this_firmware_has_no_setting)
                    }

                    SpectrumOverlay.show(context) -> {
                        isShown = false
                        null
                    }

                    else -> str(R.string.sibilance_spectrum_couldnt_open_overlay)
                }
            }
        ) {
            Text(stringResource(R.string.sibilance_spectrum_show_as_overlay))
        }
    }
    overlayProblem?.let { Notice(stringResource(R.string.sibilance_spectrum_overlay_not_shown), it) }
}

/** The frequency readout and the bars, read from the output for as long as they are on screen. */
@Composable
internal fun LiveSpectrum(range: ClosedFloatingPointRange<Float>, graphHeight: Dp) {
    val spectrum = remember { outputSpectrum() }
    val snapshot by spectrum.collectAsStateWithLifecycle(SpectrumSnapshot())
    if (snapshot.failed) {
        Notice(stringResource(R.string.sibilance_spectrum_cant_show_spectrum), stringResource(R.string.sibilance_spectrum_this_firmware_doesnt_let_apps), tone = StatusTone.ERROR)
        return
    }

    Column {
        Readout(snapshot.loudestHz, range)
        SpectrumGraph(snapshot, range, graphHeight)
    }
}

@Composable
private fun Readout(hz: Float?, range: ClosedFloatingPointRange<Float>) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = hz?.let { "%.1f kHz".format(it / 1000f) } ?: "– kHz",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.alignByBaseline()
        )
        Text(
            text = when {
                hz == null -> stringResource(R.string.sibilance_spectrum_play_some_music)
                hz < range.start -> stringResource(R.string.sibilance_spectrum_loudest_treble_below_your_range)
                hz > range.endInclusive -> stringResource(R.string.sibilance_spectrum_loudest_treble_above_your_range)
                else -> stringResource(R.string.sibilance_spectrum_loudest_treble_your_range)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.alignByBaseline()
        )
    }
}

@Composable
private fun SpectrumGraph(snapshot: SpectrumSnapshot, range: ClosedFloatingPointRange<Float>, height: Dp) {
    val inRange = MaterialTheme.colorScheme.primary
    val outside = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
    val shade = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
    val axis = MaterialTheme.colorScheme.outlineVariant
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val measurer = rememberTextMeasurer()

    Canvas(
        Modifier
            .fillMaxWidth()
            .height(height)
            .semantics { contentDescription = str(R.string.sibilance_spectrum_spectrum_treble_playing) }
    ) {
        // The slider's track ends half a thumb inside its bounds.
        val inset = 2.dp.toPx()
        val width = size.width - 2 * inset
        val span = SpectrumMeter.MAX_HZ - SpectrumMeter.MIN_HZ
        fun x(hz: Float) = inset + width * (hz - SpectrumMeter.MIN_HZ) / span

        val baseline = size.height - 20.dp.toPx()
        val left = x(range.start)
        drawRoundRect(
            color = shade,
            topLeft = Offset(left, 0f),
            size = Size(x(range.endInclusive) - left, baseline),
            cornerRadius = CornerRadius(6.dp.toPx())
        )

        val slot = width / SpectrumMeter.BARS
        val barWidth = slot - 2.dp.toPx()
        val round = CornerRadius(minOf(4.dp.toPx(), barWidth / 2))
        val capHeight = 3.dp.toPx()
        val tallest = baseline - 2 * capHeight
        for (bar in 0 until SpectrumMeter.BARS) {
            val hz = SpectrumMeter.MIN_HZ + (bar + 0.5f) * SpectrumMeter.BAR_HZ
            val color = if (hz in range) inRange else outside
            val barLeft = inset + bar * slot + (slot - barWidth) / 2
            val height = tallest * snapshot.levels[bar]
            drawRoundRect(color, Offset(barLeft, baseline - height), Size(barWidth, height), round)
            val peak = tallest * snapshot.peaks[bar]
            if (peak > 0f) {
                drawRect(color, Offset(barLeft, baseline - peak - capHeight), Size(barWidth, capHeight))
            }
        }

        drawLine(axis, Offset(0f, baseline), Offset(size.width, baseline), 1.dp.toPx())
        for (khz in 2..14 step 2) {
            val label = measurer.measure(if (khz == 14) "14 kHz" else "$khz", labelStyle)
            val labelLeft = (x(khz * 1000f) - label.size.width / 2f)
                .coerceIn(0f, size.width - label.size.width)
            drawText(label, topLeft = Offset(labelLeft, baseline + 4.dp.toPx()))
        }
    }
}
