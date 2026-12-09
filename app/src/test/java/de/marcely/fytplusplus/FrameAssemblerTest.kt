package de.marcely.fytplusplus

import de.marcely.fytplusplus.canbus.raise.FrameAssembler
import de.marcely.fytplusplus.canbus.raise.RaiseHyundai
import org.junit.Assert.assertEquals
import org.junit.Test

class FrameAssemblerTest {

    private val assembler = FrameAssembler()

    private fun bytes(hex: String) = hex.split(" ").map { it.toInt(16) }.toIntArray()

    private fun add(hex: String) = assembler.add(bytes(hex)).map { frame -> frame.joinToString(" ") { "%02X".format(it) } }

    @Test
    fun stripsHeaderAndChecksum() {
        assertEquals(listOf("09 7D 03 90 1A 00 00"), add("FD 09 7D 03 90 1A 00 00 01 33"))
    }

    @Test
    fun joinsSplitFrames() {
        assertEquals(emptyList<String>(), add("FD 09 7D 03 7C 15 00"))
        assertEquals(listOf("09 7D 03 7C 15 00 00"), add("00 01 1A"))

        assertEquals(emptyList<String>(), add("FD 09 7D 03 90 1A 00 00 01"))
        assertEquals(listOf("09 7D 03 90 1A 00 00"), add("33"))
    }

    @Test
    fun recoversAfterLostByte() {
        assertEquals(emptyList<String>(), add("FD 09 7D 03 90 1A 00 00 01"))
        assertEquals(
            listOf("FD 09 7D 03 90 1A 00 00 01", "09 7D 03 64 00 00 00"),
            add("FD 09 7D 03 64 00 00 00 00 ED"),
        )
    }

    @Test
    fun passesOtherFramesThrough() {
        assertEquals(listOf("05 01 08"), add("05 01 08"))
        assertEquals(emptyList<String>(), add("00"))
    }

    @Test
    fun decodesSpeed() {
        val frame = assembler.add(bytes("FD 09 7D 03 90 1A 00 00 01 33")).single()
        val decoded = RaiseHyundai.decode(frame, RaiseHyundai.profileFor(459199))
        assertEquals("68.00 km/h (raw 6800)", decoded.fields.first { it.name == "Speed" }.value)
    }
}
