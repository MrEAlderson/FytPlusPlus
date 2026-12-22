package de.marcely.fytplusplus

import de.marcely.fytplusplus.battery.BatteryDay
import de.marcely.fytplusplus.battery.BatteryHistory
import de.marcely.fytplusplus.battery.BatteryRecord
import de.marcely.fytplusplus.battery.CarBattery
import de.marcely.fytplusplus.battery.LowVoltageDetector
import de.marcely.fytplusplus.ui.features.battery.hourRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class LowBatteryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val zone = ZoneId.of("Europe/Berlin")
    private val detector = LowVoltageDetector()
    private var onFor = 0L

    /** Feeds the voltage for that long, and returns what was warned about. */
    private fun run(tenths: Int?, seconds: Int, limit: Int = 118): List<Int> =
        (1..seconds / 5).mapNotNull {
            onFor += LowVoltageDetector.SAMPLE_INTERVAL_MS
            detector.onSample(tenths, onFor, limit)
        }

    private fun at(text: String) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `warns once, and not in the first minute`() {
        assertEquals(emptyList<Int>(), run(115, 55))
        assertEquals(listOf(115), run(115, 5))
        assertEquals(emptyList<Int>(), run(112, 3600))
    }

    @Test
    fun `the limit itself is fine`() {
        assertEquals(emptyList<Int>(), run(118, 600))
    }

    @Test
    fun `starting the engine is not a low battery`() {
        run(124, 90)
        assertEquals(emptyList<Int>(), run(85, 10) + run(142, 600))
    }

    @Test
    fun `a battery that drains during a stop is noticed`() {
        assertEquals(emptyList<Int>(), run(124, 900))
        assertEquals(listOf(117), run(117, 60))
    }

    @Test
    fun `every drive is judged anew, a short break is not`() {
        run(115, 60)
        detector.onInterrupted()
        onFor = 0
        assertEquals(emptyList<Int>(), run(115, 120))
        detector.onNewDrive()
        onFor = 0
        assertEquals(listOf(115), run(115, 120))
    }

    @Test
    fun `an unknown voltage never warns`() {
        assertEquals(emptyList<Int>(), run(null, 600))
        // Only what comes after it counts.
        assertEquals(emptyList<Int>(), run(115, 25))
        assertEquals(listOf(115), run(115, 5))
    }

    @Test
    fun `values that aren't voltages are left out`() {
        listOf(0, 255, -1, 20).forEach { assertNull(CarBattery.fromUnit(it)) }
        assertEquals(124, CarBattery.fromUnit(124))
        assertTrue(CarBattery.DEFAULT_LIMIT in CarBattery.LIMITS)
    }

    @Test
    fun `history survives a restart and a power cut`() {
        val file = folder.newFile("h.csv")
        val first = BatteryRecord(at("2026-12-22T08:00"), 124)
        val second = BatteryRecord(at("2026-12-22T08:05"), 142)
        BatteryHistory(file).add(first)
        file.appendText("17664") // cut off in the middle of a line
        BatteryHistory(file).run {
            add(second)
            assertEquals(listOf(first, second), read())
        }
    }

    @Test
    fun `history is limited, and the newest stays`() {
        val file = folder.newFile("h.csv")
        val start = at("2026-12-01T00:00")
        val history = BatteryHistory(file)
        val total = BatteryHistory.MAX_RECORDS + BatteryHistory.SPARE + 50
        repeat(total) { history.add(BatteryRecord(start + it * 300_000L, 124)) }
        val kept = history.read()
        assertEquals(BatteryHistory.MAX_RECORDS + 50, kept.size)
        assertEquals(start + (total - 1) * 300_000L, kept.last().at)
    }

    @Test
    fun `nothing is noted before the clock is set`() {
        val history = BatteryHistory(folder.root.resolve("new.csv"))
        history.add(BatteryRecord(at("1970-01-02T00:00"), 124))
        assertEquals(emptyList<BatteryRecord>(), history.read())
    }

    @Test
    fun `a week has seven days up to today`() {
        val now = at("2026-12-22T12:00")
        val records = listOf(
            BatteryRecord(at("2026-12-15T23:59"), 100), // too old
            BatteryRecord(at("2026-12-16T00:01"), 121),
            BatteryRecord(at("2026-12-22T08:00"), 119),
            BatteryRecord(at("2026-12-22T09:00"), 143),
            BatteryRecord(at("2027-12-22T09:00"), 150) // from a wrong clock
        )
        val week = BatteryDay.week(records, now, zone)
        assertEquals(7, week.size)
        assertEquals(LocalDate.of(2026, 12, 16), week.first().date)
        assertEquals(121, week.first().lowest?.tenths)
        assertEquals(119, week.last().lowest?.tenths)
        assertEquals(143, week.last().highest?.tenths)
        assertNull(week[3].lowest)
    }

    @Test
    fun `the day chart covers at least two hours`() {
        val start = at("2026-12-22T00:00")
        assertEquals(7..9, hourRange(listOf(BatteryRecord(at("2026-12-22T08:10"), 120)), start))
        assertEquals(0..2, hourRange(listOf(BatteryRecord(at("2026-12-22T00:10"), 120)), start))
        assertEquals(22..24, hourRange(listOf(BatteryRecord(at("2026-12-22T23:10"), 120)), start))
        assertEquals(
            6..19,
            hourRange(listOf(BatteryRecord(at("2026-12-22T06:59"), 120), BatteryRecord(at("2026-12-22T18:00"), 120)), start)
        )
    }
}
