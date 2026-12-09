package de.marcely.fytplusplus.canbus.raise

/** Protocol 447 commands only EV and hybrid models send (0x53–0x57). */
internal object Protocol447Ev {

    val commands: List<IncomingCommand> = listOf(
        command(0x53, "EV charging schedule", "Charge mode, start/end time, weekdays. Only used by EV models.") {
            schedule()
        },
        command(0x54, "EV info", "Charge level etc. Only used by EV models.") { evInfo() },
        command(0x55, "Hybrid info", "Includes the energy flow state (electric/hybrid/engine drive, charging).") {
            hybridInfo()
        },
        command(0x56, "EV/hybrid info 2", "Five 16-bit values and two bytes; meaning unknown.") {
            block(listOf(2, 2, 2, 2, 2, 1, 1), firstCode = 225)
        },
        command(0x57, "EV/hybrid info 3", "Seven bytes and two 16-bit values; meaning unknown.") {
            block(listOf(1, 1, 1, 1, 1, 1, 1, 2, 2), firstCode = 232)
        },
    )

    private fun clock(v: Int) = "%02d:%02d".format(v and 31, ((v shr 5) and 7) * 10)

    private fun FrameBuilder.schedule() {
        byte(0)?.let {
            field("Charge mode", when (it) { 2 -> "start time, charge to 100%"; 3 -> "start–end time"; else -> "off" } + " ($it)")
        }
        byte(1)?.let { field("Start time", clock(it)) }
        byte(2)?.let { field("End time", clock(it)) }
        byte(3)?.let { field("Weekdays (bits 5..0, 6)", bits(it)) }
        for (i in 4..9) byte(i)?.let { field("d$i (code ${123 + i})", "$it", certain = false) }
        byte(10)?.let { field("d10 bits (codes 133–138)", bits(it), certain = false) }
        byte(11)?.let { field("d11 (code 139)", "$it", certain = false) }
    }

    private fun FrameBuilder.evInfo() {
        byte(0)?.let { field("Charge level (1–8)", "$it") }
        word(1)?.let { field("d1–d2 (code 141)", "$it", certain = false) }
        word(3)?.let { field("d3–d4 (code 142)", "$it", certain = false) }
        byte(5)?.let { field("d5 (code 143)", "$it", certain = false) }
        byte(6)?.let { field("d6 (code 144)", "$it", certain = false) }
        if (has(9)) {
            val v = (byte(7)!! shl 16) or (byte(8)!! shl 8) or byte(9)!!
            field("d7–d9 (code 145)", "$v", certain = false)
        }
        word(10)?.let { field("d10–d11 (code 146)", "$it", certain = false) }
    }

    private val energyFlow = mapOf(
        0 to "preparing hybrid mode", 1 to "standby", 2 to "electric drive", 3 to "hybrid drive",
        4 to "engine drive", 5 to "charging", 6 to "charging", 7 to "engine braking", 8 to "charging",
        9 to "charging", 10 to "charging", 11 to "charging",
    )

    private fun FrameBuilder.hybridInfo() {
        word(0)?.let { field("d0–d1 (code 147)", "$it", certain = false) }
        word(2)?.let { field("d2–d3 (code 148)", "$it", certain = false) }
        word(4)?.let { field("d4–d5 (code 149)", "$it", certain = false) }
        byte(6)?.let { field("d6 (code 150)", "$it", certain = false) }
        word(7)?.let { field("d7–d8 (code 151)", "$it", certain = false) }
        word(9)?.let { field("d9–d10 (code 152)", "$it", certain = false) }
        byte(11)?.let {
            field("Battery level (0–8)", "${it shr 4}", certain = false)
            val flow = it and 15
            field("Energy flow", "${energyFlow[flow] ?: "unknown"} ($flow)")
        }
    }

    /** Fields of 1 or 2 bytes (big endian), shown with the ms update code they end up in. */
    private fun FrameBuilder.block(sizes: List<Int>, firstCode: Int) {
        var pos = 0
        sizes.forEachIndexed { n, size ->
            val v = if (size == 2) word(pos) else byte(pos)
            if (v != null) {
                val range = if (size == 2) "d$pos–d${pos + 1}" else "d$pos"
                field("$range (code ${firstCode + n})", "$v", certain = false)
            }
            pos += size
        }
    }
}
