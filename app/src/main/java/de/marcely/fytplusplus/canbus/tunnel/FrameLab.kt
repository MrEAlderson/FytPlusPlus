package de.marcely.fytplusplus.canbus.tunnel

/**
 * What the test screen's turn-by-turn lab sends: the 0x115 fields the OEM unit never used on the bench,
 * frames of the reference DBC (`hyundai_2015_mcan.dbc` of commaai/opendbc) that the bench recordings
 * don't contain, and the ISO-TP text channels for Android Auto, CarPlay and turn-by-turn text. The
 * meanings come from the Gen5W community's research (Open-HMG, Evergreen, ch0iiih), not from this car.
 */
object FrameLab {

    // ---- 0x115 with every field ----

    /**
     * All fields of 0x115 (TBT). [sideStreets] is the bitmask of the junction's roads (see [sideStreetAngle]),
     * [combined] TBT_Combined_Side_Street (Gen5W: 1 road beside a right exit, 2 left, 3 both, 4 neither),
     * [unit] 0 m, 1 km, 2 mi, 3 ft, 4 yd, [decimal] TBT_DistancetoTurnPoint (probably the tenths digit,
     * 15 none: untested), [bar] the bar in tens of percent.
     */
    data class TurnFrame(
        val displayType: Int = 0x0D,
        val sideStreets: Int = CROSSROAD,
        val direction: Int = 0x0C,
        val distance: Int = 100,
        val combined: Int = 0,
        val unit: Int = 0,
        val decimal: Int = 0,
        val bar: Int = 4,
    ) {
        fun bytes(): ByteArray {
            val d = distance.coerceIn(0, 0xFFFF)
            val s = sideStreets and 0xFFFF
            return byteArrayOf(
                displayType.toByte(), (s shr 8).toByte(), s.toByte(), direction.toByte(),
                (d shr 8).toByte(), d.toByte(),
                (((unit and 0xF) shl 4) or (combined and 0xF)).toByte(),
                (((bar and 0xF) shl 4) or (decimal and 0xF)).toByte(),
            )
        }
    }

    /** Straight on, 90° right and 270° (left): an ordinary crossroad. */
    const val CROSSROAD = 0x0811

    /** The direction, in degrees clockwise from straight on, of side street bit [bit] (0..14; bit 15 draws nothing). */
    fun sideStreetAngle(bit: Int): Double = when (bit) {
        0 -> 0.0
        in 1..7 -> 22.5 * bit
        in 8..14 -> 22.5 * (bit + 1)
        else -> Double.NaN
    }

    /** The side street bit of a road leaving at [degrees] (clockwise, 0 ahead); null for the incoming road (169-192°). */
    fun sideStreetBit(degrees: Double): Int? {
        val a = ((degrees % 360) + 360) % 360
        val sector = Math.round(a / 22.5).toInt() % 16
        return when (sector) {
            0 -> 0
            in 1..7 -> sector
            8 -> null
            else -> sector - 1
        }
    }

    /** Display types to try, with what the Gen5W research calls them. */
    val DISPLAY_TYPES = listOf(
        0x0D to "13 turn (3D)",
        0x11 to "17 exit right", 0x12 to "18 exit left",
        0x13 to "19 exit right, combi", 0x14 to "20 exit, combi?", 0x15 to "21 exit left, combi",
        0x17 to "23 exit right", 0x18 to "24 exit left",
        0x19 to "25 fork", 0x1F to "31 U-turn",
        0x20 to "32 roundabout ccw", 0x21 to "33 roundabout cw",
        0x2B to "43 overpass", 0x2C to "44 overpass side road", 0x2D to "45 underpass", 0x2E to "46 underpass side road",
        0x02 to "2 to destination", 0x03 to "3 arrived", 0x08 to "8 compass",
        0x09 to "9 calculating", 0x0A to "10 rerouting",
        0x41 to "65 straight", 0x42 to "66 slight right", 0x43 to "67 right", 0x44 to "68 sharp right",
        0x51 to "81 keep right", 0x52 to "82 keep left", 0x56 to "86 exit, no side",
        0x60 to "96 roundabout straight", 0x61 to "97 roundabout 45°",
        0x90 to "144 Y fork right", 0x91 to "145 Y fork left",
        0xA3 to "163 exit straight", 0xA4 to "164 exit right", 0xA5 to "165 exit left",
        0xAC to "172 freeway straight", 0xAD to "173 ramp right", 0xAE to "174 ramp left",
        0xB0 to "176 ferry", 0xB2 to "178 toll", 0xC0 to "192 roundabout cw straight",
    )

    /** Units of the high nibble of byte 6. */
    val UNITS = listOf("m", "km", "mi", "ft", "yd")

    /** Ready made frames: title, frame, bar of 0x123 in percent. */
    val SCENARIOS = listOf(
        Triple("Crossroad, right in 100 m", TurnFrame(), 70),
        Triple("Crossroad, left", TurnFrame(direction = 0x24), 70),
        Triple("Same without side streets", TurnFrame(sideStreets = 0), 70),
        Triple("T-junction, right", TurnFrame(sideStreets = 0x0810), 70),
        Triple("Five roads, half right", TurnFrame(sideStreets = 0x4815, direction = 0x06), 70),
        Triple("All roads (FFFF)", TurnFrame(sideStreets = 0xFFFF), 70),
        Triple("Roundabout, exit left, 3 arms", TurnFrame(displayType = 0x20, direction = 0x24), 70),
        Triple("Exit right, road beside (1)", TurnFrame(displayType = 0x11, sideStreets = 0, combined = 1), 70),
        Triple("Exit left, road beside (2)", TurnFrame(displayType = 0x12, sideStreets = 0, direction = 0x24, combined = 2), 70),
        Triple("Exit right, both (3)", TurnFrame(displayType = 0x11, sideStreets = 0, combined = 3), 70),
        Triple("1.2 km? (km + decimal 2)", TurnFrame(sideStreets = 0, distance = 1, unit = 1, decimal = 2, bar = 0), 0),
        Triple("0.5 mi? (mi + decimal 5)", TurnFrame(sideStreets = 0, distance = 0, unit = 2, decimal = 5, bar = 0), 0),
        Triple("300 yd (unit 4)", TurnFrame(sideStreets = 0, distance = 300, unit = 4, bar = 0), 0),
        Triple("250 ft (unit 3)", TurnFrame(sideStreets = 0, distance = 250, unit = 3, bar = 2), 20),
    )

    /** 0x123 with the bar in percent (TBT_BarGraph100Level). */
    fun bar(percent: Int): ByteArray = byteArrayOf(-1, -1, -1, 0, 0, 0, 0, percent.coerceIn(0, 100).toByte())

    // ---- Reference DBC frames ----

    /** A Motorola (big endian) signal; [start] is its most significant bit, numbered as a DBC does. */
    class Signal(val name: String, val start: Int, val length: Int, val note: String = "", val default: Int = 0) {
        val max: Long get() = (1L shl length) - 1
    }

    fun encode(data: ByteArray, signal: Signal, value: Int) {
        var pos = signal.start
        for (i in 0 until signal.length) {
            val isSet = (value.toLong() shr (signal.length - 1 - i)) and 1L == 1L
            val byte = pos / 8
            val mask = 1 shl (pos % 8)
            data[byte] = (if (isSet) data[byte].toInt() or mask else data[byte].toInt() and mask.inv()).toByte()
            pos = if (pos % 8 == 0) pos + 15 else pos - 1
        }
    }

    fun decode(data: ByteArray, signal: Signal): Int {
        var pos = signal.start
        var value = 0L
        for (i in 0 until signal.length) {
            value = (value shl 1) or ((data[pos / 8].toInt() shr (pos % 8)) and 1).toLong()
            pos = if (pos % 8 == 0) pos + 15 else pos - 1
        }
        return value.toInt()
    }

    /** A frame of the reference DBC; [base] fills the bits no signal covers. */
    class ReferenceFrame(
        val id: Int,
        val name: String,
        val note: String,
        val signals: List<Signal>,
        val base: ByteArray = ByteArray(8),
    ) {
        fun bytes(values: Map<String, Int>): ByteArray {
            val data = base.copyOf()
            for (s in signals) encode(data, s, values[s.name] ?: s.default)
            return data
        }
    }

    private fun ff() = ByteArray(8) { -1 }

    val REFERENCE_FRAMES = listOf(
        ReferenceFrame(
            0x1E6, "HU_CLU_PE_12", "Distance and time to the destination, and a compass. Cluster and HUD.",
            listOf(
                Signal("Navi_DistToDest_I", 7, 16, "whole part", 12),
                Signal("Navi_DistToDest_F", 19, 4, "tenths", 3),
                Signal("Navi_DistToDest_U", 23, 4, "unit, probably 0 m, 1 km, 2 mi", 1),
                Signal("Navi_EstimHour", 31, 8, "hours", 0),
                Signal("Navi_EstimMin", 37, 6, "minutes", 25),
                Signal("Navi_EstimTimeType", 39, 2, "probably arrival time vs. time left", 0),
                Signal("Navi_Compass", 45, 6, "(raw - 1) x 7.5 degrees", 13),
            ),
        ),
        ReferenceFrame(
            0x11E, "HU_CLU_PE_10", "Navi_TBTInfo: one byte, no values documented. Cluster and gateway.",
            listOf(Signal("Navi_TBTInfo", 63, 8, "unknown", 0)),
        ),
        ReferenceFrame(
            0x114, "HU_CLU_PE_01", "Head unit state, navigation on/off, preset, track, play time and frequency.",
            listOf(
                Signal("HU_OpState", 6, 7, "operating state", 0),
                Signal("HU_Navi_On_Off", 7, 1, "1 = navigation on", 1),
                Signal("HU_Preset_Number", 12, 5, "preset - 1", 0),
                Signal("HU_Tuner_Area", 15, 3, "", 0),
                Signal("HU_Track_Number", 23, 16, "", 1),
                Signal("HU_Play_time_Sec", 39, 6, "", 30),
                Signal("HU_Play_time_Min", 33, 7, "", 1),
                Signal("HU_Play_time_Hour", 42, 6, "", 0),
                Signal("HU_Disc_select_No", 59, 4, "", 0),
                Signal("HU_Frequency", 52, 9, "", 0),
            ),
        ),
        ReferenceFrame(
            0x03E, "HU_Navi_E_00", "Speed limit information (SLIF) of the map. Cluster, HUD and gateway.",
            listOf(
                Signal("Navi_SLIF_SpdUnit", 1, 2, "probably 0 km/h, 1 mph", 0),
                Signal("Navi_SLIF_Frwinfo", 4, 3, "freeway info", 0),
                Signal("Navi_SLIF_LinkClass", 7, 3, "road class", 0),
                Signal("Navi_SLIF_SpdLimit", 15, 8, "1-254", 50),
                Signal("Navi_SLIF_CountryCode", 23, 10, "", 0),
                Signal("Navi_SLIFMapSource", 29, 4, "0-8", 0),
            ),
        ),
        ReferenceFrame(
            0x057, "HU_E_02", "NaviValidity. Cluster and gateway.",
            listOf(Signal("NaviValidity", 1, 2, "", 1)),
        ),
        ReferenceFrame(
            0x506, "HU_CLU_P_00", "Distance, time and azimuth to the destination (older layout). Cluster and HUD.",
            listOf(
                Signal("NV_EstDist_Unit", 7, 4, "unit", 1),
                Signal("NV_EstDist_F", 3, 4, "tenths", 3),
                Signal("NV_EstHour", 15, 8, "", 0),
                Signal("NV_EstMin", 23, 8, "", 25),
                Signal("NV_Azimuth", 31, 8, "", 0),
                Signal("NV_EstDist_I", 39, 16, "whole part", 12),
                Signal("NV_EstimTimeType", 49, 2, "", 0),
                Signal("NV_EstimTimeFormat", 51, 2, "", 0),
            ),
        ),
        ReferenceFrame(
            0x507, "HU_CLU_P_01", "Distances to the next three turns. The OEM unit sends all FF here.",
            listOf(
                Signal("NV_DistToTurn_Unit", 7, 4, "unit", 0),
                Signal("NV_DistToTurn_F1", 3, 4, "", 0),
                Signal("NV_DistToTurn_F2", 15, 4, "", 0),
                Signal("NV_DistToTurn_F3", 11, 4, "", 0),
                Signal("NV_DistToTurn_I1", 23, 16, "", 150),
                Signal("NV_DistToTurn_I2", 39, 16, "", 400),
                Signal("NV_DistToTurn_I3", 55, 16, "", 900),
            ),
            ff(),
        ),
        ReferenceFrame(
            0x508, "HU_CLU_P_02", "Navigation time.",
            listOf(
                Signal("NV_TIME_TYPE", 3, 4, "", 0),
                Signal("NV_Hour", 15, 8, "", 12),
                Signal("NV_Min", 23, 8, "", 34),
            ),
        ),
        ReferenceFrame(
            0x1C0, "HU_DATC_PE_00", "Phone and voice activity for cluster and climate. The OEM unit keeps 3 in both, even in a call.",
            listOf(
                Signal("HU_VRActivity", 33, 2, "", 3),
                Signal("HU_PhoneActivity", 35, 2, "try 1 or 2 during a call", 3),
                Signal("BlowerNoiseControl", 37, 2, "", 3),
            ),
        ),
    )

    // ---- ISO-TP text channels ----

    /** A text channel: the head unit sends on [id], the cluster answers (flow control) on [answerId]. */
    class TextChannel(val id: Int, val answerId: Int, val title: String, val note: String)

    val TEXT_CHANNELS = listOf(
        TextChannel(0x4F4, 0x4F5, "Android Auto (TP_HU_ANDAUTO_CLU)", "Never recorded. Probably the text while Android Auto is the source."),
        TextChannel(0x4F2, 0x4F3, "CarPlay (TP_HU_CARPLAY_CLU)", "Never recorded. Probably the text while CarPlay is the source."),
        TextChannel(0x4BB, 0x4AB, "Turn-by-turn text (TP_HU_TBT_CLU)", "Never recorded. Probably the road of the next turn."),
        TextChannel(0x4F6, 0x4F7, "Media title (known to work)", "For comparison: the cluster answered it on the car."),
    )

    /** ISO-TP padding the OEM unit uses. */
    private const val PAD: Byte = 0xAA.toByte()

    /** [prefix] and [text] in UTF-16LE, as the OEM unit sends its texts. */
    fun payload(text: String, prefix: ByteArray = ByteArray(0)): ByteArray =
        prefix + text.toByteArray(Charsets.UTF_16LE).let { if (it.isEmpty()) ByteArray(2) else it }

    /** A single frame with all of [payload], or null if it doesn't fit (7 bytes at most, 3 characters). */
    fun singleFrame(payload: ByteArray): ByteArray? {
        if (payload.size !in 1..7) return null
        return ByteArray(8) { i -> if (i == 0) payload.size.toByte() else payload.getOrElse(i - 1) { PAD } }
    }

    /** The first frame of a longer [payload]: enough to see whether the cluster answers with flow control. */
    fun firstFrame(payload: ByteArray): ByteArray {
        val length = payload.size.coerceAtMost(0xFFF)
        return ByteArray(8) { i ->
            when (i) {
                0 -> (0x10 or (length shr 8)).toByte()
                1 -> length.toByte()
                else -> payload.getOrElse(i - 2) { PAD }
            }
        }
    }

    // ---- Calls ----

    /** Codes for byte 0 of 0x122 during a call: 72-74 recorded, 71 only from the canbox firmware. */
    val CALL_SOURCES = listOf(
        0x71 to "71 incoming? (assumed)",
        0x72 to "72 active",
        0x73 to "73 ending",
        0x74 to "74 dialing",
        0x70 to "70 untried",
        0x75 to "75 untried",
        0x76 to "76 untried",
        0x77 to "77 untried",
    )
}
