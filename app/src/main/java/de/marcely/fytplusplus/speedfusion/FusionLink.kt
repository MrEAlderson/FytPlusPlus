package de.marcely.fytplusplus.speedfusion

/**
 * How the app and [hook.GnssHook] in system_server talk: the app sends its motion as a GPS "extra
 * command" (LocationManager.sendExtraCommand), whose Bundle comes back with the module's answer.
 * Locations the module changed or made carry extras so the app can tell them from the receiver's.
 */
object FusionLink {
    const val COMMAND = "de.marcely.fytplusplus.motion"

    // App -> module
    /** Float, meters per second, already corrected. */
    const val SPEED = "speed"
    /** Float, degrees per second, clockwise. */
    const val YAW_RATE = "yaw_rate"
    const val FOLLOWS_TURNS = "follows_turns"
    const val ALLOWED = "allowed"

    // Module -> app
    const val ACTIVE = "de.marcely.fytplusplus.active"
    /** GnssFusion.Mode name. */
    const val MODE = "de.marcely.fytplusplus.mode"
    /** Gaps bridged since the last answer: driven, off with speed, off without, ... in meters. */
    const val GAPS = "de.marcely.fytplusplus.gaps"

    // Location extras
    /** On positions the module made up while GPS was silent. */
    const val ESTIMATE = "de.marcely.fytplusplus.estimate"
    /** On positions the module changed: the receiver's own latitude, longitude and accuracy. */
    const val RAW = "de.marcely.fytplusplus.raw"
}
