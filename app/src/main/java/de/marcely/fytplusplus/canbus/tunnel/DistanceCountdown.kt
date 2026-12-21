package de.marcely.fytplusplus.canbus.tunnel

/**
 * Counts the distance to the turn down with the car's speed while the navigation app's next value is late.
 * As long as the app keeps up, its own values are shown; each new one replaces the estimate.
 */
class DistanceCountdown {

    private var base: Triple<Int, Maneuver?, String>? = null
    private var baseAt = 0L
    private var countedUntil = 0L
    private var driven = 0f

    /**
     * [navigation] with the distance estimated for [now]. [metersPerSecond] is null while the speed is unknown.
     * Nothing changes within [GRACE_MS] of the app's last new value; after that the whole way since then counts.
     * The estimate stands still [MAX_MS] after the app's last new value, and never reaches 0: only the app
     * says that the car has arrived.
     */
    fun apply(navigation: NavigationState?, metersPerSecond: Float?, now: Long): NavigationState? {
        val meters = navigation?.metersToTurn
        if (navigation == null || meters == null || navigation.progress != RouteProgress.IDLE) {
            base = null
            return navigation
        }
        val current = Triple(meters, navigation.maneuver, navigation.road)
        if (current != base) {
            base = current
            baseAt = now
            countedUntil = now
            driven = 0f
        }
        val until = minOf(now, baseAt + MAX_MS)
        driven += (metersPerSecond ?: 0f) * (until - countedUntil) / 1000f
        countedUntil = until
        if (meters <= 0 || now - baseAt < GRACE_MS) return navigation
        return navigation.copy(metersToTurn = (meters - driven.toInt()).coerceAtLeast(1))
    }

    companion object {
        /** The app's next value is late after this long (Maps sends about one a second). */
        const val GRACE_MS = 1_500L
        /** How long after a value of the app the estimate keeps moving. */
        const val MAX_MS = 3_000L
    }
}

/**
 * [meters] as the cluster gets it, in steps that get finer closer to the turn, so that the number doesn't
 * change all the time: 100 m above 1 km, 50 m above 300 m, else 10 m. Only 0, "arrived", becomes 0.
 */
fun roundedTurnDistance(meters: Int): Int {
    if (meters <= 0) return meters
    val step = when {
        meters > 1000 -> 100
        meters > 300 -> 50
        else -> 10
    }
    return ((meters + step / 2) / step * step).coerceAtLeast(10)
}
