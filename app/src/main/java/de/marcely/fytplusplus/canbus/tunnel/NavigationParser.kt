package de.marcely.fytplusplus.canbus.tunnel

import java.util.Locale

enum class Maneuver(val title: String) {
    U_TURN_LEFT("U-turn left"),
    U_TURN_RIGHT("U-turn right"),
    SHARP_LEFT("Sharp left"),
    SHARP_RIGHT("Sharp right"),
    SLIGHT_LEFT("Slight left"),
    SLIGHT_RIGHT("Slight right"),
    ROUNDABOUT("Roundabout"),
    LEFT("Left"),
    RIGHT("Right"),
    STRAIGHT("Straight"),
    ARRIVE("Arrival"),
    ARRIVE_LEFT("Arrival, left of the road"),
    ARRIVE_RIGHT("Arrival, right of the road"),
    /** The road splits and the route keeps left/right (fork). */
    FORK_LEFT("Fork, keep left"),
    FORK_RIGHT("Fork, keep right"),
    /** Leave a highway (Android Auto's off-ramp). */
    EXIT_LEFT("Exit left"),
    EXIT_RIGHT("Exit right"),
    FERRY("Ferry"),
}

/** A speed camera or hazard a warner app is warning of right now. */
data class SpeedCamera(val kind: Kind, val limitKmh: Int? = null, val metersAway: Int? = null) {
    enum class Kind(val title: String) {
        FIXED("Fixed camera"),
        MOBILE("Mobile camera"),
        RED_LIGHT("Red light camera"),
        SECTION("Section control"),
        /** A hazard or check without a speed: danger zone, traffic jam, accident... */
        OTHER("Other warning"),
    }
}

data class NavigationState(
    val metersToTurn: Int? = null,
    val maneuver: Maneuver? = null,
    val road: String = "",
    val metersLeft: Int? = null,
    val minutesLeft: Int? = null,
    /** Signature of the notification's arrow picture, to tell maneuvers apart when the text doesn't. */
    val icon: Long? = null,
    /** Where the route goes; only Driveby Auto says. */
    val destination: String? = null,
    /** At a roundabout: the exit's angle from the way in, degrees, positive to the right; null = unknown. */
    val roundaboutExitAngle: Int? = null,
    /** Maps is working out a new route. */
    val isRerouting: Boolean = false,
    /** At a roundabout: it is driven clockwise (traffic keeps left), as Maps says; null = not said. */
    val isRoundaboutClockwise: Boolean? = null,
)

/** The maneuver its arrow picture stands for, where known, instead of what the text suggested. */
fun NavigationState.withIcon(icons: Map<Long, Maneuver>): NavigationState =
    icons[icon]?.let { copy(maneuver = it) } ?: this

/**
 * Reads the notification a navigation app shows while it guides. The texts are meant for people and
 * differ by app, version and language: what can't be read is left out. English and German are known.
 */
object NavigationParser {

    private val DISTANCE = Regex("""(\d+(?:[.,]\d+)?)\s*(km|mi|ft|yd|m)(?![\p{L}])""")
    private val HOURS = Regex("""(\d+)\s*(?:h|hr|hrs|Std\.?|Stunden?)(?![\p{L}])""")
    private val MINUTES = Regex("""(\d+)\s*(?:min|Min\.?|mins)(?![\p{L}])""")
    private val ROAD = Regex("""(?:\bonto|\btoward|\btowards|\bon|\bauf|\bRichtung|\bin die|\bin den)\s+(.+)""", RegexOption.IGNORE_CASE)

    /** First match wins, so the more specific phrases come first. */
    private val MANEUVERS = listOf(
        Maneuver.U_TURN_RIGHT to listOf("u-turn right", "u turn right", "u-turn to the right", "wenden rechts"),
        // Where traffic keeps right a U-turn is made to the left.
        Maneuver.U_TURN_LEFT to listOf("u-turn", "u turn", "wenden"),
        Maneuver.ROUNDABOUT to listOf("roundabout", "kreisverkehr"),
        Maneuver.SHARP_LEFT to listOf("sharp left", "scharf links"),
        Maneuver.SHARP_RIGHT to listOf("sharp right", "scharf rechts"),
        Maneuver.SLIGHT_LEFT to listOf("slight left", "slightly left", "keep left", "leicht links", "links halten"),
        Maneuver.SLIGHT_RIGHT to listOf("slight right", "slightly right", "keep right", "leicht rechts", "rechts halten"),
        Maneuver.LEFT to listOf("turn left", "links abbiegen", "nach links"),
        Maneuver.RIGHT to listOf("turn right", "rechts abbiegen", "nach rechts"),
        Maneuver.ARRIVE to listOf("arrive", "your destination", "ziel erreicht", "ihr ziel", "dein ziel"),
        Maneuver.STRAIGHT to listOf("straight", "continue", "head ", "geradeaus", "weiter auf"),
    )

    /**
     * @param title the notification's title, usually the distance and instruction for the next turn
     * @param text its text
     * @param subText its header line, usually time and distance to the destination
     * @return null if there is no distance to read at all
     */
    fun parse(title: String, text: String, subText: String): NavigationState? {
        val instruction = "$title\n$text"
        val toTurn = DISTANCE.find(title) ?: DISTANCE.find(text)
        // The trip summary is the line with a duration.
        val summary = listOf(subText, text, title).firstOrNull { MINUTES.containsMatchIn(it) || HOURS.containsMatchIn(it) }
        val minutes = summary?.let {
            val hours = HOURS.find(it)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            hours * 60 + (MINUTES.find(it)?.groupValues?.get(1)?.toIntOrNull() ?: 0)
        }
        val left = summary?.let { DISTANCE.find(it) }?.let(::meters)
        val metersToTurn = toTurn?.let(::meters)
        if (metersToTurn == null && left == null && minutes == null) return null

        val lower = instruction.lowercase(Locale.ROOT)
        val road = instruction.lineSequence()
            .mapNotNull { ROAD.find(it)?.groupValues?.get(1) }
            .firstOrNull()
            ?.substringBefore(" · ")
            ?.trim()
            // Some apps put just the street into the text.
            ?: text.trim().takeIf { line ->
                line.isNotEmpty() && !DISTANCE.containsMatchIn(line) && !MINUTES.containsMatchIn(line) &&
                    MANEUVERS.none { (_, words) -> words.any { it in line.lowercase(Locale.ROOT) } }
            }.orEmpty()
        return NavigationState(
            metersToTurn = metersToTurn,
            maneuver = MANEUVERS.firstOrNull { (_, words) -> words.any { it in lower } }?.first,
            road = road,
            metersLeft = left,
            minutesLeft = minutes,
        )
    }

    /** The maneuver an instruction such as "Turn left onto Bahnhofstraße" names; null if none. */
    fun maneuver(instruction: String): Maneuver? {
        val lower = instruction.lowercase(Locale.ROOT)
        return MANEUVERS.firstOrNull { (_, words) -> words.any { it in lower } }?.first
    }

    private fun meters(match: MatchResult): Int? {
        val (number, unit) = match.destructured
        // "1,9" and "1.9" are decimals; a separator before three digits groups thousands.
        val isGrouped = Regex("""\d[.,]\d{3}""").matches(number)
        val value = (if (isGrouped) number.replace(".", "").replace(",", "") else number.replace(',', '.'))
            .toDoubleOrNull() ?: return null
        val factor = when (unit) {
            "km" -> 1000.0
            "mi" -> 1609.34
            "ft" -> 0.3048
            "yd" -> 0.9144
            else -> 1.0
        }
        return Math.round(value * factor).toInt()
    }
}
