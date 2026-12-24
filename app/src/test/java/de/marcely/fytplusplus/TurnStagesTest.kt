package de.marcely.fytplusplus

import de.marcely.fytplusplus.canbus.tunnel.CanboxExtra
import de.marcely.fytplusplus.canbus.tunnel.CanboxPlanner
import de.marcely.fytplusplus.canbus.tunnel.CanboxProtocol
import de.marcely.fytplusplus.canbus.tunnel.CarSnapshot
import de.marcely.fytplusplus.canbus.tunnel.Maneuver
import de.marcely.fytplusplus.canbus.tunnel.NavigationState
import de.marcely.fytplusplus.canbus.tunnel.RouteProgress
import de.marcely.fytplusplus.canbus.tunnel.TurnStage
import de.marcely.fytplusplus.canbus.tunnel.TurnStages
import de.marcely.fytplusplus.canbus.tunnel.TurnViews
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TurnStagesTest {
    private fun kmh(v: Int) = v / 3.6f

    private fun TurnStages.at(meters: Int, speed: Float?, maneuver: Maneuver? = Maneuver.EXIT_RIGHT) =
        apply(NavigationState(meters, maneuver), speed)!!.stage

    private fun type(navigation: NavigationState, isLeftHand: Boolean = false) =
        TurnViews.of(navigation, emptyMap(), isLeftHand)!!.displayType

    @Test
    fun farAwayTheStreetIsFollowed_thenTheSymbolAndTheJunctionCome() {
        val stages = TurnStages()
        assertEquals(TurnStage.FOLLOW, stages.at(12_000, kmh(130)))
        assertEquals(TurnStage.FOLLOW, stages.at(4_001, kmh(130)))
        assertEquals(TurnStage.SYMBOL, stages.at(4_000, kmh(130)))
        assertEquals(TurnStage.SYMBOL, stages.at(740, kmh(130)))
        assertEquals(TurnStage.DETAIL, stages.at(720, kmh(130)))
    }

    @Test
    fun onNormalStreetsTheSymbolComesAtOneKilometre() {
        val stages = TurnStages()
        assertEquals(TurnStage.FOLLOW, stages.at(3_000, kmh(100), Maneuver.LEFT))
        assertEquals(TurnStage.FOLLOW, stages.at(1_001, kmh(100), Maneuver.LEFT))
        assertEquals(TurnStage.SYMBOL, stages.at(1_000, kmh(100), Maneuver.LEFT))
        assertEquals(TurnStage.DETAIL, stages.at(200, kmh(50), Maneuver.LEFT))
    }

    @Test
    fun aHighwayIsKnownByTheRoadTheLastManeuverLedTo() {
        val stages = TurnStages()
        fun at(meters: Int, maneuver: Maneuver, road: String) =
            stages.apply(NavigationState(meters, maneuver, road), kmh(80))!!.stage
        assertEquals(TurnStage.SYMBOL, at(400, Maneuver.MERGE, "A27 Richtung Bremen"))
        // On the A 27 now, in slow traffic.
        assertEquals(TurnStage.SYMBOL, at(3_500, Maneuver.FORK_LEFT, "Lilienthaler Str."))
        assertEquals(TurnStage.DETAIL, at(100, Maneuver.FORK_LEFT, "Lilienthaler Str."))
        // Off it again.
        assertEquals(TurnStage.FOLLOW, at(3_500, Maneuver.LEFT, "Am Markt 3"))
        // Neither a house number nor a federal road is a motorway.
        assertEquals(TurnStage.FOLLOW, at(2_500, Maneuver.RIGHT, "B 6"))
        assertEquals(TurnStage.FOLLOW, at(2_500, Maneuver.LEFT, "L 156"))
    }

    @Test
    fun aReachedStageStaysUntilTheNextManeuver() {
        val stages = TurnStages()
        assertEquals(TurnStage.SYMBOL, stages.at(3_990, kmh(130)))
        assertEquals(TurnStage.SYMBOL, stages.at(4_010, kmh(130)))
        assertEquals(TurnStage.DETAIL, stages.at(500, kmh(130)))
        // Braking for the exit.
        assertEquals(TurnStage.DETAIL, stages.at(400, kmh(30)))
        // Another exit of the same kind, far away.
        assertEquals(TurnStage.FOLLOW, stages.at(9_000, kmh(100)))
        // Another maneuver at a similar distance.
        assertEquals(TurnStage.DETAIL, stages.at(100, kmh(50), Maneuver.LEFT))
        assertEquals(TurnStage.SYMBOL, stages.at(350, kmh(50), Maneuver.RIGHT))
    }

    @Test
    fun theJunctionComesInTimeForTheSpeed() {
        assertEquals(208, TurnStages.detailMeters(Maneuver.LEFT, kmh(50)))
        assertEquals(277, TurnStages.detailMeters(Maneuver.ROUNDABOUT, kmh(50)))
        assertEquals(1000, TurnStages.detailMeters(Maneuver.EXIT_RIGHT, kmh(200)))
        assertEquals(150, TurnStages.detailMeters(Maneuver.LEFT, 0f))
        assertEquals(300, TurnStages.detailMeters(Maneuver.LEFT, null))
        assertEquals(400, TurnStages.detailMeters(Maneuver.ROUNDABOUT, null))
    }

    @Test
    fun whileLoadingOrWithoutADistanceNothingChanges() {
        val stages = TurnStages()
        assertNull(stages.apply(null, 10f))
        val rerouting = NavigationState(9_000, Maneuver.LEFT, progress = RouteProgress.REROUTING)
        assertEquals(rerouting, stages.apply(rerouting, 10f))
        assertEquals(0x0A, type(rerouting.copy(stage = TurnStage.FOLLOW)))
    }

    @Test
    fun eachStageHasItsPicture() {
        val exit = NavigationState(12_000, Maneuver.EXIT_RIGHT)
        assertEquals(0x40, type(exit.copy(stage = TurnStage.FOLLOW)))
        assertEquals(0xAD, type(exit.copy(stage = TurnStage.SYMBOL)))
        assertEquals(0xAD, type(exit.copy(stage = TurnStage.DETAIL)))
        val left = NavigationState(1_000, Maneuver.LEFT)
        assertEquals(0x46, type(left.copy(stage = TurnStage.SYMBOL)))
        assertEquals(0x0D, type(left))
        assertEquals(0x24, TurnViews.of(left.copy(stage = TurnStage.SYMBOL), mapOf(Maneuver.LEFT to 0x24), false)!!.direction)
        assertEquals(0x91, type(NavigationState(1_000, Maneuver.FORK_LEFT, stage = TurnStage.SYMBOL)))
        assertEquals(0x02, type(NavigationState(1_000, Maneuver.ARRIVE, stage = TurnStage.SYMBOL)))
    }

    @Test
    fun roundaboutSymbols_nameTheSameExitAsTheDetailedView() {
        fun symbol(angle: Int, clockwise: Boolean) = type(
            NavigationState(1_000, Maneuver.ROUNDABOUT, roundaboutExitAngle = angle, isRoundaboutClockwise = clockwise, stage = TurnStage.SYMBOL),
        )
        // Anti-clockwise: 180 ahead, 90 right, 270 left, 360 back.
        assertEquals(listOf(0x60, 0x63, 0x69, 0x66), listOf(180, 90, 270, 360).map { symbol(it, false) })
        assertEquals(listOf(0xC0, 0xC9, 0xC3, 0xC6), listOf(180, 90, 270, 360).map { symbol(it, true) })
    }

    @Test
    fun theFrameCarriesTheWholeDistance() {
        val car = CarSnapshot(navigation = NavigationState(12_000, Maneuver.EXIT_RIGHT, stage = TurnStage.FOLLOW))
        val turn = CanboxPlanner.plan(setOf(CanboxExtra.TURN_ARROWS), car, emptyMap()).frames[CanboxProtocol.slot(0x115)]!!
        assertEquals("40 00 00 00 2e e0", turn.take(6).joinToString(" ") { "%02x".format(it) })
    }
}
