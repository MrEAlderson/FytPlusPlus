package de.marcely.fytplusplus

import de.marcely.fytplusplus.ui.audio.SpeedCurve
import de.marcely.fytplusplus.ui.audio.SpeedVolumeStepper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedVolumeTest {
    private val curve = SpeedCurve(startKmh = 40, endKmh = 140, maxSteps = 6)

    /** Steps until there is nothing left to do, with a head unit that takes every volume. */
    private fun SpeedVolumeStepper.run(): Int {
        repeat(50) { next()?.let(::onVolume) }
        return volume!!
    }

    private fun stepper(volume: Int, applied: Int = 0) = SpeedVolumeStepper(applied).apply { onVolume(volume) }

    @Test
    fun `the curve is flat outside its speeds`() {
        assertEquals(0f, curve.stepsAt(40f), 0f)
        assertEquals(3f, curve.stepsAt(90f), 0.001f)
        assertEquals(6f, curve.stepsAt(200f), 0f)
    }

    @Test
    fun `bending moves the middle to where it was dragged`() {
        assertEquals(1.5f, curve.bentThrough(1.5f).stepsAt(90f), 0.01f)
        assertEquals(4.5f, curve.bentThrough(4.5f).stepsAt(90f), 0.01f)
    }

    @Test
    fun `a curve is kept inside the graph`() {
        val normalized = SpeedCurve(startKmh = 500, endKmh = 0, maxSteps = 99, bend = 4f).normalized()

        assertEquals(SpeedCurve(180, 200, 15, 1f), normalized)
    }

    @Test
    fun `speeding up adds one step at a time and stopping takes them back`() {
        val stepper = stepper(volume = 10)
        stepper.onSpeed(curve, 140)

        assertEquals(11, stepper.next())
        stepper.onVolume(11)
        assertEquals(16, stepper.run())

        stepper.onSpeed(curve, 0)
        assertEquals(10, stepper.run())
        assertEquals(0, stepper.applied)
    }

    @Test
    fun `turning the knob while driving is kept`() {
        val stepper = stepper(volume = 10)
        stepper.onSpeed(curve, 140)
        stepper.run()

        stepper.onVolume(20)
        assertNull(stepper.next())
        stepper.onSpeed(curve, 0)

        assertEquals(14, stepper.run())
    }

    @Test
    fun `turning down while driving is not undone, and stopping does not silence`() {
        val stepper = stepper(volume = 10)
        stepper.onSpeed(curve, 140)
        stepper.run()

        stepper.onVolume(3)
        assertNull(stepper.next())
        stepper.onSpeed(curve, 0)

        assertEquals(1, stepper.run())
    }

    @Test
    fun `nothing is set while muted`() {
        val stepper = stepper(volume = 10)
        stepper.isMuted = true
        stepper.onSpeed(curve, 140)

        assertNull(stepper.next())
        stepper.isMuted = false
        assertEquals(11, stepper.next())
    }

    @Test
    fun `a volume the head unit refuses is not counted`() {
        val stepper = stepper(volume = 36)
        stepper.onSpeed(curve, 140)

        assertEquals(37, stepper.next())
        assertNull(stepper.next())
        assertNull(stepper.next())
        assertEquals(0, stepper.applied)
    }

    @Test
    fun `a restarted process takes back what the previous one added`() {
        val stepper = stepper(volume = 16, applied = 6)
        stepper.onSpeed(curve, 0)

        assertEquals(10, stepper.run())
    }

    @Test
    fun `a speed wavering around a step leaves the volume alone`() {
        val stepper = stepper(volume = 10)
        stepper.onSpeed(curve, 80)
        val settled = stepper.run()

        listOf(82, 79, 83, 80, 78).forEach {
            stepper.onSpeed(curve, it)
            assertNull(stepper.next())
        }
        assertTrue(settled > 10)
    }
}
