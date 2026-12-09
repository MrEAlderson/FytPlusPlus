package de.marcely.fytplusplus.canbus.raise

/** FYT key codes (com.syu.mcukey FinalSteer.KEY_CODE_*). */
internal object FytKeys {
    val names = mapOf(
        0 to "Power", 1 to "Navigation", 2 to "Mode", 3 to "Previous", 4 to "Next", 5 to "Home",
        6 to "Back", 7 to "Volume +", 8 to "Volume −", 9 to "Menu", 10 to "All apps", 11 to "Eject",
        12 to "Mute", 13 to "Voice assistant", 14 to "Dim", 15 to "Recent apps", 16 to "Play/Pause",
        17 to "Camera", 18 to "Phone", 19 to "Tone +", 20 to "Tone −", 21 to "Band", 22 to "DVD",
        23 to "Panorama", 24 to "Radio",
    )

    fun name(code: Int) = names[code] ?: "FYT key $code"
}
