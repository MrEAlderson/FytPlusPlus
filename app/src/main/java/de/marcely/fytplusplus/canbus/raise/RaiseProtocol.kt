package de.marcely.fytplusplus.canbus.raise

/**
 * One Raise protocol (the low 16 bits of the canbus ID). To support another one, implement this
 * in its own file and add it to [RaiseHyundai.protocols].
 */
interface RaiseProtocol {
    /** Protocol number, e.g. 447 for canbus ID 786879. */
    val number: Int
    val description: String
    /** Raise key code → FYT key code. */
    val keyMap: Map<Int, Int>
    val settings: List<SettingInfo>
    /** Canbox → head unit commands; any other command is shown as unknown. */
    val commands: List<IncomingCommand>
}
