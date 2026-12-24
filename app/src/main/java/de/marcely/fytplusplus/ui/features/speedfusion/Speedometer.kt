package de.marcely.fytplusplus.ui.features.speedfusion

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.marcely.fytplusplus.R
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val MAX_KMH = 240f
private const val START_ANGLE = 135f
private const val SWEEP = 270f

/**
 * The canbox speed as a dial. A small mark shows the GPS speed, so a wrong canbox is seen at a glance.
 * Null = no value.
 */
@Composable
fun Speedometer(canboxKmh: Float?, gpsKmh: Float?, modifier: Modifier = Modifier) {
    val shown by animateFloatAsState(canboxKmh ?: 0f, tween(400), label = "speed")
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val arc = MaterialTheme.colorScheme.primary
    val mark = MaterialTheme.colorScheme.tertiary

    Box(modifier = modifier.widthIn(max = 220.dp).aspectRatio(1f), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val width = size.minDimension * 0.075f
            val inset = width
            val area = Size(size.width - 2 * inset, size.height - 2 * inset)
            val topLeft = Offset(inset, inset)
            val style = Stroke(width, cap = StrokeCap.Round)
            drawArc(track, START_ANGLE, SWEEP, false, topLeft, area, style = style)
            if (canboxKmh != null) {
                drawArc(arc, START_ANGLE, SWEEP * (shown / MAX_KMH).coerceIn(0f, 1f), false, topLeft, area, style = style)
            }
            if (gpsKmh != null) {
                val angle = Math.toRadians((START_ANGLE + SWEEP * (gpsKmh / MAX_KMH).coerceIn(0f, 1f)).toDouble())
                val radius = area.width / 2
                fun at(r: Float) = center + Offset((r * cos(angle)).toFloat(), (r * sin(angle)).toFloat())
                drawLine(mark, at(radius - width * 1.2f), at(radius + width * 0.9f), width * 0.35f, StrokeCap.Round)
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = if (canboxKmh == null) "–" else shown.roundToInt().toString(),
                fontSize = 64.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(stringResource(R.string.speedometer_km_h_from_canbox), style = MaterialTheme.typography.bodySmall)
            Text(
                text = gpsKmh?.let { stringResource(R.string.speedometer_gps_km_h, it.roundToInt()) } ?: stringResource(R.string.speedometer_no_gps),
                style = MaterialTheme.typography.bodySmall,
                color = mark,
            )
        }
    }
}
