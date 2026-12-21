package de.marcely.fytplusplus

import de.marcely.fytplusplus.canbus.tunnel.DistanceCountdown
import de.marcely.fytplusplus.canbus.tunnel.Maneuver
import de.marcely.fytplusplus.canbus.tunnel.NavigationState
import de.marcely.fytplusplus.canbus.tunnel.RouteProgress
import de.marcely.fytplusplus.canbus.tunnel.roundedTurnDistance
import org.junit.Assert.assertEquals
import org.junit.Test

class DistanceCountdownTest {

    private fun at(meters: Int) = NavigationState(metersToTurn = meters, maneuver = Maneuver.RIGHT)

    @Test
    fun countsDownOnlyWhenTheNextValueIsLate_andTakesIt() {
        val countdown = DistanceCountdown()
        assertEquals(500, countdown.apply(at(500), 20f, 0)!!.metersToTurn)
        assertEquals(500, countdown.apply(at(500), 20f, 1250)!!.metersToTurn)
        // Late: the whole way since the value counts.
        assertEquals(470, countdown.apply(at(500), 20f, 1500)!!.metersToTurn)
        assertEquals(460, countdown.apply(at(500), 20f, 2000)!!.metersToTurn)
        assertEquals(455, countdown.apply(at(455), 20f, 2250)!!.metersToTurn)
    }

    @Test
    fun roundsInFinerStepsCloserToTheTurn() {
        assertEquals(1600, roundedTurnDistance(1571))
        assertEquals(500, roundedTurnDistance(478))
        assertEquals(60, roundedTurnDistance(64))
        assertEquals(10, roundedTurnDistance(1))
        assertEquals(0, roundedTurnDistance(0))
    }

    @Test
    fun standsStill_whenTheAppStopsSendingNewValues() {
        val countdown = DistanceCountdown()
        countdown.apply(at(500), 20f, 0)
        assertEquals(440, countdown.apply(at(500), 20f, 3000)!!.metersToTurn)
        assertEquals(440, countdown.apply(at(500), 20f, 60_000)!!.metersToTurn)
    }

    @Test
    fun neverSaysArrivedByItself() {
        val countdown = DistanceCountdown()
        countdown.apply(at(10), 30f, 0)
        assertEquals(1, countdown.apply(at(10), 30f, 2000)!!.metersToTurn)
        assertEquals(0, countdown.apply(at(0), 30f, 2250)!!.metersToTurn)
    }

    @Test
    fun leavesTheValueWithoutSpeed_andWhileRerouting() {
        val countdown = DistanceCountdown()
        countdown.apply(at(500), null, 0)
        assertEquals(500, countdown.apply(at(500), null, 2000)!!.metersToTurn)
        val rerouting = at(500).copy(progress = RouteProgress.REROUTING)
        assertEquals(500, countdown.apply(rerouting, 20f, 2500)!!.metersToTurn)
        // Counting starts afresh afterwards.
        assertEquals(500, countdown.apply(at(500), 20f, 2750)!!.metersToTurn)
    }
}
