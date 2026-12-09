package de.marcely.fytplusplus.canbus.raise

/**
 * Decoder for the frames of the Raise (RZC) Hyundai/Kia canboxes.
 *
 * The canbus ID set in the head unit (e.g. 786879) = (car << 16) | protocol. The protocol decides how
 * com.syu.ms reads the frames, so each one has its own [RaiseProtocol] ([Protocol447], [Protocol362]).
 * Any other protocol is decoded with the 447 rules, every field marked as unverified.
 *
 * Everything here comes from the decompiled firmware apps (com.syu.ms, com.syu.canbus, com.syu.mcukey).
 *
 * A frame as delivered by com.syu.ms is `[len, cmd, data...]`. `len` is the length of the Raise frame on
 * the wire (header + cmd + length + data + checksum = data + 4); the MCU strips header and checksum.
 * For canboxes where it does not, [FrameAssembler] does that before [decode] is called.
 * Fields whose meaning is guessed rather than read from the stock UI are marked as not [DecodedField.certain].
 */
object RaiseHyundai {

    /** Every protocol with its own decoder. */
    val protocols: List<RaiseProtocol> = listOf(Protocol447, Protocol362)

    /** Used for protocols without an own decoder. */
    private val fallback: RaiseProtocol = Protocol447

    private val verifiedProfiles = protocols.associate { it.number to Profile(it, it.number, it.description, verified = true) }

    /** Picks the decoding rules for the canbus ID com.syu.ms reports (update 1000); null = not known yet. */
    fun profileFor(canbusId: Int?): Profile {
        val protocol = canbusId?.and(0xFFFF)
        verifiedProfiles[protocol]?.let { return it }
        val description = if (protocol == null) {
            "Canbus ID not known yet; decoding with the protocol ${fallback.number} rules (unverified)"
        } else {
            "Protocol $protocol has no own decoder; decoding with the protocol ${fallback.number} rules (unverified)"
        }
        return Profile(fallback, protocol, description, verified = false)
    }

    fun decode(frame: IntArray, profile: Profile = profileFor(null)): DecodedFrame {
        if (frame.size < 2) {
            return DecodedFrame("Too short", listOf(DecodedField("bytes", hex(frame), false)), known = false)
        }
        if (frame[0] == FrameAssembler.HEADER) {
            return DecodedFrame("Broken frame (incomplete or wrong checksum)", listOf(DecodedField("bytes", hex(frame), false)), known = false)
        }
        val cmd = frame[1]
        val command = profile.decoder.commands.firstOrNull { it.info.cmd == cmd }
        val builder = FrameBuilder(frame)
        command?.decode?.invoke(builder)
        val title = "${hex(cmd)} " + (command?.info?.name ?: "Unknown command")
        val decoded = builder.build(title, known = command != null, expectedDataLength = (frame[0] - 4).takeIf { it >= 0 })
        if (profile.verified) return decoded
        // Rules of another protocol: nothing is certain.
        return decoded.copy(
            title = if (decoded.known) "${decoded.title} (unverified)" else decoded.title,
            fields = decoded.fields.map { it.copy(certain = false) },
        )
    }
}

/** The protocol rules used for one canbus ID. */
class Profile(
    val decoder: RaiseProtocol,
    /** Low 16 bits of the canbus ID; null while unknown. */
    val protocol: Int?,
    val description: String,
    /** false = decoded with the rules of another protocol. */
    val verified: Boolean,
) {
    val keyMap: Map<Int, Int> get() = decoder.keyMap
    val settings: List<SettingInfo> get() = decoder.settings
    val incomingCommands: List<CommandInfo> = decoder.commands.map { it.info }
}
