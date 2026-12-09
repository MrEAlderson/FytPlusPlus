package de.marcely.fytplusplus.canbus.raise

/**
 * What com.syu.ms sends to the canbox (MCU packet 0xE3 + [len, cmd, data...]) for protocol 447.
 * Protocol 362 sends nearly the same set. Not visible in the log.
 */
object OutgoingCommands {
    val all: List<CommandInfo> = listOf(
        CommandInfo(0x03, "Language", "[0x01, language]"),
        CommandInfo(0x04, "Head unit state", "[0/1], sent on power state changes. Meaning not confirmed."),
        CommandInfo(0x05, "Car amplifier volume", "[volume]"),
        CommandInfo(0x06, "Clock", "[minute, hour, 24h ? 1 : 0]"),
        CommandInfo(0x07, "Amplifier fade/balance", "[fade, balance], centre = 7"),
        CommandInfo(0x08, "Amplifier bass/mid/treble", "[bass, mid, treble], centre = 10"),
        CommandInfo(0x09, "Audio source", "[14 or 7, source]"),
        CommandInfo(0x83, "Write car setting", "[setting id, value] or [id, hi, lo] for 16-bit settings (same ids as 0x52)."),
        CommandInfo(0x84, "Camera mode", "[mode]"),
        CommandInfo(0x85, "Command 0x85", "[a, b] (canbus app cmd 0)"),
        CommandInfo(0x86, "Compass direction", "[0–15, 0] from the GPS heading"),
        CommandInfo(0x8B, "Command 0x8B", "[a, b] (canbus app cmd 10)"),
        CommandInfo(0x90, "Request data", "[cmd, sub], e.g. [0x52, id] to read a setting"),
        CommandInfo(0xA9, "Command 0xA9", "Variable length (canbus app cmds 3, 4, 13–15)"),
        CommandInfo(0xEE, "Media source for the cluster", "[0x20, source, x]"),
    )
}
