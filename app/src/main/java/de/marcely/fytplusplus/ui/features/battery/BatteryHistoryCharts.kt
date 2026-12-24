package de.marcely.fytplusplus.ui.features.battery

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.battery.BatteryDay
import de.marcely.fytplusplus.battery.BatteryMonitor
import de.marcely.fytplusplus.battery.BatteryRecord
import de.marcely.fytplusplus.battery.CarBattery
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.util.str
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.abs

/** From the lowest to the highest voltage of each day; the day that is tapped is shown in detail below. */
@Composable
fun BatteryHistoryCharts(week: List<BatteryDay>, limit: Int) {
    var selectedDate by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    // Until one is tapped, the latest with something to show.
    val selected = week.firstOrNull { it.date == selectedDate && it.records.isNotEmpty() }
        ?: week.lastOrNull { it.records.isNotEmpty() } ?: return
    val scale = VoltageScale.of(week, limit)

    Note(stringResource(R.string.battery_history_charts_lowest_highest_voltage_each_day))
    WeekChart(week, selected, limit, scale, onSelect = { selectedDate = it.date })
    DayDetails(selected, isToday = selected == week.last(), limit, scale)
}

/** The voltages on the vertical axis, in tenths; the same for both charts. */
private class VoltageScale(val from: Int, val to: Int) {
    companion object {
        /** Whole volts, with the limit and the usual range of a car always in view. */
        fun of(week: List<BatteryDay>, limit: Int): VoltageScale {
            val voltages = week.flatMap { day -> day.records.map { it.tenths } } + limit + 150
            return VoltageScale((voltages.min() - 3).floorDiv(10) * 10, -(-voltages.max()).floorDiv(10) * 10)
        }
    }
}

/** The area inside a canvas, which leaves room for the labels. */
private class Plot(size: Size, density: Density, private val scale: VoltageScale) {
    val left = with(density) { 40.dp.toPx() }
    val right = size.width - with(density) { 8.dp.toPx() }
    val top = with(density) { 10.dp.toPx() }
    val bottom = size.height - with(density) { 26.dp.toPx() }

    fun y(tenths: Int) = bottom - (bottom - top) * (tenths - scale.from) / (scale.to - scale.from)
}

private class Look(val measurer: TextMeasurer, val label: TextStyle, val grid: Color, val line: Color, val low: Color)

@Composable
private fun rememberLook(): Look {
    val scheme = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val label = MaterialTheme.typography.labelMedium.copy(color = scheme.onSurfaceVariant)
    return remember(scheme, measurer, label) { Look(measurer, label, scheme.outlineVariant, scheme.primary, scheme.error) }
}

private fun DrawScope.axes(plot: Plot, scale: VoltageScale, limit: Int, look: Look) {
    for (tenths in scale.from..scale.to step 10) {
        val y = plot.y(tenths)
        drawLine(look.grid.copy(alpha = 0.5f), Offset(plot.left, y), Offset(plot.right, y), 1.dp.toPx())
        val text = look.measurer.measure("${tenths / 10} V", look.label)
        drawText(text, topLeft = Offset(plot.left - 8.dp.toPx() - text.size.width, y - text.size.height / 2f))
    }
    val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
    drawLine(look.low, Offset(plot.left, plot.y(limit)), Offset(plot.right, plot.y(limit)), 1.5.dp.toPx(), pathEffect = dash)
}

private fun DrawScope.labelBelow(text: String, x: Float, plot: Plot, look: Look, style: TextStyle = look.label) {
    val layout = look.measurer.measure(text, style)
    val left = (x - layout.size.width / 2f).coerceIn(0f, (size.width - layout.size.width).coerceAtLeast(0f))
    drawText(layout, topLeft = Offset(left, plot.bottom + 6.dp.toPx()))
}

@Composable
private fun WeekChart(
    week: List<BatteryDay>, selected: BatteryDay, limit: Int, scale: VoltageScale, onSelect: (BatteryDay) -> Unit
) {
    val look = rememberLook()
    val strong = look.label.copy(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
    val highlight = MaterialTheme.colorScheme.surfaceContainerHighest
    val current by rememberUpdatedState(week)
    val select by rememberUpdatedState(onSelect)
    val spoken = week.filter { it.records.isNotEmpty() }.joinToString { "${weekday(it.date)}: ${range(it)}" }

    Canvas(
        Modifier.fillMaxWidth().height(200.dp)
            .semantics { contentDescription = str(R.string.battery_history_charts_battery_voltage_by_day, spoken) }
            .pointerInput(scale) {
                detectTapGestures { tap ->
                    val plot = Plot(Size(size.width.toFloat(), size.height.toFloat()), this, scale)
                    val index = ((tap.x - plot.left) / (plot.right - plot.left) * current.size).toInt()
                    current.getOrNull(index)?.takeIf { it.records.isNotEmpty() }?.let { select(it) }
                }
            }
    ) {
        val plot = Plot(size, this, scale)
        val slot = (plot.right - plot.left) / week.size
        week.forEachIndexed { index, day ->
            if (day != selected) return@forEachIndexed
            drawRoundRect(
                highlight, Offset(plot.left + index * slot + 2.dp.toPx(), 0f), Size(slot - 4.dp.toPx(), size.height),
                CornerRadius(12.dp.toPx())
            )
        }
        axes(plot, scale, limit, look)
        val width = 16.dp.toPx()
        week.forEachIndexed { index, day ->
            val x = plot.left + (index + 0.5f) * slot
            labelBelow(if (index == week.lastIndex) str(R.string.common_today) else weekday(day.date), x, plot, look, if (day == selected) strong else look.label)
            val low = day.lowest ?: return@forEachIndexed
            val high = day.highest ?: return@forEachIndexed
            // A day with hardly any difference is still a dot.
            val extra = ((width - (plot.y(low.tenths) - plot.y(high.tenths))) / 2).coerceAtLeast(0f)
            val top = plot.y(high.tenths) - extra
            val bottom = plot.y(low.tenths) + extra
            fun bar(color: Color) =
                drawRoundRect(color, Offset(x - width / 2, top), Size(width, bottom - top), CornerRadius(width / 2))
            bar(look.line)
            if (low.tenths < limit) clipRect(top = plot.y(limit)) { bar(look.low) }
        }
    }
}

/** The day over time. Tapping it reads the voltage at that time. */
@Composable
private fun DayDetails(day: BatteryDay, isToday: Boolean, limit: Int, scale: VoltageScale) {
    var picked by remember(day.date) { mutableStateOf<BatteryRecord?>(null) }
    val zone = remember { ZoneId.systemDefault() }
    val clock = remember { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT) }
    fun time(record: BatteryRecord) = clock.format(Instant.ofEpochMilli(record.at).atZone(zone))
    val lowest = day.lowest ?: return

    Column {
        Text(
            "${if (isToday) "Today" else DateTimeFormatter.ofPattern("EEEE").format(day.date)}: ${range(day)}",
            style = MaterialTheme.typography.titleSmall
        )
        val shown = picked
        Note(
            if (shown != null) stringResource(R.string.battery_history_charts_at, CarBattery.format(shown.tenths), time(shown))
            else stringResource(R.string.battery_history_charts_lowest_at, CarBattery.format(lowest.tenths), time(lowest))
        )
    }

    val look = rememberLook()
    val marker = MaterialTheme.colorScheme.onSurface
    val records by rememberUpdatedState(day.records)
    val dayStart = remember(day.date) { day.date.atStartOfDay(zone).toInstant().toEpochMilli() }
    val hours = hourRange(day.records, dayStart)
    val hoursNow by rememberUpdatedState(hours)
    fun x(at: Long, plot: Plot, hours: IntRange) =
        plot.left + (plot.right - plot.left) * ((at - dayStart) / HOUR_MS - hours.first).toFloat() / (hours.last - hours.first)

    Canvas(
        Modifier.fillMaxWidth().height(160.dp)
            .semantics { contentDescription = str(R.string.battery_history_charts_battery_voltage_over_day, range(day)) }
            .pointerInput(day.date, scale) {
                detectTapGestures { tap ->
                    val plot = Plot(Size(size.width.toFloat(), size.height.toFloat()), this, scale)
                    picked = records.minByOrNull { abs(x(it.at, plot, hoursNow) - tap.x) }
                }
            }
    ) {
        val plot = Plot(size, this, scale)
        axes(plot, scale, limit, look)
        val step = when (hours.last - hours.first) {
            in 0..6 -> 1
            in 7..12 -> 2
            else -> 4
        }
        for (hour in hours step step) {
            labelBelow("%02d:00".format(hour), x(dayStart + (hour * HOUR_MS).toLong(), plot, hours), plot, look)
        }
        day.records.zipWithNext { a, b ->
            // The car was off in between.
            if (b.at - a.at > MAX_GAP_MS) return@zipWithNext
            drawLine(
                look.line, Offset(x(a.at, plot, hours), plot.y(a.tenths)), Offset(x(b.at, plot, hours), plot.y(b.tenths)),
                2.dp.toPx(), StrokeCap.Round
            )
        }
        day.records.forEach {
            drawCircle(if (it.tenths < limit) look.low else look.line, 3.dp.toPx(), Offset(x(it.at, plot, hours), plot.y(it.tenths)))
        }
        picked?.let {
            val at = Offset(x(it.at, plot, hours), plot.y(it.tenths))
            drawLine(marker, Offset(at.x, plot.top), Offset(at.x, plot.bottom), 1.dp.toPx())
            drawCircle(marker, 6.dp.toPx(), at)
        }
    }
}

/** The full hours around the measurements, at least two of them. */
internal fun hourRange(records: List<BatteryRecord>, dayStart: Long): IntRange {
    val first = ((records.first().at - dayStart) / HOUR_MS).toInt()
    val last = ((records.last().at - dayStart) / HOUR_MS).toInt() + 1
    return if (last - first >= 2) first..last else (first - 1).coerceAtLeast(0).let { it..it + 2 }
}

private fun weekday(date: LocalDate): String = DateTimeFormatter.ofPattern("EEE").format(date)

/** "12.1 V to 14.3 V" */
private fun range(day: BatteryDay): String {
    val low = day.lowest?.tenths ?: return str(R.string.battery_history_charts_nothing_noted)
    val high = day.highest?.tenths ?: low
    return if (low == high) CarBattery.format(low) else str(R.string.battery_history_charts_to, CarBattery.format(low), CarBattery.format(high))
}

private const val HOUR_MS = 3_600_000.0
private const val MAX_GAP_MS = 2 * BatteryMonitor.RECORD_INTERVAL_MS + 60_000L
