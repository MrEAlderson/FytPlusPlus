package de.marcely.fytplusplus.canbus.tunnel

/**
 * Which side of the road a position drives on, from coarse boxes around the countries that drive on the
 * left. Offline and cheap, but only as exact as the boxes: near a border the answer can be wrong for a
 * few kilometres. Everywhere else is right-hand traffic.
 */
object DrivingSide {

    private class Box(val south: Double, val north: Double, val west: Double, val east: Double) {
        fun contains(lat: Double, lon: Double) = lat in south..north && lon in west..east
    }

    private val LEFT = listOf(
        // Great Britain: northern part, and the south west of the Channel coast without Boulogne and Calais.
        Box(51.0, 60.9, -8.7, 1.8), Box(49.9, 51.0, -6.5, 1.0),
        // Ireland.
        Box(51.3, 55.5, -10.7, -5.4),
        // Japan.
        Box(30.0, 45.6, 130.0, 146.0), Box(24.0, 28.5, 122.9, 131.5),
        Box(-44.0, -10.0, 112.0, 154.0),
        Box(-47.5, -34.0, 166.0, 179.0),
        // India, Pakistan, Nepal, Bangladesh, Sri Lanka.
        Box(8.0, 33.0, 68.0, 92.7), Box(5.8, 8.0, 79.4, 82.0),
        // Southern Africa, from South Africa to Zimbabwe and Mozambique.
        Box(-35.0, -17.0, 16.0, 41.0),
        // Indonesia, Malaysia, Singapore, East Timor.
        Box(-11.5, 5.5, 95.0, 141.0), Box(0.8, 6.5, 99.5, 104.5),
    )

    /** True where traffic drives on the left; false anywhere else. */
    fun isLeftHand(latitude: Double, longitude: Double): Boolean = LEFT.any { it.contains(latitude, longitude) }
}
