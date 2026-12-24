package de.marcely.fytplusplus.canbus.tunnel

import androidx.annotation.StringRes
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.util.str
import java.util.Locale

enum class Maneuver(@param:StringRes private val titleRes: Int) {
    U_TURN_LEFT(R.string.navigation_parser_u_turn_left),
    U_TURN_RIGHT(R.string.navigation_parser_u_turn_right),
    SHARP_LEFT(R.string.navigation_parser_sharp_left),
    SHARP_RIGHT(R.string.navigation_parser_sharp_right),
    SLIGHT_LEFT(R.string.navigation_parser_slight_left),
    SLIGHT_RIGHT(R.string.navigation_parser_slight_right),
    ROUNDABOUT(R.string.navigation_parser_roundabout),
    LEFT(R.string.navigation_parser_left),
    RIGHT(R.string.navigation_parser_right),
    STRAIGHT(R.string.navigation_parser_straight),
    ARRIVE(R.string.navigation_parser_arrival),
    ARRIVE_LEFT(R.string.navigation_parser_arrival_left_road),
    ARRIVE_RIGHT(R.string.navigation_parser_arrival_right_road),
    /** The road splits and the route keeps left/right (fork). */
    FORK_LEFT(R.string.navigation_parser_fork_keep_left),
    FORK_RIGHT(R.string.navigation_parser_fork_keep_right),
    /** Leave a highway (Android Auto's off-ramp). */
    EXIT_LEFT(R.string.navigation_parser_exit_left),
    EXIT_RIGHT(R.string.navigation_parser_exit_right),
    FERRY(R.string.navigation_parser_ferry),
    /** An on-ramp or a merge that names no side. */
    MERGE(R.string.navigation_parser_ramp_or_merge);

    val title: String get() = str(titleRes)
}

/** A speed camera or hazard a warner app is warning of right now. */
data class SpeedCamera(val kind: Kind, val limitKmh: Int? = null, val metersAway: Int? = null) {
    enum class Kind(@param:StringRes private val titleRes: Int) {
        FIXED(R.string.navigation_parser_fixed_camera),
        MOBILE(R.string.navigation_parser_mobile_camera),
        RED_LIGHT(R.string.navigation_parser_red_light_camera),
        SECTION(R.string.navigation_parser_section_control),
        /** A hazard or check without a speed: danger zone, traffic jam, accident... */
        OTHER(R.string.navigation_parser_other_warning);

        val title: String get() = str(titleRes)
    }
}

/** Mutually exclusive route progress / loading states. */
enum class RouteProgress {
    IDLE,
    PREPARING,
    CALCULATING,
    REROUTING,
}

data class NavigationState(
    val metersToTurn: Int? = null,
    val maneuver: Maneuver? = null,
    val road: String = "",
    val metersLeft: Int? = null,
    val minutesLeft: Int? = null,
    /** Signature of the notification's arrow picture, to tell maneuvers apart when the text doesn't. */
    val icon: Long? = null,
    /** Where the route goes; Driveby Auto or Maps screen says. */
    val destination: String? = null,
    /** At a roundabout: the exit's angle from the way in, degrees, positive to the right; null = unknown. */
    val roundaboutExitAngle: Int? = null,
    /** The active route progress state (preparing, calculating, rerouting, or idle). */
    val progress: RouteProgress = RouteProgress.IDLE,
    /** At a roundabout: it is driven clockwise (traffic keeps left), as Maps says; null = not said. */
    val isRoundaboutClockwise: Boolean? = null,
    /** The road currently driven on, when reported separately from the next road. */
    val currentRoad: String = "",
    /** At a roundabout: the exit number (1..), when reported. */
    val roundaboutExitNumber: Int? = null,
    /** 1..4 when heading to an intermediate stop rather than the final destination. */
    val waypoint: Int? = null,
    /** The navigation app shows miles (and feet or yards). */
    val isImperial: Boolean = false,
    /** How the cluster shows the maneuver at this distance; see [TurnStages]. */
    val stage: TurnStage = TurnStage.DETAIL,
) {
    val isPreparing: Boolean get() = progress == RouteProgress.PREPARING
    val isCalculating: Boolean get() = progress == RouteProgress.CALCULATING
    val isRerouting: Boolean get() = progress == RouteProgress.REROUTING
    val isLoading: Boolean get() = progress != RouteProgress.IDLE
}

/**
 * The maneuver its arrow picture stands for: what the user [chosen] beats the text, what was [learned] only
 * helps where the text names no maneuver.
 */
fun NavigationState.withIcon(chosen: Map<Long, Maneuver>, learned: Map<Long, Maneuver> = emptyMap()): NavigationState =
    copy(maneuver = chosen[icon] ?: maneuver ?: learned[icon]?.let(::pictureMeaning))

/**
 * What a picture seen next to [maneuver] says by itself. Maps draws exits, on-ramps and forks with the same
 * pictures, so those only tell the side.
 */
fun pictureMeaning(maneuver: Maneuver): Maneuver = when (maneuver) {
    Maneuver.EXIT_LEFT, Maneuver.FORK_LEFT -> Maneuver.SLIGHT_LEFT
    Maneuver.EXIT_RIGHT, Maneuver.FORK_RIGHT -> Maneuver.SLIGHT_RIGHT
    else -> maneuver
}

/**
 * Reads the notification a navigation app shows while it guides. The texts are meant for people and
 * differ by app, version and language: what can't be read is left out.
 */
object NavigationParser {

    private val DISTANCE = Regex("""(\d+(?:[.,]\d+)*)\s*(km|mi|ft|yd|m)(?![\p{L}])""")
    private val IMPERIAL_UNITS = setOf("mi", "ft", "yd")
    private val HOURS =Regex("""(\d+)\s*(?:h|hr|hrs|std\.?|stunden?|heures?|horas?|ore|uur|godz\.?)(?![\p{L}])""", RegexOption.IGNORE_CASE)
    private val MINUTES = Regex("""(\d+)\s*(?:min\.?|mins|minuten?|minuti|minutos?|minuut)(?![\p{L}])""", RegexOption.IGNORE_CASE)
    private val ROAD_PRIMARY = Regex(
        """(?:\bonto|\btoward|\btowards|\bauf|\brichtung|\bin die|\bin den|\büber|\bvers|\bsur|\bhacia|\bsu|\bverso|\bnaar|\bw kierunku)\s+(.+)""",
        RegexOption.IGNORE_CASE,
    )
    private val ROAD_FALLBACK = Regex(
        """(?:\bon|\bat)\s+(?!the\s+(?:left|right|roundabout|fork)\b)(.+)""",
        RegexOption.IGNORE_CASE,
    )
    private val EXIT_NUMBER = Regex("""\b(\d{1,2})\s*(?:st|nd|rd|th|\.|e|er|ère|ème|ª|º)?\s*(?:exit|ausfahrt|sortie|salida|uscita|afslag|zjazd|saída)\b""", RegexOption.IGNORE_CASE)

    /** First match wins, so the more specific phrases come first. */
    private val MANEUVERS = listOf(
        Maneuver.U_TURN_RIGHT to listOf(
            "u-turn right", "u turn right", "u-turn to the right", "wenden rechts", "rechts wenden",
            "demi-tour à droite", "cambio de sentido a la derecha", "inversione a destra",
        ),
        // Where traffic keeps right a U-turn is made to the left.
        Maneuver.U_TURN_LEFT to listOf(
            "u-turn", "u turn", "wenden", "demi-tour", "cambio de sentido", "inversione", "omkeren", "zawróć",
        ),
        Maneuver.ROUNDABOUT to listOf(
            "roundabout", "kreisverkehr", "rond-point", "carrefour giratoire", "rotonda", "rotatória", "rotonde", "rondo",
        ),
        Maneuver.EXIT_LEFT to listOf(
            "exit left", "exit on the left", "take the exit on the left", "ausfahrt links", "abfahrt links",
            "links ausfahren", "links abfahren", "sortie à gauche", "salida a la izquierda", "uscita a sinistra",
        ),
        Maneuver.EXIT_RIGHT to listOf(
            "exit right", "exit on the right", "take the exit on the right", "take exit", "ausfahrt rechts",
            "abfahrt rechts", "rechts ausfahren", "rechts abfahren", "ausfahrt", "sortie à droite",
            "salida a la derecha", "uscita a destra",
        ),
        Maneuver.FORK_LEFT to listOf(
            "fork left", "left at the fork", "keep left at the fork", "gabelung links", "links halten an der gabelung",
        ),
        Maneuver.FORK_RIGHT to listOf(
            "fork right", "right at the fork", "keep right at the fork", "gabelung rechts", "rechts halten an der gabelung",
        ),
        Maneuver.FERRY to listOf("ferry", "fähre", "traghetto", "veerboot", "balsa"),
        Maneuver.SHARP_LEFT to listOf(
            "sharp left", "scharf links", "fortement à gauche", "girar fuerte a la izquierda", "svolta a gomito a sinistra",
        ),
        Maneuver.SHARP_RIGHT to listOf(
            "sharp right", "scharf rechts", "fortement à droite", "girar fuerte a la derecha", "svolta a gomito a destra",
        ),
        Maneuver.SLIGHT_LEFT to listOf(
            "slight left", "slightly left", "keep left", "merge left", "leicht links", "links halten", "links einfädeln",
            "légèrement à gauche", "serrer à gauche", "levemente a la izquierda", "leggermente a sinistra",
            "links aanhouden", "lekko w lewo",
        ),
        Maneuver.SLIGHT_RIGHT to listOf(
            "slight right", "slightly right", "keep right", "merge right", "leicht rechts", "rechts halten", "rechts einfädeln",
            "légèrement à droite", "serrer à droite", "levemente a la derecha", "leggermente a destra",
            "rechts aanhouden", "lekko w prawo",
        ),
        Maneuver.LEFT to listOf(
            "turn left", "links abbiegen", "nach links", "tourner à gauche", "à gauche", "gira a la izquierda",
            "svolta a sinistra", "linksaf", "skręć w lewo", "vire à esquerda",
        ),
        Maneuver.RIGHT to listOf(
            "turn right", "rechts abbiegen", "nach rechts", "tourner à droite", "à droite", "gira a la derecha",
            "svolta a destra", "rechtsaf", "skręć w prawo", "vire à direita",
        ),
        Maneuver.ARRIVE_LEFT to listOf(
            "destination is on the left", "destination on the left", "on your left", "ziel liegt links",
            "ziel befindet sich links", "destination à gauche", "destino a la izquierda", "destinazione sulla sinistra",
        ),
        Maneuver.ARRIVE_RIGHT to listOf(
            "destination is on the right", "destination on the right", "on your right", "ziel liegt rechts",
            "ziel befindet sich rechts", "destination à droite", "destino a la derecha", "destinazione sulla destra",
        ),
        Maneuver.ARRIVE to listOf(
            "arrive", "your destination", "ziel erreicht", "ihr ziel", "dein ziel", "vous êtes arrivé",
            "destination", "destino", "destinazione", "bestemming", "cel podróży",
        ),
        Maneuver.MERGE to listOf("merge", "einfädeln"),
        Maneuver.STRAIGHT to listOf(
            "straight", "continue", "head ", "geradeaus", "weiter auf", "tout droit",
            "continuer", "recto", "continúa", "dritto", "continua", "rechtdoor", "prosto", "em frente",
        ),
    )

    private val PREPARING_WORDS = listOf(
        "preparing", "vorbereitung", "préparation", "preparando", "preparazione", "przygotowywanie",
    )
    private val CALCULATING_WORDS = listOf(
        "calculating", "route wird berechnet", "wird berechnet", "calcul de l'itinéraire",
        "calculando", "calcolo", "obliczanie", "berekenen",
    )
    private val REROUTING_WORDS = listOf(
        "rerouting", "neuberechnung", "route wird neu berechnet", "recalcul",
        "recalculando", "ricalcolo", "przeliczanie", "herberekenden",
    )

    /**
     * @param title the notification's title, usually the distance and instruction for the next turn
     * @param text its text
     * @param subText its header line, usually time and distance to the destination
     * @return null if there is no distance to read at all
     */
    fun parse(title: String, text: String, subText: String): NavigationState? {
        val instruction = "$title\n$text\n$subText"
        val lower = instruction.lowercase(Locale.ROOT)
        val progress = when {
            PREPARING_WORDS.any { it in lower } -> RouteProgress.PREPARING
            CALCULATING_WORDS.any { it in lower } -> RouteProgress.CALCULATING
            REROUTING_WORDS.any { it in lower } -> RouteProgress.REROUTING
            else -> RouteProgress.IDLE
        }

        val toTurn = DISTANCE.find(title) ?: DISTANCE.find(text)
        // The trip summary is the line with a duration.
        val summary = listOf(subText, text, title).firstOrNull { MINUTES.containsMatchIn(it) || HOURS.containsMatchIn(it) }
        val minutes = summary?.let {
            val hours = HOURS.find(it)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            hours * 60 + (MINUTES.find(it)?.groupValues?.get(1)?.toIntOrNull() ?: 0)
        }
        val toDestination = summary?.let { DISTANCE.find(it) }
        val left = toDestination?.let(::meters)
        val metersToTurn = toTurn?.let(::meters)
        val isImperial = listOfNotNull(toTurn, toDestination).any { it.groupValues[2] in IMPERIAL_UNITS }
        if (metersToTurn == null && left == null && minutes == null && progress == RouteProgress.IDLE) return null

        val maneuver = MANEUVERS.firstOrNull { (_, words) -> words.any { it in lower } }?.first
        val exitNumber = if (maneuver == Maneuver.ROUNDABOUT) {
            EXIT_NUMBER.find(instruction)?.groupValues?.get(1)?.toIntOrNull()
        } else {
            null
        }
        val road = (instruction.lineSequence().mapNotNull { ROAD_PRIMARY.find(it)?.groupValues?.get(1) }.firstOrNull()
            ?: instruction.lineSequence().mapNotNull { ROAD_FALLBACK.find(it)?.groupValues?.get(1) }.firstOrNull())
            ?.substringBefore(" · ")
            ?.trim()
            // Some apps put just the street into the text.
            ?: text.trim().takeIf { line ->
                line.isNotEmpty() && !DISTANCE.containsMatchIn(line) && !MINUTES.containsMatchIn(line) &&
                    MANEUVERS.none { (_, words) -> words.any { it in line.lowercase(Locale.ROOT) } }
            }.orEmpty()
        return NavigationState(
            metersToTurn = metersToTurn,
            maneuver = maneuver,
            road = road,
            metersLeft = left,
            minutesLeft = minutes,
            progress = progress,
            roundaboutExitNumber = exitNumber,
            isImperial = isImperial,
        )
    }

    /** The maneuver an instruction such as "Turn left onto Bahnhofstraße" names; null if none. */
    fun maneuver(instruction: String): Maneuver? {
        val lower = instruction.lowercase(Locale.ROOT)
        return MANEUVERS.firstOrNull { (_, words) -> words.any { it in lower } }?.first
    }

    private fun meters(match: MatchResult): Int? {
        val (number, unit) = match.destructured
        // "1,9" and "1.9" are decimals; separators before three-digit groups group thousands.
        val isGrouped = Regex("""\d{1,3}(?:[.,]\d{3})+""").matches(number)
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
