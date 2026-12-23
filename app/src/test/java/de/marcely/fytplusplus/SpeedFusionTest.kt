package de.marcely.fytplusplus

import de.marcely.fytplusplus.speedfusion.Calibration
import de.marcely.fytplusplus.speedfusion.CanSpeed
import de.marcely.fytplusplus.speedfusion.DeadReckoner
import de.marcely.fytplusplus.speedfusion.Errors
import de.marcely.fytplusplus.speedfusion.Fix
import de.marcely.fytplusplus.speedfusion.FusionController
import de.marcely.fytplusplus.speedfusion.FusionData
import de.marcely.fytplusplus.speedfusion.Geo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedFusionTest {

    private class Recorder : FusionController.Output {
        val published = mutableListOf<Fix>()
        var replacing = false
        var saved: FusionData? = null
        override fun publish(fix: Fix) {
            published += fix
            replacing = true
        }

        override fun release() {
            replacing = false
        }

        override fun save(data: FusionData) {
            saved = data
        }
    }

    private val output = Recorder()
    private val controller = FusionController(output).apply { allowed = true }

    /** A car driving north at 72 km/h = 20 m/s. */
    private fun truth(second: Int): Fix {
        val (lat, lon) = Geo.move(50.0, 8.0, 0.0, 20.0 * second)
        return Fix(lat, lon, 5f, second * 1000L, speed = 20f, bearing = 0f)
    }

    private fun drive(seconds: IntRange, gps: Boolean, speed: Float? = 72f) {
        for (second in seconds) {
            speed?.let { controller.onSpeed(it, second * 1000L) }
            if (gps) controller.onFix(truth(second))
            controller.tick(second * 1000L)
        }
    }

    @Test
    fun speedFrame() {
        assertEquals(72.5f, CanSpeed.parse(intArrayOf(7, 0x7D, 0x03, 0x52, 0x1C))!!, 0.001f)
        assertNull(CanSpeed.parse(intArrayOf(7, 0x7D, 0x08, 0x52, 0x1C)))
        assertNull(CanSpeed.parse(intArrayOf(5, 0x7D, 0x03)))
        // Sent when the ignition goes off (car log 20-12, 02:58:24).
        assertNull(CanSpeed.parse(intArrayOf(7, 0x7D, 0x03, 0x9C, 0x63)))
    }

    @Test
    fun supportIsWhatTheCanboxShows() {
        assertEquals(CanSpeed.Support.SUPPORTED, CanSpeed.support(1442147, speedSeen = true, noSpeedWhileDriving = false))
        assertEquals(CanSpeed.Support.WAITING, CanSpeed.support(1442147, speedSeen = false, noSpeedWhileDriving = false))
        assertEquals(CanSpeed.Support.UNSUPPORTED, CanSpeed.support(1442147, speedSeen = false, noSpeedWhileDriving = true))
        assertEquals(CanSpeed.Support.UNKNOWN, CanSpeed.support(null, speedSeen = true, noSpeedWhileDriving = false))
        // Raise Hyundai/Kia (Sorento 2018) keeps its own, finer frame; everything else takes 1031.
        assertTrue(CanSpeed.hasPreciseFrame(2031978))
        assertFalse(CanSpeed.hasPreciseFrame(1442147))
        assertEquals(88f, CanSpeed.shared(88)!!, 0f)
        assertNull(CanSpeed.shared(255))
        assertNull(CanSpeed.shared(-1))
    }

    @Test
    fun deadReckonerFollowsSpeedAndTurns() {
        val reckoner = DeadReckoner(Fix(50.0, 8.0, 5f, 0L, bearing = 0f))
        reckoner.advance(10_000, 10f)
        assertEquals(100.0, Geo.distance(Fix(50.0, 8.0, 0f, 0L), reckoner.position(true)), 0.5)
        reckoner.advance(11_000, 10f, turn = 90f)
        assertEquals(90f, reckoner.position(true).bearing!!, 0.01f)
    }

    @Test
    fun gpsIsLeftAloneWhileItWorks() {
        drive(0..60, gps = true)
        assertTrue(output.published.isEmpty())
    }

    @Test
    fun gapIsBridgedAndJudgedWhenGpsReturns() {
        drive(0..10, gps = true)
        drive(11..20, gps = false)
        assertTrue(output.replacing)
        assertEquals(FusionController.Phase.BRIDGING, controller.phase)
        assertEquals(0.0, Geo.distance(truth(20), output.published.last()), 2.0)

        drive(21..21, gps = true)
        assertTrue(!output.replacing)
        val gaps = controller.data.gaps
        assertEquals(1, gaps.count)
        assertTrue(gaps.averageWith < 5)
        assertEquals(220.0, gaps.averageWithout, 1.0)
        assertTrue(gaps.improvement!! > 95)
    }

    @Test
    fun estimateIsJudgedWhenGpsMeasuredNotAtTheTick() {
        // Ticks run 0.8 s after each fix, as they do when the two aren't in step.
        fun driveOffset(seconds: IntRange, gps: Boolean) {
            for (second in seconds) {
                controller.onSpeed(72f, second * 1000L)
                if (gps) controller.onFix(truth(second))
                controller.tick(second * 1000L + 800)
            }
        }
        driveOffset(0..10, gps = true)
        driveOffset(11..21, gps = false)
        // The fix measured at 21.0 s arrives after the tick at 21.8 s.
        controller.onFix(truth(21))
        // 0.8 s at 20 m/s would put a tick-based judgement 16 m off.
        assertTrue(controller.data.gaps.averageWith.toString(), controller.data.gaps.averageWith < 2)
    }

    @Test
    fun noPracticeFromAHeadingAtWalkingPace() {
        controller.allowed = false
        for (second in 0..65) {
            controller.onSpeed(7f, second * 1000L)
            val (lat, lon) = Geo.move(50.0, 8.0, 0.0, 2.0 * second)
            controller.onFix(Fix(lat, lon, 5f, second * 1000L, speed = 2f, bearing = 0f))
            controller.tick(second * 1000L)
        }
        assertEquals(0, controller.data.practice.count)
    }

    @Test
    fun oldPositionDoesNotEndTheGap() {
        drive(0..10, gps = true)
        drive(11..15, gps = false)
        controller.onFix(truth(10))
        assertEquals(FusionController.Phase.BRIDGING, controller.phase)
    }

    @Test
    fun estimateStepsAsideToLookForGps() {
        drive(0..10, gps = true)
        drive(11..28, gps = false)
        assertEquals(FusionController.Phase.CHECKING, controller.phase)
        assertTrue(!output.replacing)
        drive(29..33, gps = false)
        assertEquals(FusionController.Phase.BRIDGING, controller.phase)
        assertTrue(output.replacing)
    }

    @Test
    fun silentCanboxEndsTheGap() {
        drive(0..10, gps = true)
        drive(11..15, gps = false)
        drive(16..50, gps = false, speed = null)
        assertEquals(FusionController.Phase.GPS, controller.phase)
        assertTrue(!output.replacing)
        // Not again without a new position.
        drive(51..55, gps = false)
        assertTrue(!output.replacing)
    }

    @Test
    fun steadySpeedNeedsNoNewFrames() {
        // The canbox only reports changes: a quiet stretch at a steady speed is no loss of speed.
        drive(0..10, gps = true)
        drive(11..28, gps = false, speed = null)
        assertNotNull(controller.speed(28_000L))
        assertTrue(controller.phase != FusionController.Phase.GPS)
    }

    @Test
    fun nothingIsReplacedWhenNotAllowedOrStanding() {
        controller.allowed = false
        drive(0..10, gps = true)
        drive(11..20, gps = false)
        assertTrue(output.published.isEmpty())

        controller.allowed = true
        drive(21..25, gps = true)
        drive(26..40, gps = false, speed = 0f)
        assertTrue(output.published.isEmpty())
    }

    @Test
    fun practiceRunsCheckTheEstimateWithoutReplacingGps() {
        controller.allowed = false
        drive(0..65, gps = true)
        assertTrue(controller.data.practice.count >= 2)
        assertTrue(controller.data.practice.averageWith < 5)
        assertTrue(output.published.isEmpty())
    }

    @Test
    fun calibrationCorrectsAndNoticesBadSpeed() {
        var close = Calibration()
        repeat(80) { close = close.add(canbox = 100f, gps = 97f) }
        assertEquals(Calibration.Quality.GOOD, close.quality)
        assertEquals(97f, close.correct(100f), 0.1f)

        var wrong = Calibration()
        repeat(80) { wrong = wrong.add(canbox = 100f, gps = 62f) }
        assertEquals(Calibration.Quality.POOR, wrong.quality)
    }

    @Test
    fun dataSurvivesSaving() {
        val data = FusionData(Errors(2, 500.0, 30.0, 400.0), Errors(), Calibration(70, 0.98f, 1.2f))
        assertEquals(data, FusionData.parse(data.serialize()))
        assertEquals(FusionData(), FusionData.parse("garbage"))
        assertNull(Errors().improvement)
        assertEquals(-50, Errors(1, 100.0, 150.0, 100.0).improvement)
    }
}
