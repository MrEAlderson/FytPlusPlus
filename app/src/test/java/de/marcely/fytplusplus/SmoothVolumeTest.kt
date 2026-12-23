package de.marcely.fytplusplus

import de.marcely.fytplusplus.smoothvolume.SmoothVolumeHook
import de.marcely.fytplusplus.smoothvolume.VolumeGlide
import de.marcely.fytplusplus.smoothvolume.VolumeOutputs
import de.marcely.fytplusplus.ui.audio.SpeedCurve
import de.marcely.fytplusplus.ui.audio.SpeedVolumeStepper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmoothVolumeTest {
    // Both from the AK7739 driver of com.syu.ms, in 0.1 dB.
    private val steep = listOf(-600, -520, -460, -410, -370, -330, -300, -280)
    private val mainTable = (listOf(-1450) + steep + (-27..0).map { it * 10 }).toIntArray()
    private val otherTable = (listOf(-1450) + steep.map { it + 80 } + (-19..8).map { it * 10 }).toIntArray()

    private val main = 0
    private val other = 1
    private var now = 0L

    private fun VolumeOutputs.volume(volume: Int): Pair<Double, Double> {
        now += 1000
        return onWrite(main, mainTable[volume] / 10.0, now) to onWrite(other, otherTable[volume] / 10.0, now)
    }

    private fun outputs(volume: Int) = VolumeOutputs { mainTable }.apply {
        volume(volume)
        now += VolumeOutputs.SETTLE_MS
        assertTrue(decide(now))
    }

    @Test
    fun `the tables are the size of the volume range`() {
        assertEquals(37, mainTable.size)
        assertEquals(37, otherTable.size)
        assertTrue(VolumeOutputs.isTable(mainTable))
        assertFalse("register values of another chip", VolumeOutputs.isTable(IntArray(37) { 0xFF - it }))
        assertFalse(VolumeOutputs.isTable(intArrayOf(12, 4)))
    }

    @Test
    fun `whole steps are as loud as turning the knob`() {
        for (volume in 1..36) for (steps in 0..15) {
            val outputs = outputs(volume).apply { this.steps = steps.toFloat() }
            val reached = (volume + steps).coerceAtMost(36)
            val (first, second) = outputs.volume(volume)
            assertEquals("$volume + $steps", mainTable[reached] / 10.0, first, 0.001)
            assertEquals("$volume + $steps", otherTable[reached] / 10.0, second, 0.001)
        }
    }

    @Test
    fun `fractions are in between`() {
        val outputs = outputs(20).apply { steps = 2.4f }
        assertEquals(mainTable[20] / 10.0 + 2.4, outputs.volume(20).first, 0.001)
        // Steps are larger down there.
        outputs.steps = 0.5f
        assertEquals(-56.0, outputs.volume(1).first, 0.001)
    }

    @Test
    fun `silence stays silent`() {
        val outputs = outputs(20).apply { steps = 6f }
        assertEquals(-145.0 to -145.0, outputs.volume(0))
        assertFalse(outputs.isDue(main) || outputs.isDue(other))
    }

    @Test
    fun `nothing is added before the outputs are told apart`() {
        val outputs = VolumeOutputs { mainTable }.apply { steps = 6f }
        outputs.volume(20)
        assertFalse(outputs.decide(now))
        assertEquals(mainTable[20] / 10.0 to otherTable[20] / 10.0, outputs.volume(20))
    }

    @Test
    fun `silence does not tell the outputs apart`() {
        val outputs = VolumeOutputs { mainTable }
        outputs.volume(0)
        assertFalse(outputs.decide(now + 10_000))
    }

    @Test
    fun `the order of the outputs does not matter`() {
        val outputs = VolumeOutputs { mainTable }
        outputs.onWrite(0, otherTable[30] / 10.0, 0)
        outputs.onWrite(1, mainTable[30] / 10.0, 0)
        assertTrue(outputs.decide(1000))
        outputs.steps = 3f
        assertEquals(otherTable[33] / 10.0, outputs.onWrite(0, otherTable[30] / 10.0, 2000), 0.001)
    }

    @Test
    fun `a table that is not one adds nothing`() {
        val outputs = VolumeOutputs { null }
        outputs.volume(20)
        assertTrue(outputs.decide(now + 1000))
        outputs.steps = 6f
        assertEquals(mainTable[20] / 10.0, outputs.volume(20).first, 0.0)
    }

    @Test
    fun `gliding never jumps by more than a tenth of a dB`() {
        val outputs = outputs(20)
        val glide = VolumeGlide().apply { target = 6f }
        var last = mainTable[20] / 10.0
        var ticks = 0
        while (glide.isMoving) {
            glide.advance()
            ticks++
            outputs.steps = glide.steps
            if (!outputs.isDue(main)) continue
            val level = outputs.onWrite(main, outputs.wanted(main)!!, now)
            assertTrue("$last to $level", level - last in 0.0..0.101)
            last = level
        }
        assertEquals(mainTable[26] / 10.0, last, 0.001)
        assertEquals(6_000.0, (ticks * VolumeGlide.TICK_MS).toDouble(), 100.0)

        glide.target = 0f
        repeat(ticks + 1) { glide.advance() }
        assertEquals(0f, glide.steps, 0f)
    }

    @Test
    fun `steps from before are taken back when the driver takes over`() {
        val curve = SpeedCurve(startKmh = 40, endKmh = 140, maxSteps = 6)
        val stepper = SpeedVolumeStepper().apply { onVolume(10) }
        fun run() = repeat(20) { stepper.next()?.let(stepper::onVolume) }
        stepper.onSpeed(curve, 140)
        run()
        assertEquals(16, stepper.volume)

        stepper.release()
        run()
        assertEquals(10, stepper.volume)
        assertEquals(0, stepper.applied)
        assertNull(stepper.next())

        // And back, when the driver is gone.
        stepper.onSpeed(curve, 140)
        run()
        assertEquals(16, stepper.volume)
    }

    @Suppress("unused")
    private open class Base {
        companion object {
            @JvmField var small = intArrayOf(12, 4)
            @JvmField var levels: IntArray? = null
        }
    }

    @Suppress("unused", "UNUSED_PARAMETER")
    private class Driver : Base() {
        fun e2(db: Double) {}
        fun f2(db: Double) {}
        fun t2(db: Double) = db
        fun o2(level: Float) {}
        fun b1(volume: Int, isForced: Boolean) {}
        private fun hidden(db: Double) {}
    }

    @Suppress("unused", "UNUSED_PARAMETER")
    private class OtherDriver {
        fun a(db: Double) {}
        fun b(db: Double) {}
        fun c(db: Double) {}
    }

    @Test
    fun `the methods and the table are found by their shape`() {
        assertEquals(listOf("e2", "f2"), SmoothVolumeHook.findOutputs(Driver::class.java)?.map { it.name })
        assertNull(SmoothVolumeHook.findOutputs(OtherDriver::class.java))
        assertNull(SmoothVolumeHook.findTable(Base::class.java))
        Base.levels = mainTable
        assertEquals("levels", SmoothVolumeHook.findTable(Base::class.java)?.name)
        Base.levels = null
    }
}
