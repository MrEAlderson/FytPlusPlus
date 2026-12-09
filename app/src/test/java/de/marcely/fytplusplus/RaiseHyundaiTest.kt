package de.marcely.fytplusplus

import de.marcely.fytplusplus.canbus.raise.DecodedFrame
import de.marcely.fytplusplus.canbus.raise.Protocol362
import de.marcely.fytplusplus.canbus.raise.Protocol447
import de.marcely.fytplusplus.canbus.raise.RaiseHyundai
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RaiseHyundaiTest {

    private val sonata = RaiseHyundai.profileFor(786879)
    private val tucson = RaiseHyundai.profileFor(2163050)

    private fun decode(vararg bytes: Int) = RaiseHyundai.decode(bytes, sonata)
    private fun decode362(vararg bytes: Int) = RaiseHyundai.decode(bytes, tucson)
    private fun DecodedFrame.value(name: String) = fields.first { it.name == name }.value

    @Test
    fun doors() {
        val frame = decode(5, 0x05, 0b0010_0001)
        assertTrue(frame.known)
        assertEquals("open", frame.value("Front left"))
        assertEquals("closed", frame.value("Front right"))
        assertEquals("open", frame.value("Hood"))
        assertFalse(frame.hasUnknown)
    }

    @Test
    fun steeringKeyIsMappedToFytName() {
        assertEquals("Volume + (Raise 20 → FYT 7)", decode(6, 0x02, 20, 1).value("Key"))
        assertEquals("released", decode(5, 0x02, 0).value("Key"))
    }

    @Test
    fun negativeOutsideTemperature() {
        assertEquals("-5 °C", decode(5, 0x01, 0x85).value("Outside temperature"))
    }

    @Test
    fun settingWithOptions() {
        val frame = decode(6, 0x52, 0x10, 2)
        assertEquals("Lock automatically (0x10)", frame.value("Setting"))
        assertEquals("on speed (2)", frame.value("Value"))
    }

    @Test
    fun sixteenBitSetting() {
        val frame = decode(7, 0x52, 0x37, 0x01, 0x2C)
        assertEquals("300", frame.value("Value"))
        assertFalse(frame.hasUnknown)
    }

    @Test
    fun climateTemperatures() {
        val frame = decode(13, 0x03, 10, 30, 3, 0b0000_0101, 255, 0, 0)
        assertEquals("22.0 °C (10)", frame.value("Temperature left"))
        assertEquals("HI (30)", frame.value("Temperature right"))
        assertEquals("on", frame.value("A/C"))
        assertEquals("on", frame.value("Auto"))
    }

    @Test
    fun unknownCommandKeepsAllBytes() {
        val frame = decode(6, 0x99, 0x12, 0x34)
        assertFalse(frame.known)
        assertEquals(2, frame.fields.size)
        assertTrue(frame.fields.all { !it.certain })
    }

    @Test
    fun bytesBeyondLengthAreReported() {
        val frame = decode(5, 0x05, 0x00, 0xAB)
        assertTrue(frame.fields.any { it.name == "d1 (beyond length byte)" })
    }

    @Test
    fun profilesAreChosenByProtocol() {
        assertSame(Protocol447, sonata.decoder)
        assertSame(Protocol362, tucson.decoder)
        assertTrue(sonata.verified && tucson.verified)
        assertFalse(RaiseHyundai.profileFor(null).verified)
        val other = RaiseHyundai.profileFor(1 shl 16 or 102)
        assertFalse(other.verified)
        assertEquals(102, other.protocol)
    }

    @Test
    fun tucsonUsesItsOwnSettingsAndKeys() {
        val setting = decode362(6, 0x52, 0x10, 2)
        assertEquals("Door auto lock (0x10)", setting.value("Setting"))
        assertEquals("vehicle speed (2)", setting.value("Value"))
        // Raise key 18 is "next" for 447 but "previous" for 362.
        assertEquals("Previous (Raise 18 → FYT 3)", decode362(5, 0x02, 18).value("Key"))
        assertEquals("Next (Raise 18 → FYT 4)", decode(5, 0x02, 18).value("Key"))
    }

    @Test
    fun tucsonDoesNotKnowSonataOnlyCommands() {
        assertFalse(decode362(16, 0x53, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0).known)
    }

    @Test
    fun vehicleDataSubsDependOnProtocol() {
        // Sub 0x05 (doors) only exists in protocol 362.
        assertEquals("open", decode362(6, 0x7D, 0x05, 0b0100_0000).value("Front left"))
        assertEquals("unknown 0x05", decode(6, 0x7D, 0x05, 0b0100_0000).value("Sub"))
        // Shared subs work in both.
        assertEquals("-10", decode362(7, 0x7D, 0x08, 0xF6, 0xFF).value("Steering angle (raw, signed)"))
        assertEquals("-10", decode(7, 0x7D, 0x08, 0xF6, 0xFF).value("Steering angle (raw, signed)"))
    }

    @Test
    fun unknownProtocolMarksEverythingUnverified() {
        val frame = RaiseHyundai.decode(intArrayOf(5, 0x05, 1), RaiseHyundai.profileFor(null))
        assertTrue(frame.title.endsWith("(unverified)"))
        assertTrue(frame.fields.none { it.certain })
    }

    @Test
    fun version() {
        val text = "RZC-V1.2"
        val frame = decode(text.length + 4, 0x7F, *text.map { it.code }.toIntArray())
        assertEquals(text, frame.value("Version"))
    }
}
