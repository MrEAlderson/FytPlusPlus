package de.marcely.fytplusplus

import de.marcely.fytplusplus.canbus.raise.FrameAssembler
import de.marcely.fytplusplus.canbus.tunnel.CanboxProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The hello reply as com.syu.ms really delivered it (persist.lsec.debug_mcu, three chunks per reply). */
class CanboxReplyChunksTest {
    private fun ints(vararg bytes: Int) = intArrayOf(*bytes)

    @Test
    fun replySplitOverThreeChunks_isParsed() {
        val assembler = FrameAssembler()
        val replies = listOf(
            ints(0xFD, 0x18, 0xB5, 0x03, 0x20, 0x01, 0x01, 0x00, 0x00, 0x00),
            ints(0x00, 0x77, 0x06, 0, 0, 0, 0, 0, 0, 0, 0, 0),
            ints(0x00, 0x01, 0x6F),
        ).flatMap { assembler.add(it) }.mapNotNull(CanboxProtocol::parseReply)

        assertEquals(1, replies.size)
        val reply = replies.single()
        assertEquals(3, reply.version)
        assertTrue(reply.isBusReady)
        assertEquals(100, reply.busKbit)
        assertEquals(0x0677, reply.commandsReceived)
    }

    @Test
    fun consecutiveReplies_areAllParsed() {
        val assembler = FrameAssembler()
        var count = 0
        repeat(5) {
            val chunks = listOf(
                ints(0xFD, 0x18, 0xB5, 0x03, 0x20, 0x01, 0x01, 0x00, 0x00, 0x00, 0x00),
                ints(0x77 + it, 0x06, 0, 0, 0, 0, 0, 0, 0, 0, 0),
            )
            // The checksum follows the counter.
            val sum = 0x18 + 0xB5 + 3 + 0x20 + 1 + 1 + (0x77 + it) + 6
            val tail = ints(0, sum shr 8, sum and 0xFF)
            count += (chunks + listOf(tail)).flatMap { assembler.add(it) }.count { CanboxProtocol.parseReply(it) != null }
        }
        assertEquals(5, count)
    }
}
