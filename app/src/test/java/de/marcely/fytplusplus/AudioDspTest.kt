package de.marcely.fytplusplus

import de.marcely.fytplusplus.ui.audio.AudioDsp
import de.marcely.fytplusplus.ui.audio.LevelerAmount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioDspTest {

    @Test
    fun `zero strength boosts nothing, even at silence`() {
        assertEquals(AudioDsp.LoudnessGains(0f, 0f), AudioDsp.loudnessGains(0, 0f, 0.5f))
    }

    @Test
    fun `no boost from the normal volume upwards`() {
        assertEquals(AudioDsp.LoudnessGains(0f, 0f), AudioDsp.loudnessGains(100, 0.3f, 0.3f))
        assertEquals(AudioDsp.LoudnessGains(0f, 0f), AudioDsp.loudnessGains(100, 1f, 0.3f))
    }

    @Test
    fun `half way below the normal volume gets half the boost`() {
        val gains = AudioDsp.loudnessGains(100, 0.2f, 0.4f)

        assertEquals(5f, gains.bassDb, 0.001f)
        assertEquals(2.5f, gains.trebleDb, 0.001f)
        assertEquals(5f, gains.headroomDb, 0.001f)
    }

    @Test
    fun `the leveler lifts quiet passages and never boosts loud ones`() {
        LevelerAmount.entries.forEach {
            assertEquals(it.name, it.makeupDb, it.gainDb(-40f), 0.001f)
            assertTrue(it.name, it.gainDb(-8f) < 0f)
        }
    }

    @Test
    fun `each leveler amount narrows the range more than the one before`() {
        val ranges = LevelerAmount.entries.map { (-8f + it.gainDb(-8f)) - (-30f + it.gainDb(-30f)) }

        assertEquals(ranges.sortedDescending(), ranges)
    }

    @Test
    fun `a stored amount reads back`() {
        LevelerAmount.entries.forEach { assertEquals(it, LevelerAmount.of(it.strength)) }
    }
}
