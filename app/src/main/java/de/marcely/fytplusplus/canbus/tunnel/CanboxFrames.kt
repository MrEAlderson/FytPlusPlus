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

    /** TBT_Direction codes. Only the U-turn is confirmed. */
    const val TBT_NONE = 0
    const val TBT_U_TURN = 0x24

    /** The arrow view counts the bar down over the last 300 m (assumed; 10 m was recorded as 10 %). */
    fun barLevel(metersToTurn: Int): Int = (metersToTurn.coerceIn(0, 300) + 29) / 30

    /** 0x115 with a route. */
    fun turn(direction: Int, metersToTurn: Int): ByteArray {
        val distance = metersToTurn.coerceIn(0, 0xFFFF)
        return bytes(0x1F, 0, 0, direction, distance shr 8, distance and 0xFF, 0, barLevel(distance) shl 4)
    }

    /** 0x123; the bar in percent, null without a route. */
    fun turnBar(metersToTurn: Int?) =
        bytes(0xFF, 0xFF, 0xFF, 0, 0, 0, 0, if (metersToTurn == null) 0 else barLevel(metersToTurn) * 10)

    /** 0x1E7 with a route. */
    fun destination(metersLeft: Int?, minutesLeft: Int?, direction: Int, metersToTurn: Int?): ByteArray {
        // Unit nibble: 0 m (whole metres), 1 km (with tenths), 15 invalid.
        val (unit, whole, tenth) = when {
            metersLeft == null -> Triple(15, 0xFFFF, 0)
            metersLeft < 1000 -> Triple(0, metersLeft, 0)
            else -> ((metersLeft + 50) / 100).let { Triple(1, it / 10, it % 10) }
        }
        val minutes = minutesLeft?.coerceIn(0, 254 * 60 + 59)
        return bytes(
            (unit shl 4) or tenth,
            minutes?.div(60) ?: 0xFF,
            minutes?.rem(60) ?: 0xFF,
            direction,
            whole shr 8,
            whole and 0xFF,
            metersToTurn?.coerceIn(0, 254) ?: 0xFF,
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
