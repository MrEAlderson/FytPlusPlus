package de.marcely.fytplusplus

import de.marcely.fytplusplus.canbus.tunnel.ArrowAngle
import de.marcely.fytplusplus.canbus.tunnel.Bearing
import de.marcely.fytplusplus.canbus.tunnel.Branch
import de.marcely.fytplusplus.canbus.tunnel.CanboxFrames
import de.marcely.fytplusplus.canbus.tunnel.CanboxFrames.Display
import de.marcely.fytplusplus.canbus.tunnel.CanboxFrames.HighwayNext
import de.marcely.fytplusplus.canbus.tunnel.Maneuver
import de.marcely.fytplusplus.canbus.tunnel.NavigationState
import de.marcely.fytplusplus.canbus.tunnel.RoundaboutExit
import de.marcely.fytplusplus.canbus.tunnel.TurnView
import de.marcely.fytplusplus.canbus.tunnel.TurnViews
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What was learned from a real car about 0x115's display types and directions. These are the facts: if one of
 * these fails, the code drifted from the car, not the other way round.
 */
class TurnViewDefinitionsTest {

    @Test
    fun displayTypes() {
        assertEquals(1, Display.PREPARING)
        assertEquals(2, Display.ARRIVING)
        assertEquals(3, Display.ARRIVED)
        assertEquals(8, Display.NO_NAVIGATION)
        assertEquals(9, Display.CALCULATING)
        assertEquals(0x0A, Display.RECALCULATING)
        assertEquals(0x0D, Display.FORWARD_STREET)
        assertEquals(0x19, Display.SPLIT)
        assertEquals(0x1F, Display.U_TURN)
        assertEquals(0x20, Display.ROUNDABOUT_ANTICLOCKWISE)
        assertEquals(0x21, Display.ROUNDABOUT_CLOCKWISE)
        assertEquals(listOf(0x11, 0x12, 0x13, 0x14, 0x17, 0x18), TurnView.CrossingKind.entries.map { it.displayType })
        assertEquals(listOf(0x2B, 0x2C, 0x2D, 0x2E), TurnView.HighwaysKind.entries.map { it.displayType })
        assertEquals(listOf(0, 1, 9, 0x0A), TurnView.Loading.entries.map { it.displayType })
    }

    @Test
    fun arrowRing_isThreePerStep_withTheArrowOnEverySecondSide() {
        // 0 ahead; right 3 6 9 0C 0F 12 15; 18 no arrow; left 1B 1E 21 24 27 2A 2D.
        assertEquals(0, ArrowAngle.AHEAD.direction)
        assertEquals(listOf(3, 6, 9, 0x0C, 0x0F, 0x12, 0x15), (1..7).map { ArrowAngle.right(it).direction })
        assertEquals(0x18, ArrowAngle.NONE.direction)
        assertEquals(listOf(0x2D, 0x2A, 0x27, 0x24, 0x21, 0x1E, 0x1B), (1..7).map { ArrowAngle.left(it).direction })
    }

    @Test
    fun arrowCodes_thatAreNotAPositionAreRejected() {
        assertNull(ArrowAngle.ofCode(1))
        assertNull(ArrowAngle.ofCode(0x13))
        assertNull(ArrowAngle.ofCode(0x2E))
        assertNull(ArrowAngle.ofCode(-3))
        assertNull(ArrowAngle.ofCode(0x30))
        assertEquals(ArrowAngle.right(4), ArrowAngle.ofCode(0x0C))
        assertThrows(IllegalArgumentException::class.java) { ArrowAngle.right(0) }
        assertThrows(IllegalArgumentException::class.java) { ArrowAngle.left(8) }
    }

    @Test
    fun arrivalBearing_goesRoundInSixteenSteps() {
        // 0 front, 3 1/4 front right, 6, 9, 0C right, 0F, 12, 15, 18 back, 24 left, 2D 1/4 front left.
        assertEquals(0, Bearing.AHEAD.direction)
        assertEquals(0x0C, Bearing.RIGHT.direction)
        assertEquals(0x18, Bearing.BEHIND.direction)
        assertEquals(0x24, Bearing.LEFT.direction)
        assertEquals(0x2D, Bearing.ofStep(15).direction)
        assertEquals(3, Bearing.ofDegrees(22.5f).direction)
        assertEquals(0x0C, Bearing.ofDegrees(90f).direction)
        assertEquals(0x2D, Bearing.ofDegrees(-22.5f).direction)
        assertEquals(0, Bearing.ofDegrees(360f).direction)
        assertThrows(IllegalArgumentException::class.java) { Bearing.ofStep(16) }
    }

    @Test
    fun roundaboutExits_haveTheEstimatedShares() {
        // Right 0 3 6 9 0C 0F 12 15 18 = 0 10 25 40 50 60 75 85 100 %; left 1B..2D = 85 75 60 50 40 25 10 %.
        val right = listOf(0, 3, 6, 9, 0x0C, 0x0F, 0x12, 0x15, 0x18).map { RoundaboutExit.ofCode(it)!!.share }
        assertEquals(listOf(0, 10, 25, 40, 50, 60, 75, 85, 100), right)
        val left = listOf(0x1B, 0x1E, 0x21, 0x24, 0x27, 0x2A, 0x2D).map { RoundaboutExit.ofCode(it)!!.share }
        assertEquals(listOf(85, 75, 60, 50, 40, 25, 10), left)
        assertNull(RoundaboutExit.ofCode(0x13))
    }

    @Test
    fun branchDirections_areTheFirstOfTheirThreeCodes() {
        assertEquals(0, Branch.PAST.direction)
        assertEquals(0x0C, Branch.RIGHT.direction)
        assertEquals(0x24, Branch.LEFT.direction)
    }

    @Test
    fun viewsRefuseWhatTheirDisplayCannotShow() {
        assertThrows(IllegalArgumentException::class.java) { TurnView.Split(Branch.PAST) }
        assertThrows(IllegalArgumentException::class.java) { TurnView.UTurn(Branch.PAST) }
        assertThrows(IllegalArgumentException::class.java) { TurnView.Crossing(TurnView.CrossingKind.RIGHT, Branch.LEFT) }
        assertThrows(IllegalArgumentException::class.java) { TurnView.TwoHighways(TurnView.HighwaysKind.RIGHT_RISES, Branch.PAST) }
        // A crossing may be driven past, or into on its own side.
        assertEquals(0, TurnView.Crossing(TurnView.CrossingKind.LEFT, Branch.PAST).direction)
        assertEquals(0x24, TurnView.Crossing(TurnView.CrossingKind.LEFT_ALSO_FORWARD, Branch.LEFT).direction)
    }

    @Test
    fun highwayViews_coverTheKnownRangeOnly() {
        assertNull(TurnView.Highway.of(0x3F))
        assertNull(TurnView.Highway.of(0xCC))
        assertNull(TurnView.Highway.of(0xFF))
        assertTrue(TurnView.Highway.isKnown(0x40))
        assertTrue(TurnView.Highway.isKnown(HighwayNext.EXIT_RIGHT))
        assertTrue(TurnView.Highway.isKnown(HighwayNext.clockwise(HighwayNext.ROUNDABOUT_LEFT)))
        assertEquals(0xC9, HighwayNext.clockwise(HighwayNext.ROUNDABOUT_LEFT))
        assertFalse(TurnView.Highway.isKnown(0x2B))
    }

    @Test
    fun destinationPoints_goInThreesFromTheSeventies() {
        assertEquals(0x70, HighwayNext.ARRIVE)
        assertEquals(0x71, HighwayNext.ARRIVE_RIGHT)
        assertEquals(0x72, HighwayNext.ARRIVE_LEFT)
        assertEquals(0x73, HighwayNext.arriveAtPoint(1, 0))
        assertEquals(0x78, HighwayNext.arriveAtPoint(2, 2))
        assertEquals(0x7E, HighwayNext.arriveAtPoint(4, 2))
        assertEquals(0x8A, HighwayNext.walkToPoint(1))
        assertEquals(0x8D, HighwayNext.walkToPoint(4))
    }

    @Test
    fun frames_carryTheViewsBytes() {
        val bytes = { v: TurnView, m: Int -> CanboxFrames.turn(v, m).map { it.toInt() and 0xFF } }
        assertEquals(0x0D, bytes(TurnView.Arrow(ArrowAngle.right(4)), 100)[0])
        assertEquals(0x0C, bytes(TurnView.Arrow(ArrowAngle.right(4)), 100)[3])
        assertEquals(listOf(0x02, 0, 0, 0x0C), bytes(TurnView.Arriving(Bearing.RIGHT), 40).take(4))
        assertEquals(listOf(0x08, 0, 0, 0x18), CanboxFrames.compass(180f).map { it.toInt() and 0xFF }.take(4))
        assertEquals(listOf(0x21, 0, 0, 0x24), bytes(TurnView.Roundabout(RoundaboutExit.LEFT, true), 5).take(4))
    }

    @Test
    fun arrival_showsWhereTheDestinationIs_onDisplayTwo() {
        fun view(m: Maneuver, meters: Int = 50) = TurnViews.of(NavigationState(metersToTurn = meters, maneuver = m), emptyMap(), false)
        // Still far off: straight ahead, whichever side it will be on.
        assertEquals(TurnView.Arriving(Bearing.AHEAD), view(Maneuver.ARRIVE_LEFT, 323))
        assertEquals(TurnView.Arriving(Bearing.AHEAD), view(Maneuver.ARRIVE_RIGHT, 51))
        assertEquals(TurnView.Arriving(Bearing.AHEAD), view(Maneuver.ARRIVE))
        assertEquals(TurnView.Arriving(Bearing.RIGHT), view(Maneuver.ARRIVE_RIGHT))
        assertEquals(TurnView.Arriving(Bearing.LEFT), view(Maneuver.ARRIVE_LEFT))
        assertEquals(TurnView.Arrived, TurnViews.of(NavigationState(metersToTurn = 0, maneuver = Maneuver.ARRIVE), emptyMap(), false))
    }

    @Test
    fun uTurnsAndForksPickTheirOwnViews_andUnusableArrowCodesShowNoArrow() {
        fun view(m: Maneuver, arrows: Map<Maneuver, Int> = emptyMap()) =
            TurnViews.of(NavigationState(metersToTurn = 80, maneuver = m), arrows, false)
        assertEquals(TurnView.UTurn(Branch.LEFT), view(Maneuver.U_TURN_LEFT))
        assertEquals(TurnView.Split(Branch.RIGHT), view(Maneuver.FORK_RIGHT))
        assertEquals(TurnView.Arrow(ArrowAngle.NONE), view(Maneuver.LEFT, mapOf(Maneuver.LEFT to 0x13)))
        assertEquals(TurnView.Arrow(ArrowAngle.left(2)), view(Maneuver.LEFT, mapOf(Maneuver.LEFT to 0x2A)))
        assertEquals(TurnView.Arrow(ArrowAngle.NONE), view(Maneuver.LEFT))
    }

    @Test
    fun defaultArrows_matchTheirMeaning() {
        assertEquals(ArrowAngle.right(1), TurnViews.defaultArrow(Maneuver.SLIGHT_RIGHT))
        assertEquals(0x0C, TurnViews.defaultArrow(Maneuver.RIGHT)!!.direction)
        assertEquals(0x24, TurnViews.defaultArrow(Maneuver.LEFT)!!.direction)
        for (m in Maneuver.entries) assertEquals(m.name, TurnViews.usesArrow(m), TurnViews.defaultArrow(m) != null)
    }
}
