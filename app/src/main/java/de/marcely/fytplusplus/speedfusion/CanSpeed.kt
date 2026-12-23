package de.marcely.fytplusplus.speedfusion

/**
 * The car's speed from the canbox, and whether the selected canbox reports it.
 *
 * Two sources:
 * - For any canbox: com.syu.ms's own reader for the selected profile publishes it as the canbus module's
 *   update code 1031 (`U_CUR_SPEED`), in whole km/h, only when it changes. Hundreds of profiles do.
 * - Raise (RZC) Hyundai/Kia (protocols [PRECISE_PROTOCOLS]): read from the raw frame instead, which
 *   carries hundredths of km/h.
 */
object CanSpeed {
    /** Protocols (low 16 bits of the canbus ID) whose speed frame FYT++ reads itself. */
    private val PRECISE_PROTOCOLS = setOf(362, 447)

    enum class Support {
        /** The head unit has not told which canbox is set up. */
        UNKNOWN,
        /** GPS showed the car driving, but the canbox reported no speed. */
        UNSUPPORTED,
        /** No speed seen yet; most likely the car is standing. */
        WAITING,
        SUPPORTED,
    }

    fun hasPreciseFrame(canbusId: Int): Boolean = (canbusId and 0xFFFF) in PRECISE_PROTOCOLS

    fun support(canbusId: Int?, speedSeen: Boolean, noSpeedWhileDriving: Boolean): Support = when {
        canbusId == null -> Support.UNKNOWN
        speedSeen -> Support.SUPPORTED
        noSpeedWhileDriving -> Support.UNSUPPORTED
        else -> Support.WAITING
    }

    /** km/h from update code 1031; null for what can't be a speed (some boxes send 255 for "unknown"). */
    fun shared(value: Int): Float? = value.takeIf { it in 0..254 }?.toFloat()

    /**
     * km/h from a Raise frame `[len, 0x7D, 0x03, low, high]` in hundredths of km/h, as com.syu.ms reads it;
     * null for any other frame, and for 255 km/h: what the canbox sends when the ignition goes off.
     */
    fun parse(frame: IntArray): Float? {
        if (frame.size < 5 || frame[1] != 0x7D || frame[2] != 0x03) return null
        val kmh = (frame[3] or (frame[4] shl 8)) / 100f
        return kmh.takeIf { it < 255f }
    }
}
