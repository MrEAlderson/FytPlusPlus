package de.marcely.fytplusplus

import de.marcely.fytplusplus.canbus.tunnel.CanboxProtocol
import de.marcely.fytplusplus.ui.canbus.ChangeFilter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CanbusSnifferTest {

    @Test
    fun reply_version3_carriesSnifferCounters() {
        val data = intArrayOf(3, 32, 1, 1, 0, 0, 0, 0, 5, 0, 0, 0, 0, 0, 0, 3, 0x10, 0x01, 2, 0)
        val reply = CanboxProtocol.parseReply(intArrayOf(24, 0xB5) + data)!!
        assertEquals(3, reply.version)
        assertEquals(3, reply.sniffMode)
        assertEquals(272, reply.framesSniffed)
        assertEquals(2, reply.framesNotSniffed)
    }

    @Test
    fun sniffMode_andCommand() {
        assertEquals(0, CanboxProtocol.sniffMode(false, true))
        assertEquals(1, CanboxProtocol.sniffMode(true, false))
        assertEquals(3, CanboxProtocol.sniffMode(true, true))
        assertEquals(CanboxProtocol.Command(0x30, 3), CanboxProtocol.sniff(3))
    }

    @Test
    fun sniffedFrame_isParsed() {
        // As the firmware test sends it: flags, ID little endian, length, data.
        val frame = intArrayOf(18, 0xB6, 0, 0xB0, 0x02, 0, 0, 8, 0, 1, 2, 3, 4, 5, 6, 7)
        val raw = CanboxProtocol.parseSniffed(frame)!!
        assertEquals(0x2B0, raw.id)
        assertFalse(raw.isExtended)
        assertArrayEquals(intArrayOf(0, 1, 2, 3, 4, 5, 6, 7), raw.data)

        val ext = CanboxProtocol.parseSniffed(intArrayOf(9, 0xB6, 1, 0xA4, 0xC3, 0xD2, 0x01, 0))!!
        assertEquals(0x1D2C3A4, ext.id)
        assertTrue(ext.isExtended)
        assertEquals(0, ext.data.size)

        assertNull(CanboxProtocol.parseSniffed(intArrayOf(8, 0xB5, 3, 32, 1, 1, 0, 0)))
        // Shorter than its length says, or longer than CAN allows: not a frame.
        assertNull(CanboxProtocol.parseSniffed(intArrayOf(18, 0xB6, 0, 0xB0, 0x02, 0, 0, 8, 1)))
        assertNull(CanboxProtocol.parseSniffed(intArrayOf(18, 0xB6, 0, 0xB0, 0x02, 0, 0, 9) + IntArray(9)))
    }

    @Test
    fun changeFilter_keysByCommandOrId() {
        val filter = ChangeFilter()
        val door = intArrayOf(6, 0x24, 1, 0)
        assertTrue(filter.isChange(door))
        assertFalse(filter.isChange(door.copyOf()))
        assertTrue(filter.isChange(intArrayOf(6, 0x24, 0, 0)))
        assertTrue(filter.isChange(intArrayOf(6, 0x25, 0, 0)))

        val a = intArrayOf(10, 0xB6, 0, 0x16, 0x03, 0, 0, 2, 1, 2)
        val b = intArrayOf(10, 0xB6, 0, 0x17, 0x03, 0, 0, 2, 1, 2)
        assertTrue(filter.isChange(a))
        assertTrue(filter.isChange(b))
        assertFalse(filter.isChange(a.copyOf()))

        filter.reset()
        assertTrue(filter.isChange(a))
    }
}
