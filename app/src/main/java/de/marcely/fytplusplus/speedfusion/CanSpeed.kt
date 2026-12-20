package de.marcely.fytplusplus.speedfusion

/** The speed a Raise (RZC) Hyundai/Kia canbox reports, and whether the selected one can. */
object CanSpeed {
    /** Protocols (low 16 bits of the canbus ID) whose speed frame is known. */
    private val PROTOCOLS = setOf(362, 447)

    enum class Support {
        /** The head unit has not told which canbox is set up. */
        UNKNOWN,
        /** The selected canbox profile has no known speed frame. */
        UNSUPPORTED,
        /** The profile has one, but none has arrived. */
        WAITING,
        SUPPORTED,
    }

    fun isProfileSupported(canbusId: Int): Boolean = (canbusId and 0xFFFF) in PROTOCOLS

    fun support(canbusId: Int?, speedSeen: Boolean): Support = when {
        canbusId == null -> Support.UNKNOWN
        !isProfileSupported(canbusId) -> Support.UNSUPPORTED
        speedSeen -> Support.SUPPORTED
        else -> Support.WAITING
    }

    /**
     * km/h from a frame `[len, 0x7D, 0x03, low, high]` in hundredths of km/h, as com.syu.ms reads it;
     * null for any other frame, and for 255 km/h: what the canbox sends when the ignition goes off.
     */
    fun parse(frame: IntArray): Float? {
        if (frame.size < 5 || frame[1] != 0x7D || frame[2] != 0x03) return null
        val kmh = (frame[3] or (frame[4] shl 8)) / 100f
        return kmh.takeIf { it < 255f }
    }
}
