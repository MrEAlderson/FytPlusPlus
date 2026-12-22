package de.marcely.fytplusplus

import de.marcely.fytplusplus.soundchip.AccessRetry
import de.marcely.fytplusplus.soundchip.ChipHealth
import de.marcely.fytplusplus.soundchip.ChipReading
import de.marcely.fytplusplus.soundchip.DropDetector
import de.marcely.fytplusplus.soundchip.DropDetector.Verdict
import de.marcely.fytplusplus.soundchip.RepairBudget
import de.marcely.fytplusplus.soundchip.SoundChip.Reload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundChipTest {
    private val working = "0:300=39\n0:0=3\n0:3=5c\n0:c=8b\n0:10=80\n0:12=2f\n2:203=a"

    private fun health(output: String) = ChipReading.parse(output).health

    // --- What the answers mean ---

    @Test
    fun `a chip with its settings works, and tells the optical rate`() {
        val reading = ChipReading.parse(working)

        assertEquals(ChipHealth.RUNNING, reading.health)
        assertEquals(96, reading.opticalKhz)
        assertEquals(48, ChipReading.parse(working.replace("2:203=a", "2:203=2")).opticalKhz)
        assertEquals(192, ChipReading.parse(working.replace("2:203=a", "2:203=e")).opticalKhz)
        assertNull(ChipReading.parse(working.replace("2:203=a", "2:203=0")).opticalKhz)
    }

    @Test
    fun `what is read is what the parser expects`() {
        val asked = ChipReading.REGISTERS.map { it.toString() }

        assertEquals(working.lines().map { it.substringBefore('=') }, asked)
    }

    @Test
    fun `a chip that was reset is lost`() {
        assertEquals(ChipHealth.LOST, health("0:300=39\n0:0=0\n0:3=0\n0:c=0\n0:10=0\n0:12=0\n2:203=0"))
        // Not allowed to run, whatever else it says.
        assertEquals(ChipHealth.LOST, health(working.replace("0:0=3", "0:0=2")))
        // Runs, but not with these settings.
        assertEquals(ChipHealth.LOST, health(working.replace("0:3=5c", "0:3=0").replace("0:c=8b", "0:c=0")))
    }

    @Test
    fun `a single other setting is not a reset`() {
        assertEquals(ChipHealth.RUNNING, health(working.replace("0:3=5c", "0:3=5d")))
    }

    @Test
    fun `no answer from the chip differs from not being able to ask`() {
        listOf(5, 6, 110, 121).forEach { assertEquals("$it", ChipHealth.SILENT, health("error=$it")) }
        // No such device, no permission, wrong arguments.
        listOf(2, 13, 22).forEach { assertEquals("$it", ChipHealth.UNKNOWN, health("error=$it")) }
        assertEquals(ChipHealth.SILENT, health("0:300=39\n0:0=3\nerror=5"))
    }

    @Test
    fun `anything else says nothing about the sound`() {
        assertEquals(ChipHealth.UNKNOWN, health(""))
        assertEquals(ChipHealth.UNKNOWN, health("sh: fytdsp: not found\n=\na=b=c\n0:300"))
        // Another chip.
        assertEquals(ChipHealth.UNKNOWN, health(working.replace("0:300=39", "0:300=38")))
        // Cut off after the first register.
        assertEquals(ChipHealth.UNKNOWN, health("0:300=39"))
    }

    @Test
    fun `the event history gets the raw values`() {
        assertEquals("0:300=39 0:0=0 error 5", ChipReading.parse("0:300=39\n0:0=0\nerror=5").describe())
        assertEquals("no answer", ChipReading.parse("").describe())
    }

    // --- When it counts ---

    /** Feeds one reading per second and returns the verdict of each. */
    private fun DropDetector.feed(health: ChipHealth, from: Long, seconds: Int) =
        (0 until seconds).map { onReading(health, from + it * 1_000L) }

    @Test
    fun `a chip that stays lost is reported after four seconds`() {
        val verdicts = DropDetector().feed(ChipHealth.LOST, from = 0, seconds = 6)

        assertEquals(List(4) { Verdict.SUSPICIOUS } + List(2) { Verdict.DROPPED }, verdicts)
    }

    @Test
    fun `the firmware setting it up is not a drop`() {
        val detector = DropDetector()
        assertTrue(detector.feed(ChipHealth.LOST, from = 0, seconds = 3).none { it == Verdict.DROPPED })
        assertEquals(Verdict.HEALTHY, detector.onReading(ChipHealth.RUNNING, 3_000))

        // Counts from the start again.
        assertEquals(Verdict.SUSPICIOUS, detector.onReading(ChipHealth.LOST, 4_000))
    }

    @Test
    fun `two readings far apart are not enough`() {
        val detector = DropDetector()
        detector.onReading(ChipHealth.LOST, 0)

        assertEquals(Verdict.SUSPICIOUS, detector.onReading(ChipHealth.LOST, 60_000))
    }

    @Test
    fun `a chip that doesn't answer gets more time`() {
        val verdicts = DropDetector().feed(ChipHealth.SILENT, from = 0, seconds = 11)

        assertEquals(Verdict.SUSPICIOUS, verdicts[9])
        assertEquals(Verdict.DROPPED, verdicts[10])
    }

    @Test
    fun `nothing is judged while the car starts, except that it works`() {
        val detector = DropDetector()
        detector.settle(until = 15_000)

        assertTrue(detector.feed(ChipHealth.LOST, from = 0, seconds = 15).all { it == Verdict.UNCLEAR })
        assertEquals(Verdict.HEALTHY, detector.onReading(ChipHealth.RUNNING, 5_000))
        // The time before doesn't count.
        assertEquals(Verdict.SUSPICIOUS, detector.onReading(ChipHealth.LOST, 15_000))
    }

    @Test
    fun `a failed read neither reports nor clears a drop`() {
        val detector = DropDetector()
        detector.feed(ChipHealth.LOST, from = 0, seconds = 3)
        assertEquals(Verdict.UNCLEAR, detector.onReading(ChipHealth.UNKNOWN, 3_000))

        assertEquals(Verdict.DROPPED, detector.onReading(ChipHealth.LOST, 4_000))
    }

    // --- Not for ever ---

    @Test
    fun `stops repairing after three times in ten minutes`() {
        val budget = RepairBudget()
        repeat(RepairBudget.MAX_REPAIRS) {
            assertTrue(budget.mayRepair(it * 1_000L))
            budget.onRepair(it * 1_000L)
        }

        assertFalse(budget.mayRepair(5_000))
        assertFalse(budget.mayRepair(RepairBudget.WINDOW_MS - 1))
        assertTrue(budget.mayRepair(RepairBudget.WINDOW_MS))
        budget.onRepair(RepairBudget.WINDOW_MS)
        assertFalse(budget.mayRepair(RepairBudget.WINDOW_MS))
        budget.reset()
        assertTrue(budget.mayRepair(RepairBudget.WINDOW_MS))
    }

    @Test
    fun `root is asked for once a minute while it is missing`() {
        val retry = AccessRetry()

        assertTrue(retry.mayAsk(5_000))
        assertFalse(retry.mayAsk(10_000))
        assertFalse(retry.mayAsk(5_000 + AccessRetry.INTERVAL_MS - 1))
        assertTrue(retry.mayAsk(5_000 + AccessRetry.INTERVAL_MS))
        assertFalse(retry.mayAsk(5_000 + AccessRetry.INTERVAL_MS + 1))
    }

    // --- Telling the firmware ---

    @Test
    fun `a firmware that is slow to answer is not a failed repair`() {
        assertEquals(Reload.TOLD, Reload.of("0 0\n"))
        assertEquals(Reload.UNSURE, Reload.of("137 0"))
        assertEquals(Reload.UNSURE, Reload.of("0 124"))
        assertEquals(Reload.FAILED, Reload.of("1 0"))
        assertEquals(Reload.FAILED, Reload.of("137 255"))
        assertEquals(Reload.FAILED, Reload.of(""))
    }
}
