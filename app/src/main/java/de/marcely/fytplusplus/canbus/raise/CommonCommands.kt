package de.marcely.fytplusplus.canbus.raise

import java.util.Locale

/** Commands that read the same in every Raise Hyundai/Kia protocol decoded so far. */
internal object CommonCommands {

    val outsideTemperature = command(
        0x01, "Outside temperature",
        "1 byte: bit7 = minus, bits 0–6 = °C. 2 bytes: d0 as before, or 0xFF and d1 = °F.",
    ) { outsideTemperature() }

    fun steeringKey(keyMap: Map<Int, Int>, description: String) =
        command(0x02, "Steering wheel key", description) { steeringKey(keyMap) }

    val radar = command(
        0x04, "Parking sensors",
        "2 bytes, 4 zones each: bits 7–6, 5–2 (both middle sensors), 1–0. Which byte is front/rear is not confirmed.",
    ) { radar() }

    val doors = command(0x05, "Doors", "Bit 0 front left, 1 front right, 2 rear left, 3 rear right, 4 trunk, 5 hood.") {
        doors()
    }

    val statusValue80 = command(0x06, "Status value (code 80)", "1 byte; ms stores it as update code 80. Meaning unknown.") {
        byte(0)?.let { field("Value (code 80)", "$it", certain = false) }
    }

    val cameraRequest = command(0x40, "Camera request", "d0 ≠ 0 shows the reverse camera; 1/2 select a camera view.") {
        val v = byte(0) ?: return@command
        field("Camera", if (v == 0) "off" else "on, mode $v (1 and 2 switch the camera view)")
    }

    val cameraOnOff = command(0x42, "Camera on/off", "d0 ≠ 0 shows the camera.") {
        byte(0)?.let { field("Camera", if (it != 0) "show ($it)" else "hide (0)") }
    }

    fun settingState(settings: List<SettingInfo>) =
        command(0x52, "Car setting state", "d0 = setting id, d1 = value (see settings list).") { setting(settings) }

    val version = command(0x7F, "Canbox version", "ASCII text.") {
        val text = buildString { for (i in 0 until size) append(byte(i)!!.toChar()) }
        field("Version", text.trim())
    }
}

// ---- Decoders shared by several protocols ----

internal fun FrameBuilder.outsideTemperature() {
    val d0 = byte(0) ?: return
    if (length >= 6 && d0 == 0xFF) {
        val d1 = byte(1) ?: return
        field("Outside temperature", if (d1 == 0xFF) "not available" else "$d1 °F")
    } else {
        val celsius = if (d0 and 0x80 != 0) -(d0 and 0x7F) else d0 and 0x7F
        field("Outside temperature", "$celsius °C")
        if (length >= 6) byte(1)?.let { field("d1 (unused when d0 ≠ 0xFF)", hex(it)) }
    }
}

internal fun FrameBuilder.steeringKey(keyMap: Map<Int, Int>) {
    val key = byte(0) ?: return
    if (key == 0) {
        field("Key", "released")
    } else {
        val fyt = keyMap[key]
        field(
            "Key",
            if (fyt != null) "${FytKeys.name(fyt)} (Raise $key → FYT $fyt)" else "Raise key $key (not mapped)",
            certain = fyt != null && fyt in FytKeys.names,
        )
    }
    if (length >= 6) {
        val count = byte(1) ?: return
        val knob = when (key) {
            25, 26 -> "volume knob"
            38, 39 -> "tuning knob"
            else -> null
        }
        field(if (knob != null) "Steps ($knob)" else "Second byte (repeat/state)", "$count")
    }
}

/** A climate temperature byte. */
internal fun temperature(v: Int, unknownMarker: Int): String = when (v) {
    unknownMarker -> "off/none ($v)"
    30, 40 -> "HI ($v)"
    39 -> "LO ($v)"
    in 50..100 -> "$v °F"
    else -> "${17 + v / 2.0} °C ($v)"
}

/** Climate byte d3, the same in every protocol. */
internal fun FrameBuilder.climateFlags(s: Int) {
    field("A/C", onOff(s, 0))
    field("Sync/dual", onOff(s, 1))
    field("Auto", onOff(s, 2))
    field("Air to body", onOff(s, 3))
    field("Air to feet", onOff(s, 4))
    field("Rear window heating", onOff(s, 5))
    field("Front defrost", onOff(s, 6))
    field("Recirculation bit (stock UI lights the icon when 0)", "${bit(s, 7)}")
}

internal fun FrameBuilder.radar() {
    for (i in 0..1) {
        val v = byte(i) ?: return
        field(
            "Sensor group ${i + 1} (d$i)",
            "outer ${(v shr 6) and 3}, middle ${(v shr 2) and 15}, other outer ${v and 3}",
            certain = false,
        )
    }
}

internal fun FrameBuilder.doors() {
    val s = byte(0) ?: return
    val names = listOf("Front left", "Front right", "Rear left", "Rear right", "Trunk", "Hood")
    names.forEachIndexed { i, n -> field(n, openClosed(s, i)) }
    if (s and 0xC0 != 0) field("Bits 7–6 (unknown)", "${s shr 6}", certain = false)
}

internal fun FrameBuilder.setting(settings: List<SettingInfo>) {
    val id = byte(0) ?: return
    val info = settings.firstOrNull { it.id == id }
    if (info == null) {
        field("Setting", "unknown id ${hex(id)}", certain = false)
        byte(1)?.let { field("Value", "$it", certain = false) }
        return
    }
    field("Setting", "${info.name} (${hex(id)})", info.certain)
    val value = if (id == 0x37 || id == 0x38) {
        // 16-bit settings: [id, hi, lo]
        word(1) ?: return
    } else {
        byte(1) ?: return
    }
    field("Value", info.format(value), info.certain)
}

/**
 * Command 0x7D: d0 = sub command. [extraSub] decodes the subs only one protocol has; it returns false
 * for any sub it does not handle.
 */
internal fun FrameBuilder.vehicleData(extraSub: FrameBuilder.(sub: Int) -> Boolean = { false }) {
    val sub = byte(0) ?: return
    if (extraSub(sub)) return
    when (sub) {
        0x01 -> byte(1)?.let {
            field("Sub", "0x01 turn signals")
            field("Turn signal (bit 3)", onOff(it, 3))
            field("Turn signal (bit 4)", onOff(it, 4))
        }
        0x03 -> le(1)?.let {
            field("Sub", "0x03")
            field("Speed", "%.2f km/h (raw %d)".format(Locale.US, it / 100.0, it))
        }
        0x08 -> le(1)?.let {
            field("Sub", "0x08 steering angle")
            field("Steering angle (raw, signed)", "${it.toShort()}")
        }
        0x0A -> le(1)?.let {
            field("Sub", "0x0A")
            field("Value (code 1032)", "$it", certain = false)
        }
        else -> field("Sub", "unknown ${hex(sub)}", certain = false)
    }
}
