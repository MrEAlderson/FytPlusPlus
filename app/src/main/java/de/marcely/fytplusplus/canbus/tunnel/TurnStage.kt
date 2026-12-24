package de.marcely.fytplusplus.canbus.tunnel

/** How the cluster shows the next maneuver, by how far away it is. */
enum class TurnStage {
    /** Far away: just follow the street, with the distance. */
    FOLLOW,
    /** The maneuver's simple symbol, with the distance. */
    SYMBOL,
    /** The junction itself, with the bar. */
    DETAIL,
}

/**
 * Decides the [TurnStage] of the maneuver ahead. A stage once reached stays until the next maneuver, so that
 * braking for the turn (or a distance that jitters) doesn't switch the picture back.
 */
class TurnStages {

    private var maneuver: Maneuver? = null
    private var nearest = Int.MAX_VALUE
    private var stage = TurnStage.FOLLOW
    /** The road the maneuver ahead leads to, and the one the last maneuver led to: that is driven on now. */
    private var nextRoad = ""
    private var road = ""

    /** [navigation] with its stage. [metersPerSecond] is null while the speed is unknown. */
    fun apply(navigation: NavigationState?, metersPerSecond: Float?): NavigationState? {
        val meters = navigation?.metersToTurn
        if (navigation == null || meters == null || navigation.isLoading) {
            reset()
            // A reroute goes on on the same road, but its next turn may lead elsewhere.
            nextRoad = ""
            if (navigation == null) road = ""
            return navigation
        }
        // Farther away again: this is the next maneuver, even if it is of the same kind.
        if (navigation.maneuver != maneuver || meters > nearest + NEW_TURN_METERS) {
            if (nextRoad.isNotBlank()) road = nextRoad
            reset()
        }
        nextRoad = navigation.road
        maneuver = navigation.maneuver
        nearest = minOf(nearest, meters)
        val now = when {
            meters <= detailMeters(navigation.maneuver, metersPerSecond) -> TurnStage.DETAIL
            meters <= symbolMeters(isHighway(navigation, metersPerSecond)) -> TurnStage.SYMBOL
            else -> TurnStage.FOLLOW
        }
        if (now > stage) stage = now
        return navigation.copy(stage = stage)
    }

    /** Maps doesn't name the kind of road: an exit ahead, the road's name or the speed give a highway away. */
    private fun isHighway(navigation: NavigationState, metersPerSecond: Float?): Boolean =
        navigation.maneuver == Maneuver.EXIT_LEFT || navigation.maneuver == Maneuver.EXIT_RIGHT ||
            HIGHWAY_NAME.containsMatchIn(navigation.currentRoad.ifBlank { road }) ||
            (metersPerSecond ?: 0f) >= HIGHWAY_METERS_PER_SECOND

    private fun reset() {
        maneuver = null
        nearest = Int.MAX_VALUE
        stage = TurnStage.FOLLOW
    }

    companion object {
        /** "A 27", "A7", "M1", "I-95": motorways as Maps writes them. */
        private val HIGHWAY_NAME = Regex("""(?:^|[\s(/,])(?:[AM] ?|I-)\d{1,3}\b""")
        /** 110 km/h: faster than other German roads allow. */
        private const val HIGHWAY_METERS_PER_SECOND = 110 / 3.6f

        /** Beyond this the street is followed. */
        fun symbolMeters(isHighway: Boolean): Int = if (isHighway) 4_000 else 1_000

        /** The distance to a turn only grows by this much when it is another one. */
        private const val NEW_TURN_METERS = 300
        private const val FAST_METERS_PER_SECOND = 25f

        /**
         * From here on the junction is shown: 15 s ahead, 20 s for roundabouts and on fast roads. Without a
         * speed as Hyundai's own navigation does: 300 m, 400 m for roundabouts.
         */
        fun detailMeters(maneuver: Maneuver?, metersPerSecond: Float?): Int {
            val isRoundabout = maneuver == Maneuver.ROUNDABOUT
            return when {
                metersPerSecond == null -> if (isRoundabout) 400 else 300
                metersPerSecond >= FAST_METERS_PER_SECOND -> (metersPerSecond * 20).toInt().coerceIn(500, 1000)
                isRoundabout -> (metersPerSecond * 20).toInt().coerceIn(200, 800)
                else -> (metersPerSecond * 15).toInt().coerceIn(150, 600)
            }
        }
    }
}
