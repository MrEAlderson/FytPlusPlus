package de.marcely.fytplusplus.speedfusion

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** One position. [timeMs] is elapsed realtime. */
data class Fix(
    val latitude: Double,
    val longitude: Double,
    /** Meters. */
    val accuracy: Float,
    val timeMs: Long,
    /** Meters per second; null if the receiver gave none. */
    val speed: Float? = null,
    /** Degrees clockwise from north; null if unknown. */
    val bearing: Float? = null,
    val altitude: Double? = null,
)

object Geo {
    private const val EARTH_RADIUS = 6_371_000.0

    fun distance(a: Fix, b: Fix): Double {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val dLat = lat2 - lat1
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val h = sin(dLat / 2) * sin(dLat / 2) + cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * EARTH_RADIUS * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    /** Latitude and longitude [meters] away in the direction of [bearing]. */
    fun move(latitude: Double, longitude: Double, bearing: Double, meters: Double): Pair<Double, Double> {
        val angle = meters / EARTH_RADIUS
        val direction = Math.toRadians(bearing)
        val lat1 = Math.toRadians(latitude)
        val lat2 = asin(sin(lat1) * cos(angle) + cos(lat1) * sin(angle) * cos(direction))
        val lon2 = Math.toRadians(longitude) +
            atan2(sin(direction) * sin(angle) * cos(lat1), cos(angle) - sin(lat1) * sin(lat2))
        return Math.toDegrees(lat2) to (Math.toDegrees(lon2) + 540) % 360 - 180
    }
}

/** Carries a position on from [start] with the car's speed and the turns the gyroscope saw. */
class DeadReckoner(private val start: Fix) {
    private var latitude = start.latitude
    private var longitude = start.longitude
    private var bearing = (start.bearing ?: 0f).toDouble()
    private var speed = 0.0
    private var timeMs = start.timeMs

    /** Meters driven since [start]. */
    var distance = 0.0
        private set

    /**
     * @param speed meters per second since the last call
     * @param turn degrees turned since the last call, clockwise
     */
    fun advance(nowMs: Long, speed: Float, turn: Float = 0f) {
        val seconds = (nowMs - timeMs) / 1000.0
        if (seconds <= 0) return
        val meters = speed * seconds
        // Half of the turn before the step, half after: the step follows the arc.
        val position = Geo.move(latitude, longitude, bearing + turn / 2, meters)
        latitude = position.first
        longitude = position.second
        bearing = (bearing + turn + 360) % 360
        this.speed = speed.toDouble()
        distance += meters
        timeMs = nowMs
    }

    /**
     * The estimate at [atMs], carried on (or back) from the last [advance] at the last speed. Its accuracy
     * worsens with the distance, faster when turns can't be followed.
     */
    fun position(followsTurns: Boolean, atMs: Long = timeMs): Fix {
        val extra = speed * (atMs - timeMs) / 1000.0
        val (lat, lon) = if (extra == 0.0) latitude to longitude else Geo.move(latitude, longitude, bearing, extra)
        return estimate(lat, lon, distance + kotlin.math.abs(extra), followsTurns, atMs)
    }

    private fun estimate(lat: Double, lon: Double, driven: Double, followsTurns: Boolean, atMs: Long) = Fix(
        latitude = lat,
        longitude = lon,
        accuracy = (start.accuracy + driven * if (followsTurns) 0.05 else 0.12).toFloat(),
        timeMs = atMs,
        speed = speed.toFloat(),
        bearing = bearing.toFloat(),
        altitude = start.altitude,
    )
}
