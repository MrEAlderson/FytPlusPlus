package de.marcely.fytplusplus.canbus.raise

/**
 * Protocol 362, e.g. canbus ID 2163050 "RZC3 Qiya 18Tucson Import" (34 Hyundai/Kia cars).
 * Parser: com.syu.ms `k0.gc`; settings: com.syu.canbus `RZCXiandaiRohensCarSet`.
 */
object Protocol362 : RaiseProtocol {
    override val number = 362
    override val description = "Raise Hyundai/Kia protocol 362 (Tucson, Sportage, Sorento and others)"

    /** k0.gc table. */
    override val keyMap = mapOf(
        16 to 12, 17 to 2, 18 to 3, 19 to 4, 20 to 7, 21 to 8, 22 to 18, 23 to 26, 24 to 0, 25 to 7,
        26 to 8, 27 to 21, 28 to 24, 29 to 54, 30 to 38, 31 to 3, 32 to 4, 33 to 1, 34 to 16, 35 to 64,
        36 to 4, 37 to 29, 38 to 19, 39 to 20, 40 to 13, 41 to 5, 42 to 74, 43 to 75, 44 to 55, 45 to 3,
        46 to 18, 47 to 34, 48 to 13, 49 to 1, 50 to 58, 51 to 18, 52 to 55, 53 to 18, 54 to 53, 55 to 22,
        56 to 66, 57 to 65, 58 to 78, 59 to 64, 60 to 16, 132 to 7, 133 to 8,
    )

    private val onOffDefault = options(mapOf(0 to "default", 1 to "off", 2 to "on"))

    override val settings: List<SettingInfo> = listOf(
        SettingInfo(0x01, "Blind spots (code 103)", plainNumber, certain = false),
        SettingInfo(0x10, "Door auto lock", options(mapOf(0 to "default", 1 to "off", 2 to "vehicle speed", 3 to "shift gears"))),
        SettingInfo(
            0x11, "Automatically unlock",
            options(mapOf(0 to "default", 1 to "off", 2 to "remove the key", 3 to "shift gears", 4 to "driver door open")),
        ),
        SettingInfo(0x12, "Key activation alarm", onOffDefault),
        SettingInfo(0x13, "Seat comfort assist", onOffDefault),
        SettingInfo(0x14, "Steering wheel comfort assist", onOffDefault),
    )

    override val commands: List<IncomingCommand> = listOf(
        CommonCommands.outsideTemperature,
        CommonCommands.steeringKey(
            keyMap,
            "d0 = Raise key code (0 = released), d1 = pressed/knob steps. Mapped to FYT key codes.",
        ),
        command(
            0x03, "Climate (A/C) state",
            "Temperatures left/right, fan speed, A/C, auto, sync, defrost, air direction (d6 bit 0 = windshield).",
        ) { climate() },
        command(
            0x04, "Parking sensors",
            "2 bytes, 3 zones each: bits 7–6 (left), 5–2 (centre, both middle sensors), 1–0 (right). d0 = front, d1 = rear.",
        ) { radar362() },
        CommonCommands.doors,
        CommonCommands.statusValue80,
        command(
            0x07, "Illumination level",
            "1 byte: the cluster's illumination (dimmer) level, 5–20 on a Hyundai with this canbox. " +
                "The head unit ignores it.",
        ) {
            byte(0)?.let { field("Illumination level", "$it") }
        },
        CommonCommands.cameraRequest,
        CommonCommands.cameraOnOff,
        CommonCommands.settingState(settings),
        command(0x60, "Status values (codes 104, 113)", "2 bytes; meaning unknown.") {
            byte(0)?.let { field("Value (code 104)", "${it + 1} (raw $it)", certain = false) }
            byte(1)?.let { field("Value (code 113)", "$it", certain = false) }
        },
        command(
            0x7D, "Vehicle data",
            "Sub 0x01 turn signals, 0x03 speed(?), 0x05 doors, 0x08 steering angle, 0x09 outside temperature(?), 0x0A unknown.",
        ) {
            vehicleData { sub ->
                when (sub) {
                    0x04 -> odometerSub()
                    0x05 -> doorsSub()
                    0x09 -> temperatureSub()
                    else -> return@vehicleData false
                }
                true
            }
        },
        CommonCommands.version,
    )

    /** Like protocol 447 but no rear climate; d6 only carries the windshield bit. */
    private fun FrameBuilder.climate() {
        fun temp(v: Int) = if (v == 0) "LO (0)" else temperature(v, 127)
        byte(0)?.let { field("Temperature left", temp(it and 0x7F)) }
        byte(1)?.let { field("Temperature right", temp(it and 0x7F)) }
        byte(2)?.let { field("Fan speed", "$it") }
        byte(3)?.let { climateFlags(it) }
        byte(6)?.let { s ->
            field("Air to windshield", onOff(s, 0))
            if (s and 0xFE != 0) field("d6 bits 7–1 (unknown)", bits(s and 0xFE), certain = false)
        }
    }

    /** Front d0, rear d1: the rear group reacted when reversing, the front one never did. */
    private fun FrameBuilder.radar362() {
        for ((i, name) in listOf("Front sensors (d0)", "Rear sensors (d1)").withIndex()) {
            val v = byte(i) ?: return
            field(name, "left ${(v shr 6) and 3}, centre ${(v shr 2) and 15}, right ${v and 3}", certain = i == 1)
        }
    }

    /** 5 bytes the box derives from bytes 1–3 of the car's speed frame; the car sends the odometer there, 0 here. */
    private fun FrameBuilder.odometerSub() {
        if (size < 2) return
        field("Sub", "0x04 (probably the odometer)", certain = false)
        field("Value", "${(1 until size).joinToString(" ") { "%02X".format(byte(it)) }}", certain = false)
    }

    private fun FrameBuilder.doorsSub() {
        val s = byte(1) ?: return
        field("Sub", "0x05 doors")
        field("Front left", openClosed(s, 6))
        field("Front right", openClosed(s, 7))
        field("Rear left", openClosed(s, 4))
        field("Rear right", openClosed(s, 5))
        field("Trunk", openClosed(s, 3))
        field("Hood", openClosed(s, 2))
    }

    private fun FrameBuilder.temperatureSub() {
        val v = byte(2) ?: return
        field("Sub", "0x09")
        field("Outside temperature? (d2 − 40)", "${v - 40} °C", certain = false)
    }
}
