package de.marcely.fytplusplus.canbus.tunnel

import kotlin.math.roundToInt

/**
 * The 8 data bytes of the head unit's CAN frames, as recorded from the OEM head unit of a Hyundai i30
 * (see the DBC of that recording). Values the recordings don't show are marked as assumed.
 */
object CanboxFrames {

    private fun bytes(vararg values: Int) = ByteArray(8) { if (it < values.size) values[it].toByte() else 0 }

    // ---- 0x122: audio source and tuner frequency ----

    enum class Source(val code: Int, val flags: Int) {
        OFF(0x0A, 0xCD),
        FM(0x11, 0x81),
        AM(0x14, 0x01),
        DAB(0x36, 0xC1),
        BLUETOOTH(0x08, 0xC1),
        CALL_DIALING(0x74, 0xC1),
        CALL_ACTIVE(0x72, 0xC1),
        CALL_ENDING(0x73, 0xC1),

        /** Assumed: the canbox firmware knows the code, the recordings don't show it. */
        CALL_RINGING(0x71, 0xC1),
    }

    /** Bit of byte 1 that is set for a single frame when the station or title changes. */
    const val PULSE = 0x04

    /**
     * @param tunerFrequency FM in 10 kHz (9980 = 99.80 MHz), AM in kHz; null without a tuner
     */
    fun audioSource(source: Source, tunerFrequency: Int? = null): ByteArray {
        val raw = when {
            tunerFrequency == null -> null
            source == Source.FM -> (tunerFrequency - 8750).takeIf { it in 0..0x1FFF }
            source == Source.AM -> tunerFrequency.takeIf { it in 0..0x1FFF }
            else -> null
        }
        val tuner = if (raw == null) 0xFFFF else 0xE000 or raw
        return bytes(source.code, source.flags, 0xFF, 0xFF, 0xFF, 0xFF, tuner shr 8, tuner and 0xFF)
    }

    // ---- Radio presets and head unit state ----

    /** 0x195; [preset] 0..30, null = none (31). */
    fun radioPreset(preset: Int?): ByteArray {
        val p = preset?.takeIf { it in 0..30 } ?: 31
        // Without any radio the unit sends area 7 too, so only the preset bits differ.
        return bytes(0xFF, 0x00, 0x38 or (p shr 2), ((p and 3) shl 6) or 0x3E, 0x7F, 0, 0, 0)
    }

    /** 0x173: alive status "normal", BT call flag in byte 2. */
    fun phoneStatus(isCallActive: Boolean) = bytes(0x3D, 0xFF, if (isCallActive) 0x3F else 0x1F)

    /** A language the cluster knows, by its ISO code; [isConfirmed] if it was seen on the OEM unit. */
    data class ClusterLanguage(val code: String, val title: String, val value: Int, val isConfirmed: Boolean)

    /** HU_LanguageInfo. The unconfirmed values follow the OEM unit's menu order, a guess. */
    val LANGUAGES = listOf(
        ClusterLanguage("de", "Deutsch", 0x0B, true),
        ClusterLanguage("en", "English", 0x03, true),
        ClusterLanguage("es", "Español", 0x0C, true),
        ClusterLanguage("fr", "Français", 0x07, true),
        ClusterLanguage("it", "Italiano", 0x06, true),
        ClusterLanguage("hu", "Magyar", 28, false),
        ClusterLanguage("nl", "Nederlands", 13, false),
        ClusterLanguage("no", "Norsk", 23, false),
        ClusterLanguage("pl", "Polski", 14, false),
        ClusterLanguage("pt", "Português", 15, false),
        ClusterLanguage("ru", "Русский", 16, false),
        ClusterLanguage("sk", "Slovenčina", 17, false),
        ClusterLanguage("sv", "Svenska", 18, false),
        ClusterLanguage("tr", "Türkçe", 19, false),
    )

    /**
     * 0x197; [volume] in the cluster's steps 0..35. [language] is an ISO code. A system language is only
     * sent where its value is confirmed ([isChosen] false), else as English; a chosen one always is.
     */
    fun languageVolume(language: String, volume: Int, isChosen: Boolean = false) = bytes(
        LANGUAGES.firstOrNull { it.code == language && (isChosen || it.isConfirmed) }?.value ?: 0x03, (volume.coerceIn(0, 35) shl 2) or 3, 0xF7, 0x0F, 0xFF,
    )

    /** The head unit's volume (0..[max]) in the cluster's 0..35. */
    fun clusterVolume(volume: Int, max: Int): Int = if (max <= 0) 0 else (volume.coerceIn(0, max) * 35 + max / 2) / max

    val identity = bytes(0x70, 0, 0, 0x04)

    /** 0x0FA, sent three times after booting. */
    val bootEvent = bytes(0x3F, 0xFF, 0x07)

    // ---- Navigation ----

    /**
     * TBT_Display_Type (byte 0 of 0x115), as seen on a real car. Everything not named here (0, 4-7, 0xB,
     * 0xC, 0xE, 0xF, 0x10, 0x15, 0x16) only shows a loading circle.
     */
    object Display {
        const val LOADING = 0

        /** The loading circle with "Preparing navigation". */
        const val PREPARING = 1

        /** About to arrive at the destination (it is in front). */
        const val ARRIVING = 2
        const val ARRIVED = 3

        /** The compass: no active navigation. */
        const val NO_NAVIGATION = 8

        /** The loading circle with "Calculating...". */
        const val CALCULATING = 9

        /** The loading circle with "Recalculating...". */
        const val RECALCULATING = 0x0A

        /** A street ahead, with the arrow's [Direction] (see there). */
        const val FORWARD_STREET = 0x0D

        /** A crossing on the right/left; the direction either drives on or into the crossing. */
        const val CROSSING_RIGHT = 0x11
        const val CROSSING_LEFT = 0x12

        /** As the crossings, but the crossed road also continues forward: it has a second street ahead on that side. */
        const val CROSSING_RIGHT_ALSO_FORWARD = 0x13
        const val CROSSING_LEFT_ALSO_FORWARD = 0x14

        /** As [CROSSING_RIGHT]/[CROSSING_LEFT], but the crossing can't be continued after the crossed road. */
        const val CROSSING_RIGHT_NO_CONTINUATION = 0x17
        const val CROSSING_LEFT_NO_CONTINUATION = 0x18

        /** Our street splits into a left and a right one; direction 0C-0E takes the right, 24-26 the left. */
        const val SPLIT = 0x19

        /** Turning around on the street one is in (OEM recording: direction 0C-0E right, 24-26 left). 0D with 15 is the U-turn onto another street. */
        const val U_TURN = 0x1F

        /** A roundabout; the direction is the exit (see [Direction.ROUNDABOUT_EXITS]). */
        const val ROUNDABOUT_ANTICLOCKWISE = 0x20
        const val ROUNDABOUT_CLOCKWISE = 0x21

        /**
         * Two 2-lane highways side by side (direction 0C-0E: continue on / go to the right one, 24-26: left).
         * In 0x2B the right one rises (hill), in 0x2C the left one; 0x2D/0x2E are the same with a tunnel
         * (0x2D like 0x2B, 0x2E like 0x2C). The roles of 0C-0E and 24-26 swap between the pairs:
         * 0x2B 0C-0E = stay right, 24-26 = right to left; 0x2C 0C-0E = left to right, 24-26 = stay left.
         */
        const val HIGHWAYS_RIGHT_RISES = 0x2B
        const val HIGHWAYS_LEFT_RISES = 0x2C
        const val HIGHWAYS_LEFT_SIMPLE_RIGHT_TUNNEL = 0x2D
        const val HIGHWAYS_RIGHT_SIMPLE_LEFT_TUNNEL = 0x2E

        /**
         * Highway view: a thick street with a forward arrow and a km text; the direction does not matter.
         * Also 0x4A-0x50, 0x53, 0x5C-0x5F, 0x6C-0x6F, 0x7F-0x88, 0x8E-0x8F, 0x96-0xA2, 0xA6-0xAB, 0xAF, 0xB3-0xB7
         * and 0xB9-0xBF. Anything from 0xCC to 0xFF is only the loading animation.
         */
        const val HIGHWAY = 0x40

        /**
         * The highway view with the metres to the next turn on top and that turn shown; direction does not matter.
         * [HIGHWAY_NEXT_FORWARD] 0x41, then the following codes (see [HighwayNext]).
         */
        const val HIGHWAY_NEXT_FORWARD = 0x41
    }

    /** The next turn of the highway view (display type 0x41 and up), with 0x41 = forward as the base. */
    object HighwayNext {
        const val HALF_RIGHT = 0x42
        const val RIGHT = 0x43

        /** Right in the opposite direction than half right: almost reversing. */
        const val EXTRA_RIGHT = 0x44
        const val EXTRA_LEFT = 0x45
        const val LEFT = 0x46
        const val HALF_LEFT = 0x47
        const val U_TURN_LEFT = 0x48
        const val U_TURN_RIGHT = 0x49
        const val EXIT_RIGHT = 0x51
        const val EXIT_LEFT = 0x52

        /** The highway enters a tunnel; take the exit before it. */
        const val EXIT_RIGHT_BEFORE_TUNNEL = 0x54
        const val EXIT_LEFT_BEFORE_TUNNEL = 0x55

        /** Unknown; maybe the highway ends and turns into a regular street. */
        const val HIGHWAY_END = 0x56

        /** An exit on that side, but stay on the highway. */
        const val STAY_EXIT_LEFT = 0x57
        const val STAY_EXIT_RIGHT = 0x58
        const val TUNNEL = 0x59

        /** Into the tunnel, though another street leaves on that side. */
        const val TUNNEL_STREET_LEFT = 0x5A
        const val TUNNEL_STREET_RIGHT = 0x5B

        /** Roundabout (anti-clockwise) exits: forward, between forward and right (0x61, 0x62), right, ... */
        const val ROUNDABOUT_FORWARD = 0x60
        const val ROUNDABOUT_FORWARD_RIGHT = 0x61
        const val ROUNDABOUT_RIGHT = 0x63
        const val ROUNDABOUT_RIGHT_BACK = 0x64
        const val ROUNDABOUT_SAME = 0x66
        const val ROUNDABOUT_LEFT_BACK = 0x67
        const val ROUNDABOUT_LEFT = 0x69
        const val ROUNDABOUT_FORWARD_LEFT = 0x6A

        /**
         * Arriving, then driving forward: 0x70 (destination straight), 0x71 right of the road, 0x72 left.
         * The 1st to 4th destination point follow in threes: 0x73-0x75, 0x76-0x78, ... up to 0x7E (left).
         */
        const val ARRIVE = 0x70
        const val ARRIVE_RIGHT = 0x71
        const val ARRIVE_LEFT = 0x72

        /** The [point]'th (1..4) destination point; [side] 0 straight, 1 right of the road, 2 left. */
        fun arriveAtPoint(point: Int, side: Int) = 0x70 + point.coerceIn(1, 4) * 3 + side.coerceIn(0, 2)

        /** Must walk the rest on foot to the destination. */
        const val WALK_TO_DESTINATION = 0x89

        /** Walk to the [point]'th (1..4) destination point (0x8A-0x8D). */
        fun walkToPoint(point: Int) = 0x89 + point.coerceIn(1, 4)

        /** The road splits into a left and a right one; take the right (0x90) or the left (0x91) one. */
        const val SPLIT_TAKE_RIGHT = 0x90
        const val SPLIT_TAKE_LEFT = 0x91

        /** The road goes forward but a slight street splits off: stay forward or take it (0x92 to 0x95). */
        const val SPLIT_RIGHT_STAY = 0x92
        const val SPLIT_RIGHT_TAKE = 0x93
        const val SPLIT_LEFT_STAY = 0x94
        const val SPLIT_LEFT_TAKE = 0x95

        /** Exactly like [HIGHWAY_NEXT_FORWARD]. */
        const val NEXT_FORWARD_ALIAS = 0xA3

        /** The forward arrow rotated 45 degrees to the right (0xA4) or left (0xA5). */
        const val ROTATED_RIGHT_45 = 0xA4
        const val ROTATED_LEFT_45 = 0xA5

        /** Stay on the road; with the curved highway exit on the right (0xAD) or left (0xAE). */
        const val STAY_ON_ROAD = 0xAC
        const val HIGHWAY_EXIT_CURVED_RIGHT = 0xAD
        const val HIGHWAY_EXIT_CURVED_LEFT = 0xAE

        const val ENTER_FERRY = 0xB0

        /** Underwater tunnel with a round entrance (assumed). */
        const val ENTER_UNDERWATER_TUNNEL = 0xB1
        const val TOLL = 0xB2

        /** A "TG" symbol with cash: unclear what it means. */
        const val TG_CASH = 0xB8

        /** The roundabout exits 0x60-0x6B clockwise: the same exit as their anti-clockwise code, plus 0x60. */
        fun clockwise(roundaboutCode: Int) = roundaboutCode + 0x60
    }

    /**
     * TBT_Direction codes (byte 3 of 0x115). Meaning depends on the display type; for
     * [Display.FORWARD_STREET] it is the arrow's angle in steps of 3 (25 degrees each): right 3..0x15,
     * left 0x30 minus the right code. Everything not named is no arrow.
     */
    object Direction {
        const val FORWARD = 0

        /** A street without any arrow. */
        const val NONE = 0x18

        /** [steps] x 25 degrees to the right (1..7; 7 is almost a reverse). */
        fun right(steps: Int): Int = steps.coerceIn(1, 7) * 3

        /** [steps] x 25 degrees to the left (1..7). */
        fun left(steps: Int): Int = 0x30 - steps.coerceIn(1, 7) * 3

        /** The crossing types: 0-2 drive forward (past the crossing), the others drive into it. */
        const val CROSSING_RIGHT_ENTER = 0x0C
        const val CROSSING_LEFT_ENTER = 0x24

        /** Splits and highways: 0C-0E go right, 24-26 left. */
        const val RIGHT_BRANCH = 0x0C
        const val LEFT_BRANCH = 0x24

        /**
         * Roundabout exits (display types 0x20 and 0x21; both point to the same exit): direction to the share
         * of the way around, estimated from the picture. Right: 0 forward exit, 3 10 %, 6 25 %, 9 40 %,
         * 0C 50 %, 0F 60 %, 12 75 %, 15 85 %, 18 100 % (the entry). Left: 1B 85 %, 1E 75 %, 21 60 %,
         * 24 50 %, 27 40 %, 2A 25 %, 2D 10 %. Anything else shows nothing.
         */
        val ROUNDABOUT_EXITS: Map<Int, Int> = mapOf(
            0 to 0, 0x03 to 10, 0x06 to 25, 0x09 to 40, 0x0C to 50, 0x0F to 60, 0x12 to 75, 0x15 to 85, 0x18 to 100,
            0x1B to 85, 0x1E to 75, 0x21 to 60, 0x24 to 50, 0x27 to 40, 0x2A to 25, 0x2D to 10,
        )
    }

    const val TBT_NONE = Direction.NONE

    /** The display type and direction a maneuver is shown with by default. */
    fun defaultDirection(maneuver: Maneuver): Int? = when (maneuver) {
        Maneuver.STRAIGHT -> Direction.FORWARD
        Maneuver.SLIGHT_RIGHT -> Direction.right(1)
        Maneuver.RIGHT -> Direction.right(4)
        Maneuver.SHARP_RIGHT -> Direction.right(5)
        // Turning around on the same street: display 1F, with the codes of the OEM recording.
        Maneuver.U_TURN_RIGHT -> Direction.RIGHT_BRANCH
        Maneuver.SLIGHT_LEFT -> Direction.left(1)
        Maneuver.LEFT -> Direction.left(4)
        Maneuver.SHARP_LEFT -> Direction.left(5)
        Maneuver.U_TURN_LEFT -> Direction.LEFT_BRANCH
        // Forks use the split view, whose codes are the crossing's branches.
        Maneuver.FORK_RIGHT -> Direction.RIGHT_BRANCH
        Maneuver.FORK_LEFT -> Direction.LEFT_BRANCH
        // These pick their own display type (see displayFor); the direction does not matter there.
        Maneuver.EXIT_LEFT, Maneuver.EXIT_RIGHT, Maneuver.FERRY -> Direction.FORWARD
        Maneuver.ROUNDABOUT, Maneuver.ARRIVE, Maneuver.ARRIVE_LEFT, Maneuver.ARRIVE_RIGHT -> null
    }

    /** The display type that shows [maneuver] by itself, instead of an arrow; null = arrows (0x0D). */
    fun displayFor(maneuver: Maneuver?): Int? = when (maneuver) {
        Maneuver.EXIT_RIGHT -> HighwayNext.EXIT_RIGHT
        Maneuver.EXIT_LEFT -> HighwayNext.EXIT_LEFT
        Maneuver.FERRY -> HighwayNext.ENTER_FERRY
        Maneuver.FORK_LEFT, Maneuver.FORK_RIGHT -> Display.SPLIT
        Maneuver.U_TURN_LEFT, Maneuver.U_TURN_RIGHT -> Display.U_TURN
        Maneuver.ARRIVE -> Display.ARRIVING
        Maneuver.ARRIVE_RIGHT -> HighwayNext.ARRIVE_RIGHT
        Maneuver.ARRIVE_LEFT -> HighwayNext.ARRIVE_LEFT
        else -> null
    }

    /**
     * The roundabout direction for Maps' exit [angle] (1..360, along the roundabout's direction from the way in:
     * 180 is straight on, 360 back where one came from). The exit's offset from straight is matched to the
     * share of the way round; [isClockwise] (traffic keeps left) turns the exits below 180 to the left.
     */
    fun roundaboutDirection(angle: Int, isClockwise: Boolean): Int {
        var offset = (if (isClockwise) angle - 180 else 180 - angle).coerceIn(-180, 180) // positive: right
        // Back where one came from has no side: the table's 100 % is on the right.
        if (offset == -180) offset = 180
        val share = Math.abs(offset) * 100 / 180
        val side = Direction.ROUNDABOUT_EXITS.filter { (code, _) -> if (offset >= 0) code <= 0x18 else code == 0 || code >= 0x1B }
        return side.minByOrNull { (_, percent) -> Math.abs(percent - share) }?.key ?: Direction.FORWARD
    }

    /**
     * Roundabout exit direction when Google Maps / Car App did not give an exit angle, estimated from
     * the exit number (assuming a 4-way roundabout: 1 = 90 deg, 2 = straight, 3 = 270 deg, 4+ = entry).
     */
    fun roundaboutFallbackDirection(exitNumber: Int?, isClockwise: Boolean): Int = when (exitNumber) {
        1 -> if (isClockwise) Direction.LEFT_BRANCH else Direction.RIGHT_BRANCH
        3 -> if (isClockwise) Direction.RIGHT_BRANCH else Direction.LEFT_BRANCH
        null, 2 -> Direction.FORWARD
        else -> 0x18
    }

    /** Direction code (byte 3) for `0x1E7` trip/next-turn frame, covering maneuvers with dedicated 0x115 displays too. */
    fun tripDirection(navigation: NavigationState, arrows: Map<Maneuver, Int>, isLeftHand: Boolean): Int {
        val maneuver = navigation.maneuver ?: return Direction.NONE
        return when (maneuver) {
            Maneuver.ROUNDABOUT -> {
                val clockwise = navigation.isRoundaboutClockwise ?: isLeftHand
                navigation.roundaboutExitAngle?.let { roundaboutDirection(it, clockwise) }
                    ?: roundaboutFallbackDirection(navigation.roundaboutExitNumber, clockwise)
            }
            Maneuver.EXIT_LEFT -> Direction.left(1)
            Maneuver.EXIT_RIGHT -> Direction.right(1)
            Maneuver.FERRY, Maneuver.ARRIVE -> Direction.FORWARD
            Maneuver.ARRIVE_LEFT -> Direction.LEFT_BRANCH
            Maneuver.ARRIVE_RIGHT -> Direction.RIGHT_BRANCH
            else -> arrows[maneuver] ?: Direction.NONE
        }
    }

    /** The arrow view counts the bar down over the last 300 m (assumed; 10 m was recorded as 10 %). */
    fun barLevel(metersToTurn: Int): Int = (metersToTurn.coerceIn(0, 300) + 29) / 30

    /** 0x115 with a route. */
    fun turn(direction: Int, metersToTurn: Int, displayType: Int = Display.FORWARD_STREET): ByteArray {
        val distance = metersToTurn.coerceIn(0, 0xFFFF)
        return bytes(displayType, 0, 0, direction, distance shr 8, distance and 0xFF, 0, barLevel(distance) shl 4)
    }

    /**
     * 0x115 without a route: the cluster's compass ([Display.NO_NAVIGATION], direction in 16 steps of 3).
     * Which step is north is not confirmed; north is assumed to be 0.
     */
    fun compass(degrees: Float?): ByteArray {
        val step = if (degrees == null) 0 else Math.floorMod(Math.round(degrees / 22.5f), 16)
        return bytes(Display.NO_NAVIGATION, 0, 0, step * 3)
    }

    /** 0x123; the bar in percent, null without a route. */
    fun turnBar(metersToTurn: Int?) =
        bytes(0xFF, 0xFF, 0xFF, 0, 0, 0, 0, if (metersToTurn == null) 0 else barLevel(metersToTurn) * 10)

    /** 0x1E7 with a route. */
    fun destination(metersLeft: Int?, minutesLeft: Int?, direction: Int, metersToTurn: Int?): ByteArray {
        // Unit nibble: 0 m (whole metres), 1 km (with tenths), 15 invalid.
        val (unit, whole, tenth) = when {
            metersLeft == null || metersLeft < 0 -> Triple(15, 0xFFFF, 0)
            metersLeft < 1000 -> Triple(0, metersLeft, 0)
            else -> ((metersLeft + 50) / 100).let { Triple(1, (it / 10).coerceAtMost(0xFFFF), it % 10) }
        }
        val minutes = minutesLeft?.takeIf { it >= 0 }?.coerceIn(0, 254 * 60 + 59)
        return bytes(
            (unit shl 4) or tenth,
            minutes?.div(60) ?: 0xFF,
            minutes?.rem(60) ?: 0xFF,
            direction,
            whole shr 8,
            whole and 0xFF,
            metersToTurn?.takeIf { it >= 0 }?.coerceIn(0, 254) ?: 0xFF,
        )
    }

    val noDestination = bytes(0xF0, 0xFF, 0xFF, 0, 0, 0, 0xFF)

    /** 0x1E5; [limit] in [isMph] units, null = no limit known. */
    fun speedLimit(limit: Int?, isMph: Boolean): ByteArray = speedInfo(limit, isMph, null)

    /**
     * 0x1E5 HU_CLU_PE_11: the speed limit and, unconfirmed, a camera warning. Signals (Motorola bit
     * numbering): byte 0 high nibble Navi_MobileSpdTrap, low Navi_FixedSpdTrap; byte 1 high
     * Navi_SpdRedlightTrap, bits 3..2 Navi_OverSpdAlarm; byte 2 Navi_NonSpdTrap (5 bits); byte 5 low
     * Navi_BusSpdTrap; byte 6 limit type, unit and info type; byte 7 Navi_SpdLimit. The trap nibbles
     * are the camera's limit in tens of km/h. Only the limit has been seen on a car.
     */
    fun speedInfo(limit: Int?, isMph: Boolean, camera: SpeedCamera?): ByteArray {
        val data = if (limit == null || limit !in 1..254) bytes(0, 0x0C, 0, 0, 0, 0, 0x04, 0)
        else bytes(0, 0x0C, 0, 0, 0, 0, if (isMph) 0x98 else 0x94, limit)
        if (camera == null) return data
        // Without its own limit a camera counts at the road's.
        val kmh = camera.limitKmh ?: limit?.let { if (isMph) (it * 1.609).roundToInt() else it }
        val tens = kmh?.let { ((it + 5) / 10).coerceIn(1, 15) }
        val i = { v: Int -> v.toByte() }
        when {
            tens == null || camera.kind == SpeedCamera.Kind.OTHER -> data[2] = i(1)
            camera.kind == SpeedCamera.Kind.MOBILE -> data[0] = i(tens shl 4)
            camera.kind == SpeedCamera.Kind.RED_LIGHT -> data[1] = i((tens shl 4) or 0x0C)
            else -> data[0] = i(tens)
        }
        return data
    }

    // ---- Position ----

    /** 0x560; [degrees] clockwise from north, null without a GPS heading. */
    fun heading(degrees: Float?): ByteArray {
        val raw = if (degrees == null) 0xFF else Math.floorMod(Math.round(degrees / 2f), 180)
        return bytes(raw, 0x1F)
    }

    /** 0x570: the encoding is unknown; the OEM unit sends zeros without a fix. */
    val noPosition = bytes()

    // ---- Frames the OEM unit sends with contents that never changed ----

    private fun filled(first: Int, fill: Int = 0xFF) = ByteArray(8) { (if (it == 0) first else fill).toByte() }

    val idle: Map<Int, ByteArray> = mapOf(
        0x196 to bytes(0xFF, 0xFC, 0x3F, 0x03, 0xFF),
        0x1C0 to bytes(0, 0, 0, 0, 0x3F),
        0x1CA to bytes(0xFF, 0xFF, 0x00, 0xFF, 0xFF, 0x7F, 0xFF, 0xFF),
        0x504 to bytes(0xFF, 0x00, 0xF0),
        0x507 to filled(0xFF),
        0x50F to bytes(0xFF, 0xFF, 0xFF, 0xFF, 0x7F),
        0x51A to bytes(0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xF8, 0x0F, 0xFF),
        0x51B to bytes(0xF7, 0xFF, 0xCF, 0x00, 0x7F, 0xFF, 0xFF, 0xFF),
        0x51C to filled(0x07),
        0x51D to filled(0x7F),
        0x51E to bytes(0x37, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF),
    )

    /** 0x440 as the OEM unit sends it alone on the bench ("LimpHome"). */
    val networkManagement = bytes(0x40, 0x04, 0, 0, 0, 0, 0xFF, 0xFF)

    // ---- Texts (ISO-TP, UTF-16LE) ----

    /** U+00F4, which the OEM unit puts in front of the destination. */
    private val DESTINATION_PREFIX = byteArrayOf(0xF4.toByte(), 0)

    /** [value] cut to what one transfer holds; an empty string clears the text on the cluster. */
    fun text(value: String, isDestination: Boolean = false): ByteArray {
        val prefix = if (isDestination) DESTINATION_PREFIX else ByteArray(0)
        var length = value.length.coerceAtMost((CanboxProtocol.TEXT_MAX - prefix.size) / 2)
        // Not half of a surrogate pair.
        if (length in 1 until value.length && value[length - 1].isHighSurrogate()) length--
        val body = value.substring(0, length).toByteArray(Charsets.UTF_16LE)
        return prefix + if (body.isEmpty()) ByteArray(if (isDestination) 1 else 2) else body
    }
}
