package de.marcely.fytplusplus.canbus.tunnel

/*
 * What byte 0 (display type) and byte 3 (direction) of 0x115 mean is learned from a real car and differs per
 * display type. Instead of two loose Ints, each view below only accepts the direction type its display takes,
 * and builds both bytes itself: a value meant for one view can't be passed to another, and an invalid byte
 * (from a preference or typed by hand) is turned away at the edge with `ofCode(...)`, which returns null.
 *
 * The direction byte is a ring of 16 positions, `step * 3`, for every view that draws one (the bytes just
 * above a position show the same). Which angle a position stands for depends on the view.
 */

private const val STEPS = 16

/** The direction byte of ring position [step] (0..15). */
private fun ringCode(step: Int): Int = step * 3

/** The ring position of a direction byte, null if the byte isn't exactly one. */
private fun ringStep(code: Int): Int? = if (code in 0 until STEPS * 3 && code % 3 == 0) code / 3 else null

/**
 * The arrow of display 0D: 0 ahead, 1..7 to the right in steps of about 25 degrees (7 almost back), 8 no arrow,
 * 9..15 the same to the left (15 is one step to the left of ahead). Right is 3, 6, 9, 0C, 0F, 12, 15; no arrow
 * is 18; left is 1B, 1E, 21, 24, 27, 2A, 2D.
 */
@JvmInline
value class ArrowAngle private constructor(private val step: Int) {
    val direction: Int get() = ringCode(step)

    companion object {
        val AHEAD = ArrowAngle(0)
        /** A street without any arrow. */
        val NONE = ArrowAngle(8)

        /** [steps] x 25 degrees to the right, 1..7. */
        fun right(steps: Int): ArrowAngle {
            require(steps in 1..7) { "Arrows turn 1..7 steps, not $steps" }
            return ArrowAngle(steps)
        }

        /** [steps] x 25 degrees to the left, 1..7. */
        fun left(steps: Int): ArrowAngle {
            require(steps in 1..7) { "Arrows turn 1..7 steps, not $steps" }
            return ArrowAngle(STEPS - steps)
        }

        /** The arrow for a direction byte; null if the display shows nothing for it. */
        fun ofCode(code: Int): ArrowAngle? = ringStep(code)?.let { ArrowAngle(it) }
    }
}

/**
 * Where something is around the car, as the compass (display 8) and the arrival (display 2) draw it: 16 positions
 * of 22.5 degrees clockwise, 0 ahead, 4 right (0C), 8 behind (18), 12 left (24), 15 one step left of ahead (2D).
 */
@JvmInline
value class Bearing private constructor(private val step: Int) {
    val direction: Int get() = ringCode(step)

    companion object {
        val AHEAD = Bearing(0)
        val RIGHT = Bearing(4)
        val BEHIND = Bearing(8)
        val LEFT = Bearing(12)

        fun ofStep(step: Int): Bearing {
            require(step in 0 until STEPS) { "A bearing has 16 positions, not $step" }
            return Bearing(step)
        }

        /** [degrees] clockwise from straight ahead, any value. */
        fun ofDegrees(degrees: Float): Bearing = Bearing(Math.floorMod(Math.round(degrees / 22.5f), STEPS))

        fun ofCode(code: Int): Bearing? = ringStep(code)?.let { Bearing(it) }
    }
}

/**
 * The exit of a roundabout (displays 20 and 21; both show the same exit for the same value). The ring is the way
 * round in 16 positions: 0 the exit straight ahead, 1..7 exits to the right that are [share] percent of the way to
 * the entry, 8 the entry itself, 9..15 the same to the left. The shares are estimated from the picture.
 */
@JvmInline
value class RoundaboutExit private constructor(private val step: Int) {
    val direction: Int get() = ringCode(step)

    /** About how far round from straight ahead, in percent (the table is an estimate). */
    val share: Int get() = SHARES[step]

    companion object {
        private val SHARES = intArrayOf(0, 10, 25, 40, 50, 60, 75, 85, 100, 85, 75, 60, 50, 40, 25, 10)

        val AHEAD = RoundaboutExit(0)
        /** Same as the way in. */
        val ENTRY = RoundaboutExit(8)
        val RIGHT = RoundaboutExit(4)
        val LEFT = RoundaboutExit(12)

        /**
         * The exit [offset] degrees from straight ahead, -180..180, positive to the right, 180 back to the entry.
         */
        fun ofOffset(offset: Int): RoundaboutExit {
            val shareWanted = Math.abs(offset.coerceIn(-180, 180)) * 100 / 180
            // Back where one came from has no side.
            val isLeft = offset < 0 && offset != -180
            val steps = if (isLeft) 9..15 else 0..8
            return RoundaboutExit(steps.minByOrNull { Math.abs(SHARES[it] - shareWanted) } ?: 0)
        }

        fun ofCode(code: Int): RoundaboutExit? = ringStep(code)?.let { RoundaboutExit(it) }
    }
}

/** Which of two ways, or none, a view's direction names: split, U-turn and crossings. */
enum class Branch(val direction: Int) {
    /** Past it: 0-2. */
    PAST(0),
    /** Right: 0C-0E. */
    RIGHT(0x0C),
    /** Left: 24-26. */
    LEFT(0x24),
}

/** What the cluster's turn view (0x115) shows: its display type and the direction that display takes. */
sealed interface TurnView {
    val displayType: Int
    val direction: Int

    /** The loading circle, with the text some of them carry. */
    enum class Loading(override val displayType: Int) : TurnView {
        PLAIN(0), PREPARING(1), CALCULATING(9), RECALCULATING(0x0A);

        override val direction: Int get() = 0
    }

    /** No navigation: the compass. */
    data class Compass(val bearing: Bearing) : TurnView {
        override val displayType: Int get() = CanboxFrames.Display.NO_NAVIGATION
        override val direction: Int get() = bearing.direction
    }

    /** About to arrive; [destination] is where it is around the car. */
    data class Arriving(val destination: Bearing) : TurnView {
        override val displayType: Int get() = CanboxFrames.Display.ARRIVING
        override val direction: Int get() = destination.direction
    }

    object Arrived : TurnView {
        override val displayType: Int get() = CanboxFrames.Display.ARRIVED
        override val direction: Int get() = 0
    }

    data class Arrow(val angle: ArrowAngle) : TurnView {
        override val displayType: Int get() = CanboxFrames.Display.FORWARD_STREET
        override val direction: Int get() = angle.direction
    }

    /** Our street splits: take the right or the left one. */
    data class Split(val take: Branch) : TurnView {
        init { require(take != Branch.PAST) { "A split is taken to a side" } }
        override val displayType: Int get() = CanboxFrames.Display.SPLIT
        override val direction: Int get() = take.direction
    }

    /** Turning around on the street one is in (0D with a sharp arrow is the U-turn onto another street). */
    data class UTurn(val side: Branch) : TurnView {
        init { require(side != Branch.PAST) { "A U-turn is made to a side" } }
        override val displayType: Int get() = CanboxFrames.Display.U_TURN
        override val direction: Int get() = side.direction
    }

    data class Roundabout(val exit: RoundaboutExit, val isClockwise: Boolean) : TurnView {
        override val displayType: Int
            get() = if (isClockwise) CanboxFrames.Display.ROUNDABOUT_CLOCKWISE else CanboxFrames.Display.ROUNDABOUT_ANTICLOCKWISE
        override val direction: Int get() = exit.direction
    }

    /**
     * A crossing on [side]. [move] is Branch.PAST (drive on) or the crossing's own side (drive into it, then on
     * where [kind] says).
     */
    data class Crossing(val kind: CrossingKind, val move: Branch) : TurnView {
        init { require(move == Branch.PAST || move == kind.side) { "A ${kind.side} crossing can't be taken to $move" } }
        override val displayType: Int get() = kind.displayType
        override val direction: Int get() = move.direction
    }

    enum class CrossingKind(val displayType: Int, val side: Branch) {
        RIGHT(0x11, Branch.RIGHT),
        LEFT(0x12, Branch.LEFT),
        /** The crossed road also continues forward on that side. */
        RIGHT_ALSO_FORWARD(0x13, Branch.RIGHT),
        LEFT_ALSO_FORWARD(0x14, Branch.LEFT),
        /** The crossing can't be continued after the crossed road. */
        RIGHT_NO_CONTINUATION(0x17, Branch.RIGHT),
        LEFT_NO_CONTINUATION(0x18, Branch.LEFT),
    }

    /** Two highways side by side: stay on / change to the [move] one. */
    data class TwoHighways(val kind: HighwaysKind, val move: Branch) : TurnView {
        init { require(move != Branch.PAST) { "Two highways: right or left" } }
        override val displayType: Int get() = kind.displayType
        override val direction: Int get() = move.direction
    }

    /** 2B: the right one rises; 2C: the left one; 2D: the right one is a tunnel; 2E: the left one. */
    enum class HighwaysKind(val displayType: Int) {
        RIGHT_RISES(0x2B), LEFT_RISES(0x2C), RIGHT_TUNNEL(0x2D), LEFT_TUNNEL(0x2E)
    }

    /**
     * The views from 0x40 on: highway and next-turn views. The direction does not change what they show, but
     * the cluster's trip frame carries it, so [bearing] is passed on there.
     */
    class Highway private constructor(override val displayType: Int, val bearing: Bearing) : TurnView {
        override val direction: Int get() = bearing.direction

        override fun equals(other: Any?) = other is Highway && other.displayType == displayType && other.bearing == bearing
        override fun hashCode() = displayType * 31 + bearing.direction

        companion object {
            /** A known display type of these views, null for anything else (those show the loading circle). */
            fun of(displayType: Int, bearing: Bearing = Bearing.AHEAD): Highway? =
                if (isKnown(displayType)) Highway(displayType, bearing) else null

            /** The view for an arrival at a destination point (1..4) on [side]. */
            fun arrivalAtPoint(point: Int, side: Branch, bearing: Bearing): Highway =
                Highway(
                    CanboxFrames.HighwayNext.arriveAtPoint(point, when (side) { Branch.PAST -> 0; Branch.RIGHT -> 1; Branch.LEFT -> 2 }),
                    bearing,
                )

            /** Everything from 0x40 to 0xCB shows a view (see [CanboxFrames.Display]); 0xCC and up is loading. */
            private val KNOWN = 0x40..0xCB

            fun isKnown(displayType: Int) = displayType in KNOWN
        }
    }
}

/** From the navigation state to the view the cluster should show. */
object TurnViews {

    /** From this close the arrival points to the destination's side, before that straight ahead. */
    const val ARRIVAL_SIDE_METERS = 50

    /** The arrow a maneuver is drawn with on display 0D by default; null where another view takes over. */
    fun defaultArrow(maneuver: Maneuver): ArrowAngle? = when (maneuver) {
        Maneuver.STRAIGHT -> ArrowAngle.AHEAD
        Maneuver.SLIGHT_RIGHT -> ArrowAngle.right(1)
        Maneuver.RIGHT -> ArrowAngle.right(4)
        Maneuver.SHARP_RIGHT -> ArrowAngle.right(5)
        Maneuver.SLIGHT_LEFT -> ArrowAngle.left(1)
        Maneuver.LEFT -> ArrowAngle.left(4)
        Maneuver.SHARP_LEFT -> ArrowAngle.left(5)
        else -> null
    }

    /** Whether the arrow code of [maneuver] is used at all: the others pick a view of their own. */
    fun usesArrow(maneuver: Maneuver): Boolean = when (maneuver) {
        Maneuver.STRAIGHT, Maneuver.SLIGHT_RIGHT, Maneuver.RIGHT, Maneuver.SHARP_RIGHT,
        Maneuver.SLIGHT_LEFT, Maneuver.LEFT, Maneuver.SHARP_LEFT -> true
        else -> false
    }

    /**
     * The view for [navigation]. [arrows] are the user's direction bytes per maneuver for display 0D; a byte
     * that is not an arrow position shows no arrow. Null where there is no turn to show yet.
     */
    fun of(navigation: NavigationState, arrows: Map<Maneuver, Int>, isLeftHand: Boolean): TurnView? {
        val detailed = detailed(navigation, arrows, isLeftHand) ?: return null
        if (navigation.isLoading) return detailed
        return when (navigation.stage) {
            TurnStage.FOLLOW -> TurnView.Highway.of(CanboxFrames.Display.HIGHWAY) ?: detailed
            // The trip frame keeps the direction of the maneuver.
            TurnStage.SYMBOL -> symbol(navigation, isLeftHand)
                ?.let { TurnView.Highway.of(it, Bearing.ofCode(detailed.direction) ?: Bearing.AHEAD) } ?: detailed
            TurnStage.DETAIL -> detailed
        }
    }

    /** The display type of the maneuver's simple symbol; null where the detailed view is the only one. */
    private fun symbol(navigation: NavigationState, isLeftHand: Boolean): Int? = when (navigation.maneuver) {
        Maneuver.STRAIGHT -> CanboxFrames.Display.HIGHWAY_NEXT_FORWARD
        Maneuver.SLIGHT_RIGHT -> CanboxFrames.HighwayNext.HALF_RIGHT
        Maneuver.RIGHT -> CanboxFrames.HighwayNext.RIGHT
        Maneuver.SHARP_RIGHT -> CanboxFrames.HighwayNext.EXTRA_RIGHT
        Maneuver.SLIGHT_LEFT -> CanboxFrames.HighwayNext.HALF_LEFT
        Maneuver.LEFT -> CanboxFrames.HighwayNext.LEFT
        Maneuver.SHARP_LEFT -> CanboxFrames.HighwayNext.EXTRA_LEFT
        Maneuver.U_TURN_LEFT -> CanboxFrames.HighwayNext.U_TURN_LEFT
        Maneuver.U_TURN_RIGHT -> CanboxFrames.HighwayNext.U_TURN_RIGHT
        Maneuver.FORK_LEFT -> CanboxFrames.HighwayNext.SPLIT_TAKE_LEFT
        Maneuver.FORK_RIGHT -> CanboxFrames.HighwayNext.SPLIT_TAKE_RIGHT
        Maneuver.ROUNDABOUT -> navigation.roundaboutExitAngle?.let { angle ->
            val isClockwise = navigation.isRoundaboutClockwise ?: isLeftHand
            // Twelve symbols, 30 degrees apart, clockwise from the exit straight ahead.
            val fromAhead = if (isClockwise) angle - 180 else 180 - angle
            val code = CanboxFrames.HighwayNext.ROUNDABOUT_FORWARD + Math.floorMod(Math.round(fromAhead / 30f), 12)
            if (isClockwise) CanboxFrames.HighwayNext.clockwise(code) else code
        }
        // Exits, merges and ferries have no other view; the arrival has its own by distance.
        else -> null
    }

    private fun detailed(navigation: NavigationState, arrows: Map<Maneuver, Int>, isLeftHand: Boolean): TurnView? {
        when (navigation.progress) {
            RouteProgress.PREPARING -> return TurnView.Loading.PREPARING
            RouteProgress.CALCULATING -> return TurnView.Loading.CALCULATING
            RouteProgress.REROUTING -> return TurnView.Loading.RECALCULATING
            RouteProgress.IDLE -> Unit
        }
        val meters = navigation.metersToTurn ?: return null
        val maneuver = navigation.maneuver
        return when (maneuver) {
            Maneuver.ROUNDABOUT -> {
                val clockwise = navigation.isRoundaboutClockwise ?: isLeftHand
                // Without the angle the exit is unknown, and the roundabout view shows nothing at all for a
                // direction that isn't an exit: a street without an arrow then, rather than a guessed exit.
                val angle = navigation.roundaboutExitAngle ?: return TurnView.Arrow(ArrowAngle.NONE)
                TurnView.Roundabout(roundaboutExit(angle, clockwise), clockwise)
            }
            Maneuver.ARRIVE, Maneuver.ARRIVE_LEFT, Maneuver.ARRIVE_RIGHT -> arrival(navigation, maneuver, meters)
            Maneuver.U_TURN_LEFT -> TurnView.UTurn(Branch.LEFT)
            Maneuver.U_TURN_RIGHT -> TurnView.UTurn(Branch.RIGHT)
            Maneuver.FORK_LEFT -> TurnView.Split(Branch.LEFT)
            Maneuver.FORK_RIGHT -> TurnView.Split(Branch.RIGHT)
            Maneuver.EXIT_RIGHT -> highway(CanboxFrames.HighwayNext.HIGHWAY_EXIT_CURVED_RIGHT, ArrowAngle.right(1))
            Maneuver.EXIT_LEFT -> highway(CanboxFrames.HighwayNext.HIGHWAY_EXIT_CURVED_LEFT, ArrowAngle.left(1))
            Maneuver.FERRY -> highway(CanboxFrames.HighwayNext.ENTER_FERRY, null)
            // No side is known, and no known view draws a merge: straight on, on the highway.
            Maneuver.MERGE -> highway(CanboxFrames.Display.HIGHWAY_NEXT_FORWARD, null)
            null -> TurnView.Arrow(ArrowAngle.NONE)
            else -> TurnView.Arrow(arrows[maneuver]?.let { ArrowAngle.ofCode(it) } ?: ArrowAngle.NONE)
        }
    }

    // Assumed (not confirmed): the trip frame's direction for an exit is the 25 degree arrow on its side.
    private fun highway(displayType: Int, trip: ArrowAngle?): TurnView =
        TurnView.Highway.of(displayType, trip?.let { Bearing.ofCode(it.direction) } ?: Bearing.AHEAD) ?: TurnView.Loading.PLAIN

    private fun arrival(navigation: NavigationState, maneuver: Maneuver, meters: Int): TurnView {
        if (meters == 0) return TurnView.Arrived
        val (branch, side) = when (maneuver) {
            Maneuver.ARRIVE_RIGHT -> Branch.RIGHT to Bearing.RIGHT
            Maneuver.ARRIVE_LEFT -> Branch.LEFT to Bearing.LEFT
            else -> Branch.PAST to Bearing.AHEAD
        }
        // Maps names the side for the whole last stretch, while the destination is still ahead.
        val bearing = if (meters > ARRIVAL_SIDE_METERS) Bearing.AHEAD else side
        val point = navigation.waypoint
        return if (point != null) TurnView.Highway.arrivalAtPoint(point.coerceIn(1, 4), branch, bearing)
        else TurnView.Arriving(bearing)
    }

    /**
     * The exit for Maps' angle (1..360 along the roundabout's direction from the way in: 180 straight on, 360
     * back to the entry). Traffic keeping left drives clockwise, which turns the exits below 180 to the left.
     */
    fun roundaboutExit(angle: Int, isClockwise: Boolean): RoundaboutExit =
        RoundaboutExit.ofOffset(if (isClockwise) angle - 180 else 180 - angle)

}
