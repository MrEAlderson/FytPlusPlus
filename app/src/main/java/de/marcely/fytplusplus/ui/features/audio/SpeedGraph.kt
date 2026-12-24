package de.marcely.fytplusplus.ui.features.audio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.ui.audio.SpeedCurve
import kotlin.math.roundToInt

private enum class Handle { START, END, BEND }

/** The plot area inside the canvas, which leaves room for the axis labels. */
private class Plot(width: Float, height: Float, density: Density) {
    val left = with(density) { 36.dp.toPx() }
    val right = width - with(density) { 20.dp.toPx() }
    val top = with(density) { 20.dp.toPx() }
    val bottom = height - with(density) { 28.dp.toPx() }

    fun x(kmh: Float) = left + (right - left) * kmh / SpeedCurve.MAX_KMH
    fun y(steps: Float) = bottom - (bottom - top) * steps / SpeedCurve.MAX_STEPS
    fun kmh(x: Float) = (x - left) / (right - left) * SpeedCurve.MAX_KMH
    fun steps(y: Float) = (bottom - y) / (bottom - top) * SpeedCurve.MAX_STEPS

    fun position(handle: Handle, curve: SpeedCurve) = when (handle) {
        Handle.START -> Offset(x(curve.startKmh.toFloat()), y(0f))
        Handle.END -> Offset(x(curve.endKmh.toFloat()), y(curve.maxSteps.toFloat()))
        Handle.BEND -> {
            val middle = (curve.startKmh + curve.endKmh) / 2f
            Offset(x(middle), y(curve.stepsAt(middle)))
        }
    }

    /** [curve] with [handle] dragged to [to]. Speeds snap to 5 km/h. */
    fun drag(curve: SpeedCurve, handle: Handle, to: Offset): SpeedCurve {
        val speed = (kmh(to.x) / 5).roundToInt() * 5
        return when (handle) {
            Handle.START -> curve.copy(startKmh = speed.coerceAtMost(curve.endKmh - SpeedCurve.MIN_SPAN_KMH))
            Handle.END -> curve.copy(endKmh = speed, maxSteps = steps(to.y).roundToInt())
            Handle.BEND -> curve.bentThrough(steps(to.y))
        }.normalized()
    }
}

/**
 * The curve over speed, with a point to drag at its start, its end and its middle.
 *
 * @param speedKmh marks the current speed on the curve, if known
 * @param onChange called when a point is let go
 */
@Composable
fun SpeedGraph(
    curve: SpeedCurve,
    speedKmh: Int?,
    onChange: (SpeedCurve) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 240.dp
) {
    // The curve while a finger is on it; stored only once it is let go. One state for the graph's
    // whole life: the gesture handler below keeps the state it started with, so a state re-created
    // per curve would no longer show the drag after the first change.
    var dragged by remember { mutableStateOf<SpeedCurve?>(null) }
    // The stored curve has arrived (or changed elsewhere, e.g. reset): show it.
    LaunchedEffect(curve) { dragged = null }
    val shown = dragged ?: curve
    val current by rememberUpdatedState(curve)
    val commit by rememberUpdatedState(onChange)

    val colors = MaterialTheme.colorScheme
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = colors.onSurfaceVariant)
    val measurer = rememberTextMeasurer()
    val unit = stringResource(R.string.common_unit_km_h)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .testTag("speed_graph")
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val plot = Plot(size.width.toFloat(), size.height.toFloat(), this)
                    val start = current
                    // Generous, for a finger in a car. Away from all points the page scrolls as usual.
                    val handle = Handle.entries
                        .minBy { (plot.position(it, start) - down.position).getDistance() }
                        .takeIf { (plot.position(it, start) - down.position).getDistance() < 40.dp.toPx() }
                        ?: return@awaitEachGesture
                    down.consume()
                    // Where the finger is relative to the point, so that touching does not move it.
                    val grip = plot.position(handle, start) - down.position
                    var latest = start
                    val finished = drag(down.id) { change ->
                        if (change.positionChange() != Offset.Zero) {
                            latest = plot.drag(latest, handle, change.position + grip)
                            dragged = latest
                        }
                        change.consume()
                    }
                    // Keeps showing the dragged curve until the stored one comes back, so it doesn't flicker.
                    if (finished && latest != start) commit(latest) else dragged = null
                }
            }
    ) {
        val plot = Plot(size.width, size.height, this)
        val grid = colors.outlineVariant

        fun label(text: String, at: Offset, style: TextStyle, alignRight: Boolean = false) {
            val layout = measurer.measure(text, style)
            val x = if (alignRight) at.x - layout.size.width else at.x - layout.size.width / 2f
            drawText(layout, topLeft = Offset(x.coerceIn(0f, size.width - layout.size.width), at.y))
        }

        for (steps in 0..SpeedCurve.MAX_STEPS step 5) {
            val y = plot.y(steps.toFloat())
            drawLine(grid, Offset(plot.left, y), Offset(plot.right, y), 1.dp.toPx())
            label("+$steps", Offset(plot.left - 8.dp.toPx(), y - 8.dp.toPx()), labelStyle, alignRight = true)
        }
        for (kmh in 0..SpeedCurve.MAX_KMH step 50) {
            val x = plot.x(kmh.toFloat())
            drawLine(grid, Offset(x, plot.top), Offset(x, plot.bottom), 1.dp.toPx())
            val text = if (kmh == SpeedCurve.MAX_KMH) unit else "$kmh"
            label(text, Offset(x, plot.bottom + 6.dp.toPx()), labelStyle)
        }

        val line = Path().apply {
            moveTo(plot.x(0f), plot.y(0f))
            lineTo(plot.x(shown.startKmh.toFloat()), plot.y(0f))
            val span = shown.endKmh - shown.startKmh
            for (i in 1..CURVE_SEGMENTS) {
                val kmh = shown.startKmh + span * i / CURVE_SEGMENTS.toFloat()
                lineTo(plot.x(kmh), plot.y(shown.stepsAt(kmh)))
            }
            lineTo(plot.right, plot.y(shown.maxSteps.toFloat()))
        }
        val area = Path().apply {
            addPath(line)
            lineTo(plot.right, plot.bottom)
            lineTo(plot.left, plot.bottom)
            close()
        }
        drawPath(area, colors.primary.copy(alpha = 0.15f))
        drawPath(line, colors.primary, style = Stroke(width = 3.dp.toPx()))

        speedKmh?.let {
            val kmh = it.coerceIn(0, SpeedCurve.MAX_KMH).toFloat()
            val x = plot.x(kmh)
            val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
            drawLine(colors.tertiary, Offset(x, plot.top), Offset(x, plot.bottom), 2.dp.toPx(), pathEffect = dash)
            drawCircle(colors.tertiary, 6.dp.toPx(), Offset(x, plot.y(shown.stepsAt(kmh))))
        }

        fun handle(at: Offset, radius: Dp, fill: Color) {
            drawCircle(fill, radius.toPx(), at)
            drawCircle(colors.primary, radius.toPx(), at, style = Stroke(width = 3.dp.toPx()))
        }
        handle(plot.position(Handle.START, shown), 11.dp, colors.surface)
        handle(plot.position(Handle.END, shown), 11.dp, colors.surface)
        handle(plot.position(Handle.BEND, shown), 7.dp, colors.primary)

        val start = plot.position(Handle.START, shown)
        label("${shown.startKmh}", start - Offset(0f, 30.dp.toPx()), labelStyle.copy(color = colors.onSurface))
        val end = plot.position(Handle.END, shown)
        val above = end.y - 30.dp.toPx()
        label(
            "${shown.endKmh} · +${shown.maxSteps}",
            Offset(end.x, if (above >= 0f) above else end.y + 14.dp.toPx()),
            labelStyle.copy(color = colors.onSurface)
        )
    }
}

private const val CURVE_SEGMENTS = 40
