package de.marcely.fytplusplus.canbus.raise

data class DecodedField(
    val name: String,
    val value: String,
    /** false = meaning guessed or not known; shown highlighted. */
    val certain: Boolean = true,
)

data class DecodedFrame(
    val title: String,
    val fields: List<DecodedField>,
    /** false = the command itself is not known. */
    val known: Boolean,
) {
    /** true when the frame contains anything not understood. */
    val hasUnknown: Boolean get() = !known || fields.any { !it.certain }
}

/** A command for the "known commands" screen. */
data class CommandInfo(val cmd: Int, val name: String, val description: String)

/** A car setting (0x52 state from the car, 0x83 write from the head unit). */
data class SettingInfo(
    val id: Int,
    val name: String,
    /** Formats the value for display. */
    val format: (Int) -> String,
    val certain: Boolean = true,
)

/** A canbox → head unit command a protocol understands, and how to read its data bytes. */
class IncomingCommand(val info: CommandInfo, val decode: FrameBuilder.() -> Unit)

internal fun command(cmd: Int, name: String, description: String, decode: FrameBuilder.() -> Unit) =
    IncomingCommand(CommandInfo(cmd, name, description), decode)
