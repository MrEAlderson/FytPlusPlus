package de.marcely.fytplusplus

import de.marcely.fytplusplus.privacy.gnss.AssistanceBuilder
import de.marcely.fytplusplus.privacy.gnss.NavRecord
import de.marcely.fytplusplus.privacy.gnss.RinexNav
import de.marcely.fytplusplus.privacy.gnss.RtcmEphemeris
import de.marcely.fytplusplus.privacy.gnss.civilSeconds
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The expected frames are real replies of the firmware's assistance provider (Rx Networks),
 * captured on the head unit on 2026-12-20 01:39 UTC. The RINEX records are BKG's broadcast
 * ephemerides of the same uploads (BRDC00WRD_S_20263540000_01D_MN), so the encoder must reproduce
 * the provider's bytes exactly.
 */
class AgnssEncodingTest {

    private val header = """
     3.05           N: GNSS NAV DATA    M: MIXED            RINEX VERSION / TYPE
                                                            END OF HEADER
""".trimStart('\n')

    private val gpsG01 = """
G01 2026 12 20 02 14 40 1.035910099745e-04-7.503331289627e-12 0.000000000000e+00
     3.300000000000e+01-3.115625000000e+01 4.860559604675e-09-2.891603607765e+00
    -1.629814505577e-06 2.415659138933e-03 2.546235918999e-06 5.153723817825e+03
     8.080000000000e+03-9.126961231232e-08-2.127624322013e+00-3.911554813385e-08
     9.555033386522e-01 3.279375000000e+02 1.548731376250e-01-8.424993791951e-09
    -1.282196265764e-10 1.000000000000e+00 2.450000000000e+03 0.000000000000e+00
     2.000000000000e+00 0.000000000000e+00-9.313225746155e-09 8.010000000000e+02
     9.999000000000e+08
""".trimStart('\n')

    private val beidouC01 = """
C01 2026 12 20 01 00 00-8.732313290238e-07 2.930988785010e-14 0.000000000000e+00
     1.000000000000e+00 4.709531250000e+02-4.574476259583e-09 9.931649459922e-02
     1.532398164272e-05 4.628306487575e-04-1.088809221983e-05 6.493345335007e+03
     3.600000000000e+03-8.381903171539e-08-2.773706071306e+00-6.426125764847e-08
     8.617579345341e-02 3.253593750000e+02-9.018711131576e-01 5.749882362823e-09
    -3.271564845236e-10                    1.094000000000e+03
     2.000000000000e+00 0.000000000000e+00 4.500000000000e-09 4.500000000000e-09
     3.600000000000e+03 1.000000000000e+00
""".trimStart('\n')

    /** I/NAV (data sources 517) first, then the same epoch's F/NAV record (258). */
    private val galileoE02 = """
E02 2026 12 20 01 20 00 9.036652045324e-05 2.501110429876e-12 0.000000000000e+00
     8.000000000000e+00 1.240937500000e+02 2.831189358972e-09 2.600716776464e+00
     5.673617124557e-06 5.579781718552e-04 1.236237585545e-05 5.440636415482e+03
     4.800000000000e+03 0.000000000000e+00 2.235412883885e+00 1.490116119385e-08
     9.606252006383e-01 7.671875000000e+01 7.332407100073e-01-5.349508542789e-09
    -2.364384200378e-10 5.170000000000e+02 2.450000000000e+03 0.000000000000e+00
     3.120000000000e+00 0.000000000000e+00-3.259629011154e-09-4.190951585770e-09
     9.999000000000e+08
E02 2026 12 20 01 20 00 9.036698611453e-05 2.515321284591e-12 0.000000000000e+00
     8.000000000000e+00 1.240937500000e+02 2.831189358972e-09 2.600716776464e+00
     5.673617124557e-06 5.579781718552e-04 1.236237585545e-05 5.440636415482e+03
     4.800000000000e+03 0.000000000000e+00 2.235412883885e+00 1.490116119385e-08
     9.606252006383e-01 7.671875000000e+01 7.332407100073e-01-5.349508542789e-09
    -2.364384200378e-10 2.580000000000e+02 2.450000000000e+03 0.000000000000e+00
     3.120000000000e+00 0.000000000000e+00-3.259629011154e-09 0.000000000000e+00
     9.999000000000e+08
""".trimStart('\n')

    private val qzssJ03 = """
J03 2026 12 20 02 00 00-1.497240737081e-05-1.705302565824e-12 0.000000000000e+00
     5.000000000000e+00-3.008437500000e+02 2.635109762899e-09 2.080937623405e-02
    -1.064501702785e-05 7.524695992470e-02-7.297843694687e-06 6.493961973190e+03
     7.200000000000e+03-3.520399332047e-07-1.875139014221e+00-8.940696716309e-08
     6.976271177582e-01 3.555937500000e+02-1.536703525664e+00-3.269779056565e-09
    -1.721500278825e-10 2.000000000000e+00 2.450000000000e+03 0.000000000000e+00
     4.000000000000e+00 1.000000000000e+00-4.656612873077e-10 7.730000000000e+02
     9.999000000000e+08
""".trimStart('\n')

    /** RINEX 3.05 GLONASS: four orbit lines. */
    private val glonassR01 = """
R01 2026 12 20 01 15 00-6.305985152721e-06 0.000000000000e+00 3.600000000000e+03
    -3.736655273438e+02 2.249391555786e+00 0.000000000000e+00 0.000000000000e+00
    -1.290709326172e+04-2.022154808044e+00 0.000000000000e+00 1.000000000000e+00
    -2.193156640625e+04 1.147050857544e+00 2.793967723846e-09 0.000000000000e+00
     1.510000000000e+02 2.793967723846e-09 2.000000000000e+00 0.000000000000e+00
""".trimStart('\n')

    /** An SBAS record between the others must not shift or spoil them. */
    private val sbasS23 = """
S23 2026 12 20 01 30 08 0.000000000000e+00 0.000000000000e+00 0.000000000000e+00
     4.000000000000e+04 0.000000000000e+00 0.000000000000e+00 0.000000000000e+00
     0.000000000000e+00 0.000000000000e+00 0.000000000000e+00 0.000000000000e+00
     0.000000000000e+00 0.000000000000e+00 0.000000000000e+00 0.000000000000e+00
""".trimStart('\n')

    private val allText = header + gpsG01 + sbasS23 + beidouC01 + galileoE02 + qzssJ03 + glonassR01

    private val captureMillis = civilSeconds(2026, 12, 20, 1, 39, 19) * 1000L

    private fun hex(text: String): ByteArray = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun record(id: String, index: Int = 0): NavRecord =
        RinexNav.parse(allText).filter { it.id == id }[index]

    @Test
    fun parse_readsAllSupportedRecordsAndSkipsSbas() {
        val records = RinexNav.parse(allText)
        assertEquals(listOf("G01", "C01", "E02", "E02", "J03", "R01"), records.map { it.id })
        val glonass = record("R01")
        assertEquals(19, glonass.values.size)
        assertEquals(1.0, glonass[10], 0.0) // frequency number
        assertEquals(2.0, glonass[17], 0.0) // URAI, from the fourth orbit line of RINEX 3.05
    }

    @Test
    fun parse_unsupportedOrBrokenInputGivesNoRecords() {
        assertTrue(RinexNav.parse("").isEmpty())
        assertTrue(RinexNav.parse("garbage\nmore garbage").isEmpty())
        // RINEX 4 without the "> EPH" line: unknown message, so not used.
        val rinex4 = header.replace("     3.05", "     4.01") + gpsG01
        assertTrue(RinexNav.parse(rinex4).isEmpty())
        assertTrue(RinexNav.parse(header.replace("     3.05", "     5.00") + gpsG01).isEmpty())
    }

    /** RINEX 4 (NNOR00AUS, 2026-12-21): only the records of the legacy messages are used. */
    @Test
    fun parse_readsRinex4LegacyMessagesOnly() {
        val text = """
     4.02           N: GNSS NAV DATA    M: MIXED            RINEX VERSION / TYPE
                                                            END OF HEADER
> EPH G01 CNAV
G01 2026 12 21 03 30 00 1.029052073136E-04-7.528200285378E-12 0.000000000000E+00
     2.750873565674E-03 1.898437500000E+00 4.900025534303E-09-2.197348515448E+00
     2.793967723846E-08 2.420540316962E-03 8.493661880493E-07 5.153724544034E+03
     8.550000000000E+04 9.313225746155E-09-2.128403467793E+00-1.089647412300E-07
     9.554955405674E-01 3.600273437500E+02 1.553475144132E-01-8.556907093006E-09
     2.482246252663E-11-2.916730031460E-14-2.000000000000E+00 3.000000000000E+00
    -4.000000000000E+00 1.000000000000E+00-9.313225746155E-09 7.000000000000E+00
    -2.910383045673E-10 5.937181413174E-09-1.746229827404E-10-2.910383045673E-10
     9.680400000000E+04 2.450000000000E+03 0.000000000000E+00
> EPH G01 LNAV
${gpsG01.trimEnd()}
> ION G27 LNAV
    2026 12 21 02 59 48 8.381903171539E-09-1.490116119385E-08-5.960464477539E-08
     1.192092895508E-07 9.420800000000E+04-1.310720000000E+05-1.310720000000E+05
     8.519680000000E+05 0.000000000000E+00
> EPH R04 FDMA
R04 2026 12 21 02 45 00 2.922583371401E-05 1.818989403546E-12 9.540000000000E+04
    -1.329227246094E+04 1.382787704468E+00-0.000000000000E+00 0.000000000000E+00
     5.298450195312E+03-2.549727439880E+00 3.725290298462E-09 6.000000000000E+00
    -2.107722949219E+04-1.512851715088E+00 0.000000000000E+00 0.000000000000E+00
     1.830000000000E+02-2.793967723846E-09 4.000000000000E+00 3.000000000000E+00
""".trimStart('\n')
        val records = RinexNav.parse(text)
        assertEquals(listOf("G01", "R04"), records.map { it.id })
        // The LNAV record, not the CNAV one before it.
        assertEquals(1.035910099745e-04, records[0][0], 1e-18)
        assertArrayEquals(RtcmEphemeris.encode(record("G01")), RtcmEphemeris.encode(records[0]))
        assertNotNull(RtcmEphemeris.encode(records[1]))
    }

    @Test
    fun parse_acceptsFortranExponents() {
        val text = header + gpsG01.replace('e', 'D')
        assertEquals(1.035910099745e-04, RinexNav.parse(text).single()[0], 1e-18)
    }

    @Test
    fun gps_matchesProviderFrameExactly() {
        val expected = hex("d3003d3fb059207e992101f900ffbe0d93f321fc1b35298a2f7af7fc95013ca0120557a10dca6101f9ffcfa95012c6ffeb26ee42e728fe064f62abffa3dbec00b22bea")
        assertArrayEquals(expected, RtcmEphemeris.encode(record("G01")))
    }

    @Test
    fun beidou_matchesProviderFrameExactly() {
        val expected = hex("d3004003f0488c1e3604038400000021ffe2b308eb7b9bf00817d1364046001e5502f495595d5867e01c2ffd323bf4c8f7ff760382d89c1455f6d04928000fb8c2d0b4030543")
        assertArrayEquals(expected, RtcmEphemeris.encode(record("C01")))
    }

    @Test
    fun galileo_matchesProviderFrameExactlyAndSkipsFnav() {
        val expected = hex("d3003f41609648086bf5a80500000160005ec1943e0c7bdda7d9d7002f9801248a9067b6a8145d8405000005b1433c000082723af2e09971ddffa60ffc57efcbee003a42e6")
        assertArrayEquals(expected, RtcmEphemeris.encode(record("E02", 0)))
        assertNull(RtcmEphemeris.encode(record("E02", 1)))
    }

    @Test
    fun qzss_matchesProviderFrameExceptAccuracyIndex() {
        // The provider rounds 4.0 m down to index 1; this encoder uses the standard table (index 2).
        val provider = hex("d3003d414301c200fff1fe099c1769947348036432dfa6b49a1b1403c2cb2bbec87c070bfd0ece665ccfff4071b20f24b1cf058e673fff70f7e1e992107ff05022dfcf")
        val mine = RtcmEphemeris.encode(record("J03"))!!
        assertEquals(provider.size, mine.size)
        val uraBit = 24 + 12 + 4 + 16 + 8 + 16 + 22 + 8 + 16 + 16 + 32 + 16 + 32 + 16 + 32 + 16 + 16 + 32 + 16 + 32 + 16 + 32 + 24 + 14 + 2 + 10
        assertEquals(1, readBits(provider, uraBit, 4))
        assertEquals(2, readBits(mine, uraBit, 4))
        // Apart from that field (and therefore the CRC), the frames are equal.
        for (bit in 0 until (provider.size - 3) * 8) {
            if (bit in uraBit until uraBit + 4) continue
            assertEquals("bit $bit", readBits(provider, bit, 1), readBits(mine, bit, 1))
        }
    }

    @Test
    fun glonass_encodesTheRecordFields() {
        val frame = RtcmEphemeris.encode(record("R01"))!!
        assertEquals(1020, readBits(frame, 24, 12))
        assertEquals(1, readBits(frame, 36, 6)) // satellite
        assertEquals(8, readBits(frame, 42, 5)) // frequency channel +1, offset by 7
        // tk: 01:00 UTC = 04:00 Moscow time; tb: 01:15 UTC = 04:15 Moscow = interval 17.
        assertEquals(4, readBits(frame, 51, 5))
        assertEquals(0, readBits(frame, 56, 6))
        assertEquals(17, readBits(frame, 65, 7))
        // X = -373.6655273438 km: sign-magnitude, 2^-11 km.
        assertEquals(1, readBits(frame, 72 + 24, 1))
        assertEquals(Math.round(373.6655273438 * 2048), readBits(frame, 72 + 25, 26).toLong())
        // NT: 2026-12-20 is day 1085 of the four-year interval starting 2024-01-01.
        val ntBit = 24 + 12 + 6 + 5 + 1 + 1 + 2 + 5 + 6 + 1 + 1 + 1 + 7 + 3 * 56 + 1 + 11 + 2 + 1 + 22 + 5 + 5 + 1 + 4
        assertEquals(1085, readBits(frame, ntBit, 11))
        assertEquals(45, frame.size - 6) // 360 bits
        assertEquals(crcOf(frame), readBits(frame, (frame.size - 3) * 8, 24))
    }

    @Test
    fun frame_hasValidLengthAndCrc() {
        for (id in listOf("G01", "C01", "J03", "R01")) {
            val frame = RtcmEphemeris.encode(record(id))!!
            assertEquals(0xD3, frame[0].toInt() and 0xFF)
            assertEquals(frame.size - 6, readBits(frame, 14, 10))
            assertEquals(crcOf(frame), readBits(frame, (frame.size - 3) * 8, 24))
        }
    }

    @Test
    fun builder_usesProviderOrderAndChecksAge() {
        val records = RinexNav.parse(allText)
        val data = AssistanceBuilder.build(records, captureMillis)
        assertEquals(mapOf('G' to 1, 'C' to 1, 'R' to 1, 'E' to 1, 'J' to 1), data.satellites)
        val types = frameTypes(data.payload)
        assertEquals(listOf(1019, 63, 1020, 1046, 1044), types)

        // Five hours later the GLONASS (2 h), BeiDou (3 h) and the rest (4 h) are too old.
        val later = AssistanceBuilder.build(records, captureMillis + 5 * 3_600_000L)
        assertTrue(later.isEmpty)
        // A wrong clock (years off) gives nothing rather than stale help.
        assertTrue(AssistanceBuilder.build(records, civilSeconds(2017, 1, 1) * 1000L).isEmpty)
    }

    @Test
    fun builder_prefersTheEphemerisClosestToNow() {
        val older = gpsG01.replace("G01 2026 12 20 02 14 40", "G01 2026 12 20 00 00 00")
        val records = RinexNav.parse(header + older + gpsG01)
        val data = AssistanceBuilder.build(records, captureMillis)
        assertEquals(1, data.satelliteCount)
        val toc = readBits(data.payload, 24 + 12 + 6 + 10 + 4 + 2 + 14 + 8, 16) * 16
        assertEquals(2 * 3600 + 14 * 60 + 40, toc % 86_400)
    }

    @Test
    fun builder_respectsTheByteBudget() {
        val records = RinexNav.parse(allText)
        val data = AssistanceBuilder.build(records, captureMillis, maxBytes = 140)
        assertTrue(data.payload.size <= 140)
        assertEquals(2, data.satelliteCount)
    }

    private fun frameTypes(payload: ByteArray): List<Int> {
        val types = ArrayList<Int>()
        var i = 0
        while (i < payload.size) {
            val length = readBits(payload, i * 8 + 14, 10)
            types += readBits(payload, i * 8 + 24, 12)
            i += length + 6
        }
        return types
    }

    private fun crcOf(frame: ByteArray): Int = RtcmEphemeris.crc24q(frame, 0, frame.size - 3)

    private fun readBits(data: ByteArray, start: Int, width: Int): Int {
        var value = 0
        for (i in start until start + width) {
            value = (value shl 1) or ((data[i shr 3].toInt() shr (7 - (i and 7))) and 1)
        }
        return value
    }
}
