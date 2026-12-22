package de.marcely.fytplusplus.canbus.tunnel

/** Which option sets which byte of the frames the head unit sends, for the test screen. Bytes not named are fixed. */
object FrameDocs {

    private val NOTHING = List(8) { "fixed, as the OEM unit sends it" }

    /** What a display type (byte 0 of 0x115) shows, for the test screen. */
    fun displayName(type: Int): String = when (type) {
        1 -> "Loading, preparing navigation"
        2 -> "Arriving"
        3 -> "Arrived"
        8 -> "Compass (no navigation)"
        9 -> "Loading, calculating"
        0x0A -> "Loading, recalculating"
        0x0D -> "Arrows ahead"
        0x11 -> "Crossing right"
        0x12 -> "Crossing left"
        0x13 -> "Crossing right, also ahead"
        0x14 -> "Crossing left, also ahead"
        0x17 -> "Crossing right, no continuation"
        0x18 -> "Crossing left, no continuation"
        0x19 -> "Street splits"
        0x1F -> "U-turn"
        0x20 -> "Roundabout anti-clockwise"
        0x21 -> "Roundabout clockwise"
        0x2B, 0x2D -> "Two highways (right one rises / tunnel)"
        0x2C, 0x2E -> "Two highways (left one rises / tunnel)"
        0x41 -> "Highway, next: forward"
        in 0x42..0x59, in 0x5A..0x5B -> "Highway, next turn"
        in 0x60..0x6B -> "Highway, next: roundabout anti-clockwise"
        in 0xC0..0xCB -> "Highway, next: roundabout clockwise"
        in 0x70..0x7E -> "Highway, next: arriving"
        in 0x89..0x8D -> "Highway, next: walk"
        in 0x90..0x95 -> "Highway, next: split"
        in 0xA3..0xAE, in 0xB0..0xB2, 0xB8 -> "Highway, next: other"
        0x40, in 0x4A..0x50, 0x53, in 0x5C..0x5F, in 0x6C..0x6F, in 0x7F..0x88, in 0x8E..0x8F,
        in 0x96..0xA2, in 0xA6..0xAB, 0xAF, in 0xB3..0xB7, in 0xB9..0xBF -> "Highway"
        else -> "Loading"
    }

    /** A few display types to jump to on the test screen: label, display type, a direction that shows something. */
    val QUICK_PICKS = listOf(
        Triple("Arrows", 0x0D, 0x0C),
        Triple("Crossing right", 0x11, 0x0C),
        Triple("Crossing left", 0x12, 0x24),
        Triple("Split", 0x19, 0x0C),
        Triple("Roundabout", 0x20, 0x0C),
        Triple("Roundabout cw", 0x21, 0x0C),
        Triple("Highways", 0x2B, 0x0C),
        Triple("Highway", 0x40, 0),
        Triple("Highway next", 0x41, 0),
        Triple("Arriving", 0x02, 0),
        Triple("Loading", 0x09, 0),
    )

    fun bytes(canId: Int): List<String> = when (canId) {
        0x100 -> listOf("Unit type (0x70)", "Version major", "Version minor", "Distribute info (4)", "", "", "", "")
        0x115 -> listOf(
            "Display type: 0D arrows ahead, 11/12 crossing right/left, 13/14 same with a 2nd street ahead, 17/18 crossing without continuation, 02 arriving, 03 arrived, 19 street splits, 1F U-turn, 20/21 roundabout anti-/clockwise, 2B-2E two highways, 40.. highway (41.. with the next turn; 60-6B roundabout, C0-CB the same clockwise), 08 compass, 01 preparing, 09 calculating, 0A recalculating, others loading (Maneuver)",
            "Side streets, high: bit 8-14 roads on the left (202.5-337.5 deg); only 0D and 20/21 draw them",
            "Side streets, low: bit 0 road ahead, bits 1-7 roads on the right (22.5 deg each); 0 = bare arrow",
            "Direction: arrows ahead 00 forward, 03/06/09/0C/0F/12/15 right in 22.5 deg steps, 2D/2A/27/24/21/1E/1B left, 18 no arrow; roundabouts: exit as share of the way round (0 forward .. 18 entry; left 1B-2D); splits and highways 0C-0E right, 24-26 left; crossings 00-02 forward, 0C-0E right / 24-26 left into it; arrival 02 and compass 08: 16 positions x3 clockwise, 0 ahead, 0C right, 18 behind, 24 left (Maneuver / Heading)",
            "Metres to turn, high (Metres to turn)", "Metres to turn, low (Metres to turn)",
            "High nibble: unit (0 m, 1 km, 2 mi, 3 ft, 4 yd); low: combined side street (road beside an exit: 1 right, 2 left, 3 both)",
            "High nibble: bar x10 (Metres to turn); low: probably tenths of the distance (15 none)",
        )
        0x122 -> listOf(
            "Source: 11 FM, 14 AM, 08 Bluetooth, 36 DAB, 0A off, 72 call (Source)",
            "Flags: 81 FM, 01 AM, C1 other; bit 2 pulses on a change (Source)",
            "", "", "", "", "Tuner: E0 | (kHz offset) high (Frequency)", "Tuner low (Frequency)",
        )
        0x123 -> listOf("", "", "", "", "", "", "", "Bar in percent (Metres to turn)")
        0x173 -> listOf("Alive: 3D normal", "", "Bit 5 set while a call runs (Phone)", "", "", "", "", "")
        0x195 -> listOf("", "", "0x38 | preset>>2 (Station button)", "(preset&3)<<6 | 0x3E (Station button)", "", "", "", "")
        0x197 -> listOf(
            "Language (system or chosen)", "Volume step x4 + 3 (Volume)", "Navi status (F7)", "", "", "", "", "",
        )
        0x1E5 -> listOf(
            "High: mobile camera, low: fixed camera, in tens of km/h (Speed camera)",
            "High: red light camera; bits 3-2: over-speed alarm", "Other warning (Speed camera)", "", "",
            "Bus camera", "Limit type and unit: 94 km/h, 98 mph", "Speed limit (Speed limit)",
        )
        0x1E7 -> listOf(
            "High: unit (0 m, 1 km); low: tenths of km (Metres left)", "Hours left (Minutes left)",
            "Minutes left (Minutes left)", "Direction (Maneuver)", "Distance, high (Metres left)",
            "Distance, low (Metres left)", "Metres to turn (Metres to turn)", "",
        )
        0x560 -> listOf("Heading / 2 (Heading)", "0x1F", "", "", "", "", "", "")
        else -> NOTHING
    }
}
