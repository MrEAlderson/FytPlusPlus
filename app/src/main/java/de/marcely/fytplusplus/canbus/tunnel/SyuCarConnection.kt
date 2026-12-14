package de.marcely.fytplusplus.canbus.tunnel

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import de.marcely.fytplusplus.canbus.SyuCanbusConnection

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

    private val appContext = context.applicationContext
    private var bound = false

    @Volatile
    private var canbus: IBinder? = null
    private val connected = mutableMapOf<Module, IBinder>()

    /** Every module numbers its updates from 0, so each needs a callback of its own. */
    private val callbacks = Module.entries.associateWith { module ->
        object : Binder() {
            init {
                attachInterface(null, CALLBACK_DESCRIPTOR)
            }

            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code != IBinder.FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
                data.enforceInterface(CALLBACK_DESCRIPTOR)
                val updateCode = data.readInt()
                val ints = data.createIntArray()
                data.createFloatArray()
                listener.onUpdate(module, updateCode, ints, data.createStringArray())
                return true
            }
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            for (module in Module.entries) {
                try {
                    val binder = getModule(service, module.id) ?: continue
                    connected[module] = binder
                    module.updates.forEach { register(binder, module, it, true) }
                    if (module == Module.CANBUS) canbus = binder
                } catch (e: Exception) {
                    Log.e(TAG, "Connecting to module $module failed", e)
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            canbus = null
            connected.clear()
        }
    }

    /** False if there is no head unit service to bind to. */
    fun connect(): Boolean {
        if (bound) return true
        val intent = Intent(ACTION_TOOLKIT).setPackage(SyuCanbusConnection.MS_PACKAGE)
        bound = try {
            appContext.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        } catch (e: SecurityException) {
            false
        }
        return bound
    }

    fun disconnect() {
        try {
            connected.forEach { (module, binder) -> module.updates.forEach { register(binder, module, it, false) } }
        } catch (_: Exception) {
            // ms already gone
        }
        canbus = null
        connected.clear()
        if (bound) {
            try {
                appContext.unbindService(serviceConnection)
            } catch (_: IllegalArgumentException) {
            }
            bound = false
        }
    }

    /** Hands one tunnel command to the canbox; false while there is no connection. */
    fun send(command: CanboxProtocol.Command): Boolean {
        val module = canbus ?: return false
        val data = Parcel.obtain()
        return try {
            data.writeInterfaceToken(MODULE_DESCRIPTOR)
            data.writeInt(CanboxProtocol.MODULE_COMMAND)
            data.writeIntArray(intArrayOf(command.op, command.value))
            data.writeFloatArray(null)
            data.writeStringArray(null)
            // IRemoteModule.cmd (1), oneway.
            module.transact(IBinder.FIRST_CALL_TRANSACTION, data, null, IBinder.FLAG_ONEWAY)
        } catch (e: Exception) {
            Log.w(TAG, "Command failed", e)
            false
        } finally {
            data.recycle()
        }
    }

    private fun getModule(toolkit: IBinder, moduleId: Int): IBinder? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(TOOLKIT_DESCRIPTOR)
            data.writeInt(moduleId)
            toolkit.transact(IBinder.FIRST_CALL_TRANSACTION, data, reply, 0)
            reply.readException()
            return reply.readStrongBinder()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    /** IRemoteModule.register (3) / unregister (4), both oneway. */
    private fun register(binder: IBinder, module: Module, updateCode: Int, register: Boolean) {
        val data = Parcel.obtain()
        try {
            data.writeInterfaceToken(MODULE_DESCRIPTOR)
            data.writeStrongBinder(callbacks.getValue(module))
            data.writeInt(updateCode)
            // 1: send the current value right away.
            if (register) data.writeInt(1)
            val transaction = IBinder.FIRST_CALL_TRANSACTION + if (register) 2 else 3
            binder.transact(transaction, data, null, IBinder.FLAG_ONEWAY)
        } finally {
            data.recycle()
        }
    }

    companion object {
        private const val TAG = "SyuCar"
        private const val ACTION_TOOLKIT = "com.syu.ms.toolkit"
        private const val TOOLKIT_DESCRIPTOR = "com.syu.ipc.IRemoteToolkit"
        private const val MODULE_DESCRIPTOR = "com.syu.ipc.IRemoteModule"
        private const val CALLBACK_DESCRIPTOR = "com.syu.ipc.IModuleCallback"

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
