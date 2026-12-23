package de.marcely.fytplusplus.canbus

import android.content.Context

/**
 * What speed dependent volume needs from FYT's `com.syu.ms`:
 * - module 0 (main), update 101: the speed in km/h from GPS, as ms itself uses it (see [CarSpeedConnection] for the car's);
 * - module 4 (sound), updates 2 (volume), 3 (mute) and 57 (the level of the firmware's own speed
 *   compensation, 0 = off), and the commands 0 (set the volume) and 57 (set that level).
 *
 * The codes were read from `com.syu.ms.apk` of the DUDU7 firmware. See [SyuSoundConnection] for the
 * binder protocol. Callbacks arrive on binder threads.
 */
class SyuSpeedVolumeConnection(context: Context, private val listener: Listener) {
    interface Listener {
        fun onSpeed(kmh: Int)
        fun onVolume(volume: Int)
        fun onMute(isMuted: Boolean)
        fun onStockLevel(level: Int)
    }

    // Both or none: without the speed there is nothing to do, and the firmware's own compensation
    // must not be switched off then.
    private val link = SyuLink(
        context, "SyuSpeedVolume",
        mapOf(
            MODULE_SOUND to listOf(UPDATE_VOLUME, UPDATE_MUTE, UPDATE_STOCK_LEVEL),
            MODULE_MAIN to listOf(UPDATE_SPEED),
        ),
        needsAll = true,
    ) { module, code, ints, _ ->
        val value = ints?.firstOrNull()
        if (value != null) when (module) {
            MODULE_MAIN -> if (code == UPDATE_SPEED) listener.onSpeed(value)
            MODULE_SOUND -> when (code) {
                UPDATE_VOLUME -> listener.onVolume(value)
                UPDATE_MUTE -> listener.onMute(value != 0)
                UPDATE_STOCK_LEVEL -> listener.onStockLevel(value)
            }
        }
    }

    /** False if there is no head unit service to bind to. */
    fun connect(): Boolean = link.connect()

    fun disconnect() = link.disconnect()

    fun setVolume(volume: Int) {
        link.send(MODULE_SOUND, COMMAND_VOLUME, volume)
    }

    fun setStockLevel(level: Int) {
        link.send(MODULE_SOUND, COMMAND_STOCK_LEVEL, level)
    }

    private companion object {
        const val MODULE_MAIN = 0
        const val MODULE_SOUND = 4
        const val UPDATE_SPEED = 101
        const val UPDATE_VOLUME = 2
        const val UPDATE_MUTE = 3
        const val UPDATE_STOCK_LEVEL = 57
        const val COMMAND_VOLUME = 0
        const val COMMAND_STOCK_LEVEL = 57
    }
}
