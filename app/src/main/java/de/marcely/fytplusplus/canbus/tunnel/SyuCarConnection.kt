package de.marcely.fytplusplus.canbus.tunnel

import android.content.Context
import de.marcely.fytplusplus.canbus.SyuCanbusConnection
import de.marcely.fytplusplus.canbus.SyuLink

/**
 * The parts of FYT's `com.syu.ms` the canbox frames are built from, and the way to the box.
 * See [SyuCanbusConnection] for the binder protocol. Callbacks arrive on binder threads.
 *
 * Module and update codes are the `Final*` constants of the stock apps.
 */
class SyuCarConnection(context: Context, private val listener: Listener) {
    enum class Module(val id: Int, val updates: List<Int>) {
        MAIN(0, listOf(UPDATE_APP_ID)),
        RADIO(1, listOf(UPDATE_FREQUENCY, UPDATE_CHANNEL, UPDATE_CHANNEL_NAME, UPDATE_STATION_NAME)),
        BLUETOOTH(2, listOf(UPDATE_PHONE_NAME, UPDATE_PHONE_NUMBER, UPDATE_PHONE_STATE, UPDATE_BT_TITLE)),
        SOUND(4, listOf(UPDATE_VOLUME)),
        CANBUS(7, listOf(SyuCanbusConnection.UPDATE_CANBUS_ID, SyuCanbusConnection.UPDATE_RAW_FRAME)),
    }

    interface Listener {
        fun onUpdate(module: Module, code: Int, ints: IntArray?, strings: Array<String?>?)
    }

    /** Each module counts by itself: without the radio's, say, everything else still works. */
    private val link = SyuLink(
        context, "SyuCar", Module.entries.associate { it.id to it.updates },
        needsAll = false, withStrings = true,
    ) { id, code, ints, strings ->
        listener.onUpdate(Module.entries.first { it.id == id }, code, ints, strings)
    }

    /** False if there is no head unit service to bind to. */
    fun connect(): Boolean = link.connect()

    fun disconnect() = link.disconnect()

    /** Hands one tunnel command to the canbox; false while there is no connection. */
    fun send(command: CanboxProtocol.Command): Boolean =
        link.send(Module.CANBUS.id, CanboxProtocol.MODULE_COMMAND, command.op, command.value)

    companion object {
        const val UPDATE_APP_ID = 0
        const val UPDATE_FREQUENCY = 1
        const val UPDATE_CHANNEL = 3
        /** Names of the stored stations: ints [channel], strs [name]. */
        const val UPDATE_CHANNEL_NAME = 14
        /** The RDS name of the station that is playing. */
        const val UPDATE_STATION_NAME = 26
        /** Title of the track a phone plays over Bluetooth. */
        const val UPDATE_BT_TITLE = 0
        const val UPDATE_PHONE_NAME = 7
        const val UPDATE_PHONE_NUMBER = 8
        const val UPDATE_PHONE_STATE = 9
        const val UPDATE_VOLUME = 2
    }
}
