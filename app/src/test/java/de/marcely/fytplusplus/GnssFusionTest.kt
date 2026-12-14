package de.marcely.fytplusplus

import de.marcely.fytplusplus.speedfusion.Fix
import de.marcely.fytplusplus.speedfusion.Geo
import de.marcely.fytplusplus.speedfusion.GnssFusion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class GnssFusionTest {
    private val fusion = GnssFusion()

    /** Driving north at 20 m/s. */
    private fun truth(ms: Long): Fix {
        val (lat, lon) = Geo.move(50.0, 8.0, 0.0, 20.0 * ms / 1000)
        return Fix(lat, lon, 8f, ms, speed = 20f, bearing = 0f)
    }

    /** GPS that wanders up to 8 m sideways and back. */
    private fun noisy(ms: Long): Fix {
        val t = truth(ms)
        val (lat, lon) = Geo.move(t.latitude, t.longitude, 90.0, 8 * sin(ms / 1000.0 * 1.7))
        return t.copy(latitude = lat, longitude = lon)
    }

    private fun motion(ms: Long, turns: Boolean = true, allowed: Boolean = true, speed: Float = 20f) =
        fusion.onMotion(speed, 0f, turns, allowed, ms)

    @Test
    fun leavesGpsAloneWhenNotAllowed() {
        for (s in 0..20L) {
            motion(s * 1000, allowed = false)
            assertNull(fusion.onFix(noisy(s * 1000), s * 1000).fix)
            assertNull(fusion.tick(s * 1000 + 500))
        }
    }

    @Test
    fun doesNotBlendBeforeTheGyroscopeIsTrusted() {
        for (s in 0..20L) {
            motion(s * 1000, turns = false)
            assertNull(fusion.onFix(noisy(s * 1000), s * 1000).fix)
        }
        assertEquals(GnssFusion.Mode.PASS, fusion.mode)
    }

    @Test
    fun blendingSteadiesAWanderingGps() {
        var raw = 0.0
        var blended = 0.0
        for (s in 0..120L) {
            val ms = s * 1000
            motion(ms)
            val gps = noisy(ms)
            val out = fusion.onFix(gps, ms).fix ?: gps
            if (s >= 20) {
                raw += Geo.distance(gps, truth(ms))
                blended += Geo.distance(out, truth(ms))
            }
        }
        assertEquals(GnssFusion.Mode.BLEND, fusion.mode)
        assertTrue("raw $raw, blended $blended", blended < raw * 0.6)
    }

    @Test
    fun gapIsBridgedAndEndsWithTheFirstGoodPosition() {
        for (s in 0..10L) {
            motion(s * 1000)
            fusion.onFix(truth(s * 1000), s * 1000)
        }
        // Silent from 11 s on; one missed position is not a gap yet.
        motion(11_500)
        assertNull(fusion.tick(11_500))
        var last: Fix? = null
        for (s in 12..40L) {
            motion(s * 1000)
            last = fusion.tick(s * 1000) ?: last
        }
        assertNotNull(last)
        assertEquals(GnssFusion.Mode.ESTIMATE, fusion.mode)
        assertEquals(0.0, Geo.distance(last!!, truth(40_000)), 2.0)

        // A vague position in the tunnel is replaced too.
        motion(40_500)
        val vague = fusion.onFix(truth(40_500).copy(accuracy = 120f), 40_500).fix
        assertEquals(0.0, Geo.distance(vague!!, truth(40_500)), 2.0)

        motion(41_000)
        val result = fusion.onFix(truth(41_000), 41_000)
        assertEquals(GnssFusion.Mode.BLEND, fusion.mode)
        val gap = result.gap!!
        assertTrue(gap.withSpeed < 3)
        assertEquals(620.0, gap.without, 1.0)
    }

    @Test
    fun noEstimatesOnceTheAppIsGone() {
        for (s in 0..10L) {
            motion(s * 1000)
            fusion.onFix(truth(s * 1000), s * 1000)
        }
        motion(13_000)
        assertNotNull(fusion.tick(13_000))
        assertNull(fusion.tick(16_500))
        assertEquals(GnssFusion.Mode.PASS, fusion.mode)
    }

    @Test
    fun aWrongEstimateGivesWayToGps() {
        for (s in 0..10L) {
            motion(s * 1000)
            fusion.onFix(truth(s * 1000), s * 1000)
        }
        // The canbox claims standstill while the car drives on.
        for (s in 11..14L) {
            motion(s * 1000, speed = 0f)
            fusion.onFix(truth(s * 1000), s * 1000)
        }
        motion(15_000, speed = 0f)
        assertNull(fusion.onFix(truth(15_000), 15_000).fix)
        assertEquals(GnssFusion.Mode.PASS, fusion.mode)
    }

    @Test
    fun standingStillDoesNotStartAGap() {
        val parked = Fix(50.0, 8.0, 5f, 0L, speed = 0f, bearing = 0f)
        motion(0, speed = 0f)
        fusion.onFix(parked, 0)
        for (s in 1..10L) {
            motion(s * 1000, speed = 0f)
            assertNull(fusion.tick(s * 1000))
        }
    }
}
