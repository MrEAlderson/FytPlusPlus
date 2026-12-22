package de.marcely.fytplusplus

import de.marcely.fytplusplus.canbus.tunnel.CallPhase
import de.marcely.fytplusplus.canbus.tunnel.CanboxExtra
import de.marcely.fytplusplus.canbus.tunnel.CanboxFrames
import de.marcely.fytplusplus.canbus.tunnel.CanboxPlanner
import de.marcely.fytplusplus.canbus.tunnel.CanboxTest
import de.marcely.fytplusplus.canbus.tunnel.CarSnapshot
import de.marcely.fytplusplus.canbus.tunnel.FrameLab
import de.marcely.fytplusplus.canbus.tunnel.TestValues
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameLabTest {
    private fun hex(s: String) = s.split(" ").map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun turnFrame_putsEveryFieldWhereTheDbcHasIt() {
        assertArrayEquals(hex("0d 08 11 0c 00 64 00 40"), FrameLab.TurnFrame().bytes())
        // Unit 1 (km), combined 3, bar 2, tenths 15.
        val frame = FrameLab.TurnFrame(displayType = 0x11, sideStreets = 0xFFFF, direction = 0x24, distance = 0x1234, combined = 3, unit = 1, decimal = 15, bar = 2)
        assertArrayEquals(hex("11 ff ff 24 12 34 13 2f"), frame.bytes())
        // The same through the DBC's own signal positions.
        val data = frame.bytes()
        assertEquals(0xFFFF, FrameLab.decode(data, FrameLab.Signal("TBT_Side_Street", 15, 16)))
        assertEquals(3, FrameLab.decode(data, FrameLab.Signal("TBT_Combined_Side_Street", 51, 4)))
        assertEquals(1, FrameLab.decode(data, FrameLab.Signal("TBT_Scale", 55, 4)))
        assertEquals(15, FrameLab.decode(data, FrameLab.Signal("TBT_DistancetoTurnPoint", 59, 4)))
        assertEquals(2, FrameLab.decode(data, FrameLab.Signal("TBT_Bar_Graph_Level", 63, 4)))
    }

    @Test
    fun sideStreets_followTheSectorsOfTheGen5WNavigation() {
        assertEquals(0, FrameLab.sideStreetBit(0.0))
        assertEquals(4, FrameLab.sideStreetBit(90.0))
        assertEquals(11, FrameLab.sideStreetBit(270.0))
        assertEquals(14, FrameLab.sideStreetBit(337.5))
        assertNull(FrameLab.sideStreetBit(180.0))
        for (bit in 0..14) assertEquals(bit, FrameLab.sideStreetBit(FrameLab.sideStreetAngle(bit)))
        val crossroad = listOf(0.0, 90.0, 270.0).sumOf { 1 shl FrameLab.sideStreetBit(it)!! }
        assertEquals(FrameLab.CROSSROAD, crossroad)
    }

    @Test
    fun signals_roundTripInMotorolaOrder() {
        for (frame in FrameLab.REFERENCE_FRAMES) {
            val values = frame.signals.associate { it.name to (it.max / 3).toInt() }
            val data = frame.bytes(values)
            for (s in frame.signals) assertEquals("${frame.name}.${s.name}", values[s.name], FrameLab.decode(data, s))
        }
        // Navi_DistToDest_I is bytes 0-1, _F the low nibble of byte 2, _U its high nibble.
        val pe12 = FrameLab.REFERENCE_FRAMES.first { it.id == 0x1E6 }
        val data = pe12.bytes(mapOf("Navi_DistToDest_I" to 0x0102, "Navi_DistToDest_F" to 3, "Navi_DistToDest_U" to 1))
        assertEquals(0x01, data[0].toInt())
        assertEquals(0x02, data[1].toInt())
        assertEquals(0x13, data[2].toInt())
    }

    @Test
    fun isoTp_framesAsTheOemUnitSendsThem() {
        assertArrayEquals(hex("02 00 00 aa aa aa aa aa"), FrameLab.singleFrame(FrameLab.payload("")))
        assertArrayEquals(hex("06 48 00 69 00 21 00 aa"), FrameLab.singleFrame(FrameLab.payload("Hi!")))
        assertNull(FrameLab.singleFrame(FrameLab.payload("5500")))
        // As recorded for the call to 5500.
        assertArrayEquals(hex("10 08 35 00 35 00 30 00"), FrameLab.firstFrame(FrameLab.payload("5500")))
    }

    @Test
    fun simulatedCall_followsThePhase() {
        val extras = setOf(CanboxExtra.CALL_STATE, CanboxExtra.CALL_NUMBER, CanboxExtra.AUDIO_SOURCE)
        fun source(phase: CallPhase): Int {
            val car = CanboxTest.simulation(extras, TestValues(callPhase = phase), CarSnapshot())
            return CanboxPlanner.plan(extras, car, emptyMap()).frames.values.first { it.size == 8 && it[1] == 0xC1.toByte() }[0].toInt() and 0xFF
        }
        assertEquals(CanboxFrames.Source.CALL_RINGING.code, source(CallPhase.RINGING))
        assertEquals(CanboxFrames.Source.CALL_DIALING.code, source(CallPhase.DIALING))
        assertEquals(CanboxFrames.Source.CALL_ACTIVE.code, source(CallPhase.TALKING))
        assertEquals(CanboxFrames.Source.CALL_ENDING.code, source(CallPhase.ENDING))
        val ringing = CanboxTest.simulation(extras, TestValues(callPhase = CallPhase.RINGING), CarSnapshot())
        assertTrue(ringing.isInCall)
    }
}
