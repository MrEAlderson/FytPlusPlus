package de.marcely.fytplusplus.canbus.tunnel

/**
 * The ids of what can be shown as the audio source on the cluster, next to the packages of media apps.
 * The user switches them off one by one; all are on until then.
 */
object MediaSources {
    /** The head unit's own radio. */
    const val RADIO = "radio"

    /** The phone's music over Bluetooth, which FYT's Bluetooth keeps outside Android's media sessions. */
    const val BLUETOOTH = "bluetooth"
}
