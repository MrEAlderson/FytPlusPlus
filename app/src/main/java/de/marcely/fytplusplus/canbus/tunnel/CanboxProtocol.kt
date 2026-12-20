package de.marcely.fytplusplus.canbus.tunnel

/**
 * The app tunnel of the patched canbox firmware (`patches/tunnel.c` in the firmware project).
 *
 * A command is two bytes, sent as command 4 of com.syu.ms' canbus module, which reaches the box as
 * TYPE 0x8A. The box sends the frames on the car bus, only for the IDs of its slot table, and drops
 * its own frame for a slot while that is claimed. It releases everything after 3 s without a command.
 */
object CanboxProtocol {
    /** Canbus module command that carries a tunnel command (protocol 362 only). */
    const val MODULE_COMMAND = 4

    /** Low 16 bits of the canbus IDs whose command 4 reaches the box as TYPE 0x8A. */
    const val PROTOCOL = 362

    const val REPLY_TYPE = 0xB5
    /** A car CAN frame the sniffer passes on. */
    const val SNIFF_TYPE = 0xB6
    const val VERSION = 4

    const val OP_COMMIT = 0x10
    const val OP_RELEASE = 0x11
    const val OP_RELEASE_ALL = 0x12
    const val OP_HELLO = 0x14
    const val OP_COMMIT_CUSTOM = 0x16
    const val OP_RELEASE_CUSTOM = 0x17
    const val OP_CUSTOM_ID_LOW = 0x18
    const val OP_CUSTOM_ID_HIGH = 0x19
    const val OP_SEND_TEXT = 0x22
    const val OP_TEXT_LENGTH = 0x23
    const val OP_SNIFF = 0x30
    const val SNIFF_ON = 1
    /** Only frames whose data differs from the last one with that ID. */
    const val SNIFF_CHANGES = 2
    const val OP_TEXT_BYTE = 0x80
    const val TEXT_MAX = 128

    /** Frames with an ID of the app's choosing the box can send at once, and the highest ID (standard 11 bit). */
    const val CUSTOM_SLOTS = 8
    const val CUSTOM_ID_MAX = 0x7FF
    /** Slots below this carry 8 bytes of a known ID; the others are texts. */
    const val DATA_SLOTS = 25

    /** The frame the box sends on each slot; the index is the slot. Same list as `TABLE` in the firmware. */
    val SLOT_IDS = intArrayOf(
        0x100, 0x115, 0x122, 0x123, 0x171, 0x173, 0x195, 0x196, 0x197, 0x1C0, 0x1CA, 0x1E5, 0x1E7,
        0x440, 0x504, 0x507, 0x50F, 0x51A, 0x51B, 0x51C, 0x51D, 0x51E, 0x560, 0x570, 0x0FA,
        0x485, 0x490, 0x49B, 0x4B7, 0x4E8, 0x4F6, 0x4F8,
    )

    fun slot(canId: Int): Int = SLOT_IDS.indexOf(canId).also { require(it >= 0) { "No slot for $canId" } }

    data class Command(val op: Int, val value: Int)

    /** Stages [payload] and puts it on [slot]. The box ignores the commit unless all 8 bytes arrived. */
    fun frame(slot: Int, payload: ByteArray): List<Command> {
        require(payload.size == 8)
        return payload.mapIndexed { i, b -> Command(i, b.toInt() and 0xFF) } + Command(OP_COMMIT, slot)
    }

    /** Stages [payload] and sends it with [canId] (0..[CUSTOM_ID_MAX]) from custom slot [slot] (0 until [CUSTOM_SLOTS]). */
    fun customFrame(slot: Int, canId: Int, payload: ByteArray): List<Command> {
        require(payload.size == 8)
        require(slot in 0 until CUSTOM_SLOTS && canId in 0..CUSTOM_ID_MAX)
        return payload.mapIndexed { i, b -> Command(i, b.toInt() and 0xFF) } + listOf(
            Command(OP_CUSTOM_ID_LOW, canId and 0xFF),
            Command(OP_CUSTOM_ID_HIGH, canId shr 8),
            Command(OP_COMMIT_CUSTOM, slot),
        )
    }

    fun releaseCustom(slot: Int) = Command(OP_RELEASE_CUSTOM, slot)

    /** Sends [data] once as ISO-TP on the text slot [slot]. */
    fun text(slot: Int, data: ByteArray): List<Command> {
        require(data.size in 1..TEXT_MAX)
        return listOf(Command(OP_TEXT_LENGTH, data.size)) +
            data.mapIndexed { i, b -> Command(OP_TEXT_BYTE + i, b.toInt() and 0xFF) } +
            Command(OP_SEND_TEXT, slot)
    }

    fun release(slot: Int) = Command(OP_RELEASE, slot)
    val releaseAll = Command(OP_RELEASE_ALL, 0)
    val hello = Command(OP_HELLO, 0)

    /** The sniffer mode for [sniff]: 0 is off. */
    fun sniffMode(isOn: Boolean, isChangesOnly: Boolean) =
        if (!isOn) 0 else SNIFF_ON or (if (isChangesOnly) SNIFF_CHANGES else 0)

    /** Turns the sniffer on or off; like the slots it stops by itself 3 s after the last command. */
    fun sniff(mode: Int) = Command(OP_SNIFF, mode and (SNIFF_ON or SNIFF_CHANGES))

    /** A frame from the car bus, as the sniffer saw it. */
    class RawCanFrame(val id: Int, val isExtended: Boolean, val isRemote: Boolean, val data: IntArray)

    /** Reads a sniffed frame, `[len, 0xB6, flags, id (4, little endian), dlc, data...]`; null if it is none. */
    fun parseSniffed(frame: IntArray): RawCanFrame? {
        if (frame.size < 8 || frame[1] != SNIFF_TYPE) return null
        val dlc = frame[7]
        if (dlc > 8 || frame.size < 8 + dlc) return null
        val id = frame[3] or (frame[4] shl 8) or (frame[5] shl 16) or (frame[6] shl 24)
        return RawCanFrame(id, frame[2] and 1 != 0, frame[2] and 2 != 0, frame.copyOfRange(8, 8 + dlc))
    }

    /** The box's answer to [hello]. The counters start at power up and wrap at 65536. */
    data class Reply(
        val version: Int,
        val isBusReady: Boolean = false,
        val busKbit: Int = 0,
        /** Bit n: the box is sending slot n. */
        val heldSlots: Long = 0,
        val commandsReceived: Int = 0,
        val framesSent: Int = 0,
        val framesFailed: Int = 0,
        /** Bit n: text slot n is still being transferred. */
        val pendingTexts: Int = 0,
        /** See [sniffMode]. */
        val sniffMode: Int = 0,
        val framesSniffed: Int = 0,
        /** Frames the sniffer left out because the link to the head unit was busy. */
        val framesNotSniffed: Int = 0,
        /** Bit n: the box is sending custom slot n. */
        val customSlots: Int = 0,
    ) {
        /** The CAN IDs the box is sending. */
        val heldIds: List<Int> get() = SLOT_IDS.filterIndexed { slot, _ -> heldSlots and (1L shl slot) != 0L }
    }

    /**
     * Reads a canbox → head unit frame as com.syu.ms forwards it, `[len, cmd, data...]`; null if it is
     * not a reply. An older firmware's reply has only its [Reply.version] filled in as far as it goes.
     */
    fun parseReply(frame: IntArray): Reply? {
        if (frame.size < 6 || frame[1] != REPLY_TYPE) return null
        val d = frame.copyOfRange(2, frame.size)
        fun word(i: Int) = d[i] or (d[i + 1] shl 8)
        // Versions before 2 had a 4 byte reply; 3 added the sniffer, 4 the custom slots at the end.
        if (d[0] < 2 || d.size < 15) {
            return Reply(version = d[0], isBusReady = d[2] != 0, busKbit = d[3] * 100)
        }
        return Reply(
            version = d[0],
            isBusReady = d[2] != 0,
            busKbit = d[3] * 100,
            heldSlots = word(4).toLong() or (word(6).toLong() shl 16),
            commandsReceived = word(8),
            framesSent = word(10),
            framesFailed = word(12),
            pendingTexts = d[14],
            sniffMode = if (d.size >= 20) d[15] else 0,
            framesSniffed = if (d.size >= 20) word(16) else 0,
            framesNotSniffed = if (d.size >= 20) word(18) else 0,
            customSlots = if (d.size >= 21) d[20] else 0,
        )
    }
}
