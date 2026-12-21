package de.marcely.fytplusplus.privacy.gnss

import kotlin.math.abs

/** What is served to the GNSS daemon: RTCM 3 ephemeris frames, and how many per system. */
class AssistanceData(
    val payload: ByteArray,
    /** Satellites per system letter (G, C, R, E, J). */
    val satellites: Map<Char, Int>,
    /** The epoch of the oldest record used, Unix millis (UTC); 0 if empty. */
    val oldestEpochMillis: Long
) {
    val satelliteCount: Int get() = satellites.values.sum()
    val isEmpty: Boolean get() = payload.isEmpty()
}

/**
 * Picks, for every satellite, the broadcast ephemeris closest to now and encodes it.
 *
 * Records further from now than a system's validity are dropped: better no help than wrong help.
 */
object AssistanceBuilder {
    /**
     * The daemon reads at most 16384 bytes including the HTTP header; this leaves room for it.
     * The provider's own replies are about 8 KB.
     */
    const val MAX_PAYLOAD_BYTES = 16_000

    /** GPS-UTC leap seconds; Galileo and QZSS use GPS time. Changes only if a leap second is added. */
    private const val GPS_LEAP_SECONDS = 18L

    /** BeiDou time is 14 s behind GPS time. */
    private const val BDT_LEAP_SECONDS = GPS_LEAP_SECONDS - 14L

    /** Same order as the firmware's provider. */
    private val SYSTEM_ORDER = listOf('G', 'C', 'R', 'E', 'J')

    /** How far an ephemeris' epoch may be from now and still be sent, seconds. */
    private fun maxDistanceSeconds(system: Char): Long = when (system) {
        'G', 'J', 'E' -> 4 * 3600L
        'C' -> 3 * 3600L
        'R' -> 2 * 3600L
        else -> 0L
    }

    private fun timeScaleOffset(system: Char): Long = when (system) {
        'G', 'J', 'E' -> GPS_LEAP_SECONDS
        'C' -> BDT_LEAP_SECONDS
        else -> 0L
    }

    fun build(records: List<NavRecord>, nowUtcMillis: Long, maxBytes: Int = MAX_PAYLOAD_BYTES): AssistanceData {
        val nowUtc = Math.floorDiv(nowUtcMillis, 1000L)
        val best = HashMap<String, Pair<NavRecord, Long>>()
        for (record in records) {
            if (record.system !in SYSTEM_ORDER) continue
            if (record.system == 'E' && !RtcmEphemeris.isGalileoInav(record)) continue
            val distance = abs(record.epochSeconds - timeScaleOffset(record.system) - nowUtc)
            if (distance > maxDistanceSeconds(record.system)) continue
            val current = best[record.id]
            // Ties (the same upload seen by several stations): the later epoch wins.
            if (current == null || distance < current.second ||
                (distance == current.second && record.epochSeconds > current.first.epochSeconds)
            ) {
                best[record.id] = record to distance
            }
        }

        val out = java.io.ByteArrayOutputStream()
        val counts = LinkedHashMap<Char, Int>()
        var oldest = Long.MAX_VALUE
        for (system in SYSTEM_ORDER) {
            val chosen = best.values.map { it.first }.filter { it.system == system }.sortedBy { it.prn }
            for (record in chosen) {
                val frame = RtcmEphemeris.encode(record) ?: continue
                if (out.size() + frame.size > maxBytes) continue
                out.write(frame)
                counts[system] = (counts[system] ?: 0) + 1
                oldest = minOf(oldest, (record.epochSeconds - timeScaleOffset(system)) * 1000L)
            }
        }
        return AssistanceData(out.toByteArray(), counts, if (oldest == Long.MAX_VALUE) 0L else oldest)
    }
}
