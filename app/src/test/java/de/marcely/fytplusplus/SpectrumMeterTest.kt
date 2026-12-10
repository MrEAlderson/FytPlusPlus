package de.marcely.fytplusplus

import de.marcely.fytplusplus.ui.audio.SpectrumMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpectrumMeterTest {

    private val binHz = 48000f / 1024

    private fun tone(bin: Int, magnitude: Int = 100) =
        ByteArray(1024).also { it[2 * bin] = magnitude.toByte() }

    private fun barOf(bin: Int) = ((bin * binHz - SpectrumMeter.MIN_HZ) / SpectrumMeter.BAR_HZ).toInt()

    @Test
    fun `a tone shows in its bar and as the loudest frequency`() {
        val snapshot = SpectrumMeter().add(tone(150), binHz)

        assertEquals(150 * binHz, snapshot.loudestHz!!, 0.1f)
        assertEquals(1f, snapshot.levels[barOf(150)], 0.001f)
        assertEquals(1, snapshot.levels.count { it > 0f })
    }

    @Test
    fun `silence and what is outside the range show nothing`() {
        val meter = SpectrumMeter()

        for (fft in listOf(ByteArray(1024), tone(10), tone(400))) {
            val snapshot = meter.add(fft, binHz)
            assertNull(snapshot.loudestHz)
            assertTrue(snapshot.levels.all { it == 0f })
        }
    }

    @Test
    fun `the loudest frequency and the marker stay a moment after the sound`() {
        val meter = SpectrumMeter()
        meter.add(tone(150), binHz)
        var snapshot = meter.add(ByteArray(1024), binHz)

        assertEquals(150 * binHz, snapshot.loudestHz!!, 0.1f)
        assertTrue(snapshot.peaks[barOf(150)] > snapshot.levels[barOf(150)])

        repeat(30) { snapshot = meter.add(ByteArray(1024), binHz) }
        assertNull(snapshot.loudestHz)
    }
}
