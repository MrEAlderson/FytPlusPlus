package de.marcely.fytplusplus.privacy.gnss

import kotlin.math.abs
import kotlin.math.round

/**
 * Turns RINEX broadcast ephemerides into RTCM 3 ephemeris messages, the format the unit's GNSS
 * assistance daemon expects from its download.
 *
 * The message choice and layouts follow what the firmware's own provider (Rx Networks) sends:
 * 1019 GPS, 1020 GLONASS, 1046 Galileo I/NAV, 1044 QZSS, and BeiDou as message 63 (the RTCM draft
 * number; same layout as 1042). Encoding a RINEX record of the same upload reproduces that
 * provider's frames byte for byte.
 */
object RtcmEphemeris {
    /** The GPS semicircle constant the ICDs and RTCM define angles with (not kotlin.math.PI). */
    private const val SC = 3.1415926535898

    const val GPS = 1019
    const val GLONASS = 1020
    const val GALILEO = 1046
    const val QZSS = 1044

    /** BeiDou: the draft message number the firmware's provider uses; the layout is that of 1042. */
    const val BEIDOU = 63

    private val GPS_EPOCH = civilSeconds(1980, 1, 6)
    private val BDT_EPOCH = civilSeconds(2006, 1, 1)
    private val GLONASS_DAY0 = civilDays(1996, 1, 1)
    private const val WEEK = 604_800L
    private const val MOSCOW_OFFSET = 10_800L

    /** GPS/QZSS/BeiDou user range accuracy table (RTKLIB's), metres per index. */
    private val URA = doubleArrayOf(2.4, 3.4, 4.85, 6.85, 9.65, 13.65, 24.0, 48.0, 96.0, 192.0, 384.0, 768.0, 1536.0, 3072.0, 6144.0)

    /** The complete frame for [record], or null if its system isn't supported or a value doesn't fit. */
    fun encode(record: NavRecord): ByteArray? = try {
        val payload = when (record.system) {
            'G' -> gps(record)
            'J' -> qzss(record)
            'E' -> galileo(record)
            'C' -> beidou(record)
            'R' -> glonass(record)
            else -> null
        }
        payload?.let { frame(it) }
    } catch (_: IllegalArgumentException) {
        null
    }

    /** True for Galileo I/NAV records (E1-B or E5b); message 1046 carries I/NAV only. */
    fun isGalileoInav(record: NavRecord): Boolean = (record[20].toLong() and 0x5L) != 0L

    private fun gps(r: NavRecord): ByteArray {
        val toc = secondsOfWeek(r.epochSeconds - GPS_EPOCH)
        return BitWriter().apply {
            u(12, GPS.toLong())
            u(6, r.prn.toLong())
            u(10, r[21].toLong() % 1024)
            u(4, uraIndex(r[23]).toLong())
            u(2, r[20].toLong())
            s(14, scaled(r[19], p2(-43) * SC))
            u(8, r[3].toLong())
            u(16, scaledU(toc.toDouble(), 16.0))
            s(8, scaled(r[2], p2(-55)))
            s(16, scaled(r[1], p2(-43)))
            s(22, scaled(r[0], p2(-31)))
            u(10, r[26].toLong())
            s(16, scaled(r[4], p2(-5)))
            s(16, scaled(r[5], p2(-43) * SC))
            s(32, scaled(r[6], p2(-31) * SC))
            s(16, scaled(r[7], p2(-29)))
            u(32, scaledU(r[8], p2(-33)))
            s(16, scaled(r[9], p2(-29)))
            u(32, scaledU(r[10], p2(-19)))
            u(16, scaledU(r[11], 16.0))
            s(16, scaled(r[12], p2(-29)))
            s(32, scaled(r[13], p2(-31) * SC))
            s(16, scaled(r[14], p2(-29)))
            s(32, scaled(r[15], p2(-31) * SC))
            s(16, scaled(r[16], p2(-5)))
            s(32, scaled(r[17], p2(-31) * SC))
            s(24, scaled(r[18], p2(-43) * SC))
            s(8, scaled(r[25], p2(-31)))
            u(6, r[24].toLong())
            u(1, r[22].toLong())
            u(1, if (r[28] > 4.0) 1 else 0)
        }.bytes()
    }

    private fun qzss(r: NavRecord): ByteArray {
        val toc = secondsOfWeek(r.epochSeconds - GPS_EPOCH)
        return BitWriter().apply {
            u(12, QZSS.toLong())
            u(4, r.prn.toLong())
            u(16, scaledU(toc.toDouble(), 16.0))
            s(8, scaled(r[2], p2(-55)))
            s(16, scaled(r[1], p2(-43)))
            s(22, scaled(r[0], p2(-31)))
            u(8, r[3].toLong())
            s(16, scaled(r[4], p2(-5)))
            s(16, scaled(r[5], p2(-43) * SC))
            s(32, scaled(r[6], p2(-31) * SC))
            s(16, scaled(r[7], p2(-29)))
            u(32, scaledU(r[8], p2(-33)))
            s(16, scaled(r[9], p2(-29)))
            u(32, scaledU(r[10], p2(-19)))
            u(16, scaledU(r[11], 16.0))
            s(16, scaled(r[12], p2(-29)))
            s(32, scaled(r[13], p2(-31) * SC))
            s(16, scaled(r[14], p2(-29)))
            s(32, scaled(r[15], p2(-31) * SC))
            s(16, scaled(r[16], p2(-5)))
            s(32, scaled(r[17], p2(-31) * SC))
            s(24, scaled(r[18], p2(-43) * SC))
            s(14, scaled(r[19], p2(-43) * SC))
            u(2, r[20].toLong())
            u(10, r[21].toLong() % 1024)
            u(4, uraIndex(r[23]).toLong())
            u(6, r[24].toLong())
            s(8, scaled(r[25], p2(-31)))
            u(10, r[26].toLong())
            u(1, if (r[28] > 2.0) 1 else 0)
        }.bytes()
    }

    private fun galileo(r: NavRecord): ByteArray? {
        if (!isGalileoInav(r)) return null
        val toc = secondsOfWeek(r.epochSeconds - GPS_EPOCH)
        val health = r[24].toLong()
        return BitWriter().apply {
            u(12, GALILEO.toLong())
            u(6, r.prn.toLong())
            // RINEX numbers Galileo weeks like GPS weeks; the message carries the GST week.
            u(12, Math.floorMod(r[21].toLong() - 1024, 4096L))
            u(10, r[3].toLong())
            u(8, sisaIndex(r[23]).toLong())
            s(14, scaled(r[19], p2(-43) * SC))
            u(14, scaledU(toc.toDouble(), 60.0))
            s(6, scaled(r[2], p2(-59)))
            s(21, scaled(r[1], p2(-46)))
            s(31, scaled(r[0], p2(-34)))
            s(16, scaled(r[4], p2(-5)))
            s(16, scaled(r[5], p2(-43) * SC))
            s(32, scaled(r[6], p2(-31) * SC))
            s(16, scaled(r[7], p2(-29)))
            u(32, scaledU(r[8], p2(-33)))
            s(16, scaled(r[9], p2(-29)))
            u(32, scaledU(r[10], p2(-19)))
            u(14, scaledU(r[11], 60.0))
            s(16, scaled(r[12], p2(-29)))
            s(32, scaled(r[13], p2(-31) * SC))
            s(16, scaled(r[14], p2(-29)))
            s(32, scaled(r[15], p2(-31) * SC))
            s(16, scaled(r[16], p2(-5)))
            s(32, scaled(r[17], p2(-31) * SC))
            s(24, scaled(r[18], p2(-43) * SC))
            s(10, scaled(r[25], p2(-32)))
            s(10, scaled(r[26], p2(-32)))
            // RINEX health bits: 0 E1-B DVS, 1-2 E1-B HS, 6 E5b DVS, 7-8 E5b HS.
            u(2, (health shr 7) and 3)
            u(1, (health shr 6) and 1)
            u(2, (health shr 1) and 3)
            u(1, health and 1)
            u(2, 0)
        }.bytes()
    }

    private fun beidou(r: NavRecord): ByteArray {
        val toc = secondsOfWeek(r.epochSeconds - BDT_EPOCH)
        return BitWriter().apply {
            u(12, BEIDOU.toLong())
            u(6, r.prn.toLong())
            u(13, r[21].toLong() % 8192)
            u(4, uraIndex(r[23]).toLong())
            s(14, scaled(r[19], p2(-43) * SC))
            u(5, r[3].toLong() % 32)
            u(17, scaledU(toc.toDouble(), 8.0))
            s(11, scaled(r[2], p2(-66)))
            s(22, scaled(r[1], p2(-50)))
            s(24, scaled(r[0], p2(-33)))
            u(5, r[28].toLong() % 32)
            s(18, scaled(r[4], p2(-6)))
            s(16, scaled(r[5], p2(-43) * SC))
            s(32, scaled(r[6], p2(-31) * SC))
            s(18, scaled(r[7], p2(-31)))
            u(32, scaledU(r[8], p2(-33)))
            s(18, scaled(r[9], p2(-31)))
            u(32, scaledU(r[10], p2(-19)))
            u(17, scaledU(r[11], 8.0))
            s(18, scaled(r[12], p2(-31)))
            s(32, scaled(r[13], p2(-31) * SC))
            s(18, scaled(r[14], p2(-31)))
            s(32, scaled(r[15], p2(-31) * SC))
            s(18, scaled(r[16], p2(-6)))
            s(32, scaled(r[17], p2(-31) * SC))
            s(24, scaled(r[18], p2(-43) * SC))
            s(10, scaled(r[25], 1e-10))
            s(10, scaled(r[26], 1e-10))
            u(1, r[24].toLong() and 1)
        }.bytes()
    }

    /**
     * GLONASS (RINEX 3 table A10: -TauN, GammaN, tk, then X/Y/Z with velocity, acceleration and
     * health/frequency/age, plus in 3.05 status flags, L1/L2 delay and URAI). Fields RINEX doesn't
     * carry are sent as "not given".
     */
    private fun glonass(r: NavRecord): ByteArray {
        val epochUtc = r.epochSeconds
        val todMoscow = Math.floorMod(epochUtc + MOSCOW_OFFSET, 86_400L)
        val tk = Math.floorMod(r[2].toLong() + MOSCOW_OFFSET, 86_400L)
        val dayMoscow = Math.floorDiv(epochUtc + MOSCOW_OFFSET, 86_400L) - GLONASS_DAY0
        val urai = r[17].toLong()
        return BitWriter().apply {
            u(12, GLONASS.toLong())
            u(6, r.prn.toLong())
            u(5, r[10].toLong() + 7)
            u(1, 0) // almanac health not given
            u(1, 0)
            u(2, 0) // P1
            u(5, tk / 3600)
            u(6, (tk % 3600) / 60)
            u(1, (tk % 60) / 30)
            u(1, if (r[6] != 0.0) 1 else 0) // Bn (MSB): unhealthy
            u(1, 0) // P2
            u(7, todMoscow / 900)
            sm(24, scaled(r[4], p2(-20)))
            sm(27, scaled(r[3], p2(-11)))
            sm(5, scaled(r[5], p2(-30)))
            sm(24, scaled(r[8], p2(-20)))
            sm(27, scaled(r[7], p2(-11)))
            sm(5, scaled(r[9], p2(-30)))
            sm(24, scaled(r[12], p2(-20)))
            sm(27, scaled(r[11], p2(-11)))
            sm(5, scaled(r[13], p2(-30)))
            u(1, 0) // P3
            sm(11, scaled(r[1], p2(-40)))
            u(2, 0) // P
            u(1, 0) // ln (3rd string)
            sm(22, scaled(-r[0], p2(-30)))
            sm(5, scaled(r[16].coerceIn(-1.4e-8, 1.4e-8), p2(-30)))
            u(5, r[14].toLong().coerceIn(0, 31))
            u(1, 0) // P4
            u(4, if (urai in 0L..15L) urai else 15L)
            u(11, if (dayMoscow >= 0) dayMoscow % 1461 + 1 else 0) // NT
            u(2, 1) // GLONASS-M
            u(1, 0) // no additional data (NA, tauC, N4, tauGPS)
            u(11, 0)
            sm(32, 0)
            u(5, 0)
            sm(22, 0)
            u(1, 0)
            u(7, 0)
        }.bytes()
    }

    /** Wraps [payload] in the RTCM 3 transport frame (preamble, length, CRC-24Q). */
    fun frame(payload: ByteArray): ByteArray {
        require(payload.size < 1024)
        val out = ByteArray(payload.size + 6)
        out[0] = 0xD3.toByte()
        out[1] = (payload.size shr 8).toByte()
        out[2] = payload.size.toByte()
        payload.copyInto(out, 3)
        val crc = crc24q(out, 0, payload.size + 3)
        out[out.size - 3] = (crc shr 16).toByte()
        out[out.size - 2] = (crc shr 8).toByte()
        out[out.size - 1] = crc.toByte()
        return out
    }

    fun crc24q(data: ByteArray, offset: Int = 0, length: Int = data.size): Int {
        var crc = 0
        for (i in offset until offset + length) {
            crc = crc xor ((data[i].toInt() and 0xFF) shl 16)
            repeat(8) {
                crc = crc shl 1
                if (crc and 0x1000000 != 0) crc = crc xor 0x1864CFB
            }
        }
        return crc and 0xFFFFFF
    }

    private fun secondsOfWeek(sinceEpoch: Long): Long = Math.floorMod(sinceEpoch, WEEK)

    private fun uraIndex(metres: Double): Int {
        for (i in URA.indices) if (metres <= URA[i]) return i
        return 15
    }

    /** Galileo signal-in-space accuracy index (OS SIS ICD 5.1.12); 255 = no accuracy prediction. */
    internal fun sisaIndex(metres: Double): Int = when {
        metres < 0.0 || metres > 6.0 -> 255
        metres <= 0.49 -> round(metres / 0.01).toInt()
        metres <= 0.98 -> round((metres - 0.5) / 0.02).toInt() + 50
        metres <= 1.96 -> round((metres - 1.0) / 0.04).toInt() + 75
        else -> round((metres - 2.0) / 0.16).toInt() + 100
    }

    private fun scaled(value: Double, lsb: Double): Long = round(value / lsb).toLong()

    private fun scaledU(value: Double, lsb: Double): Long = round(value / lsb).toLong()

    private fun p2(exponent: Int): Double = Math.scalb(1.0, exponent)

    /** MSB-first bit packing; every write checks that the value fits its field. */
    private class BitWriter {
        private val bytes = ByteArray(128)
        private var bit = 0

        fun u(width: Int, value: Long) {
            require(value >= 0 && (width == 64 || value < (1L shl width))) { "value $value doesn't fit $width bits" }
            put(width, value)
        }

        fun u(width: Int, value: Int) = u(width, value.toLong())

        fun s(width: Int, value: Long) {
            require(value >= -(1L shl (width - 1)) && value < (1L shl (width - 1))) { "value $value doesn't fit $width bits" }
            put(width, value and ((1L shl width) - 1))
        }

        /** Sign-magnitude, as GLONASS fields are. */
        fun sm(width: Int, value: Long) {
            val magnitude = abs(value)
            require(magnitude < (1L shl (width - 1))) { "value $value doesn't fit $width bits" }
            put(1, if (value < 0) 1 else 0)
            put(width - 1, magnitude)
        }

        fun sm(width: Int, value: Int) = sm(width, value.toLong())

        private fun put(width: Int, value: Long) {
            for (i in width - 1 downTo 0) {
                if ((value shr i) and 1L == 1L) {
                    bytes[bit shr 3] = (bytes[bit shr 3].toInt() or (0x80 ushr (bit and 7))).toByte()
                }
                bit++
            }
        }

        fun bytes(): ByteArray = bytes.copyOf((bit + 7) / 8)
    }
}
