package de.marcely.fytplusplus.canbus.raise

/**
 * Protocol 447, e.g. canbus ID 786879 "RZC3 XianDai Qiya Sonata9 E" (56 Hyundai/Kia cars).
 * Parser: com.syu.ms `k0.hl`; meaning of the values: com.syu.canbus `Callback_0447_OD_RZC3_19Tusheng`,
 * `Air_0447_RZC_XianDai_All`, `RZC_XiandaiE_InfoAct`.
 */
object Protocol447 : RaiseProtocol {
    override val number = 447
    override val description = "Raise Hyundai/Kia protocol 447 (Sonata 9 E and others)"

    /** k0.hl table for all cars of protocol 447 except sub-type 15. */
    override val keyMap = mapOf(
        16 to 12, 17 to 2, 18 to 4, 19 to 3, 20 to 7, 21 to 8, 22 to 18, 23 to 26, 24 to 0, 25 to 7,
        26 to 8, 27 to 21, 28 to 54, 29 to 18, 30 to 38, 31 to 3, 32 to 4, 33 to 1, 34 to 16, 35 to 64,
        36 to 55, 37 to 29, 38 to 19, 39 to 20, 40 to 38, 41 to 5, 42 to 74, 43 to 75, 44 to 55, 45 to 9,
        46 to 6, 47 to 34, 48 to 13, 49 to 1, 50 to 58, 51 to 18, 52 to 35, 53 to 15, 54 to 53,
        132 to 7, 133 to 8,
    )

    override val settings: List<SettingInfo> = Protocol447Settings.all

    override val commands: List<IncomingCommand> = listOf(
        CommonCommands.outsideTemperature,
        CommonCommands.steeringKey(
            keyMap,
            "d0 = Raise key code (0 = released), d1 = repeat/knob steps. Mapped to FYT key codes.",
        ),
        command(
            0x03, "Climate (A/C) state",
            "Temperatures left/right/rear, fan speed, A/C, auto, sync, defrost, air direction, rear climate.",
        ) { climate() },
        CommonCommands.radar,
        CommonCommands.doors,
        CommonCommands.statusValue80,
        CommonCommands.cameraRequest,
        command(0x41, "Camera settings", "Trajectory lines, radar overlay, front/rear camera view modes.") {
            cameraSettings()
        },
        CommonCommands.cameraOnOff,
        CommonCommands.settingState(settings),
        *Protocol447Ev.commands.toTypedArray(),
        command(0x60, "Status value (code 195)", "1 byte; meaning unknown.") {
            byte(0)?.let { field("Value (code 195)", "${it + 1} (raw $it)", certain = false) }
        },
        command(
            0x7D, "Vehicle data",
            "Sub 0x01 turn signals, 0x03 speed, 0x08 steering angle, 0x0A unknown 16-bit value.",
        ) { vehicleData() },
        CommonCommands.version,
    )

    private fun FrameBuilder.climate() {
        byte(0)?.let { field("Temperature left", temperature(it and 0x7F, 127)) }
        byte(1)?.let { field("Temperature right", temperature(it and 0x7F, 127)) }
        byte(2)?.let { field("Fan speed", "$it") }
        byte(3)?.let { climateFlags(it) }
        byte(4)?.let {
            field("Rear temperature", if (it == 0) "LO (0)" else if (it == 255) "none (255)" else temperature(it, -1))
        }
        byte(5)?.let { field("Rear level (code 44)", "$it", certain = false) }
        byte(6)?.let { s ->
            field("Air to windshield", onOff(s, 0))
            field("Rear auto", onOff(s, 3))
            field(
                "Rear air direction",
                when ((s shr 4) and 3) { 1 -> "body"; 2 -> "body + feet"; 3 -> "feet"; else -> "none" },
            )
            field("Rear climate lock", onOff(s, 6))
            field("Air purification/ionizer (code 76)", onOff(s, 7), certain = false)
            if (s and 0b110 != 0) field("d6 bits 2–1 (unknown)", "${(s shr 1) and 3}", certain = false)
        }
    }

    private fun FrameBuilder.cameraSettings() {
        byte(0)?.let { s ->
            field("Trajectory lines", onOff(s, 7))
            field("Radar overlay", onOff(s, 6))
            field("Bit 4 (code 220)", "${bit(s, 4)}", certain = false)
            field("Bits 3–0 (code 221)", "${s and 15}", certain = false)
        }
        byte(1)?.let { field("Front camera view mode", "${it and 15}") }
        byte(2)?.let { field("Rear camera view mode", "${it and 15}") }
    }
}
