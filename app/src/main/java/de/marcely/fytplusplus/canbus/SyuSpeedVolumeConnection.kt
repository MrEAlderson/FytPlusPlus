package de.marcely.fytplusplus.canbus

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.util.Log

/**
 * What speed dependent volume needs from FYT's `com.syu.ms`:
 * - module 0 (main), update 101: the speed in km/h, from GPS or from the car, as ms itself uses it;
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

    private val appContext = context.applicationContext
    private var bound = false

    @Volatile
    private var main: IBinder? = null

    @Volatile
    private var sound: IBinder? = null

    /** Both modules number their updates from 0, so each needs a callback of its own. */
    private fun callback(onUpdate: (code: Int, value: Int) -> Unit) = object : Binder() {
        init {
            attachInterface(null, CALLBACK_DESCRIPTOR)
        }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != IBinder.FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(CALLBACK_DESCRIPTOR)
            val updateCode = data.readInt()
            data.createIntArray()?.firstOrNull()?.let { onUpdate(updateCode, it) }
            return true
        }
    }

    private val mainCallback = callback { code, value ->
        if (code == UPDATE_SPEED) listener.onSpeed(value)
    }

    private val soundCallback = callback { code, value ->
        when (code) {
            UPDATE_VOLUME -> listener.onVolume(value)
            UPDATE_MUTE -> listener.onMute(value != 0)
            UPDATE_STOCK_LEVEL -> listener.onStockLevel(value)
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            try {
                val soundModule = getModule(service, MODULE_SOUND) ?: return
                val mainModule = getModule(service, MODULE_MAIN) ?: return
                sound = soundModule
                main = mainModule
                SOUND_UPDATES.forEach { register(soundModule, soundCallback, it, true) }
                register(mainModule, mainCallback, UPDATE_SPEED, true)
            } catch (e: Exception) {
                Log.e(TAG, "Connecting to com.syu.ms failed", e)
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            main = null
            sound = null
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
            sound?.let { module -> SOUND_UPDATES.forEach { register(module, soundCallback, it, false) } }
            main?.let { register(it, mainCallback, UPDATE_SPEED, false) }
        } catch (_: Exception) {
            // ms already gone
        }
        main = null
        sound = null
        if (bound) {
            try {
                appContext.unbindService(serviceConnection)
            } catch (_: IllegalArgumentException) {
            }
            bound = false
        }
    }

    fun setVolume(volume: Int) = command(COMMAND_VOLUME, volume)

    fun setStockLevel(level: Int) = command(COMMAND_STOCK_LEVEL, level)

    /** IRemoteModule.cmd (1), oneway. */
    private fun command(code: Int, value: Int) {
        val module = sound ?: return
        val data = Parcel.obtain()
        try {
            data.writeInterfaceToken(MODULE_DESCRIPTOR)
            data.writeInt(code)
            data.writeIntArray(intArrayOf(value))
            data.writeFloatArray(null)
            data.writeStringArray(null)
            module.transact(IBinder.FIRST_CALL_TRANSACTION, data, null, IBinder.FLAG_ONEWAY)
        } catch (e: Exception) {
            Log.w(TAG, "Command $code failed", e)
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
    private fun register(module: IBinder, callback: Binder, updateCode: Int, register: Boolean) {
        val data = Parcel.obtain()
        try {
            data.writeInterfaceToken(MODULE_DESCRIPTOR)
            data.writeStrongBinder(callback)
            data.writeInt(updateCode)
            // 1: send the current value right away.
            if (register) data.writeInt(1)
            val transaction = IBinder.FIRST_CALL_TRANSACTION + if (register) 2 else 3
            module.transact(transaction, data, null, IBinder.FLAG_ONEWAY)
        } finally {
            data.recycle()
        }
    }

    private companion object {
        const val TAG = "SyuSpeedVolume"
        const val ACTION_TOOLKIT = "com.syu.ms.toolkit"
        const val TOOLKIT_DESCRIPTOR = "com.syu.ipc.IRemoteToolkit"
        const val MODULE_DESCRIPTOR = "com.syu.ipc.IRemoteModule"
        const val CALLBACK_DESCRIPTOR = "com.syu.ipc.IModuleCallback"
        const val MODULE_MAIN = 0
        const val MODULE_SOUND = 4
        const val UPDATE_SPEED = 101
        const val UPDATE_VOLUME = 2
        const val UPDATE_MUTE = 3
        const val UPDATE_STOCK_LEVEL = 57
        const val COMMAND_VOLUME = 0
        const val COMMAND_STOCK_LEVEL = 57
        val SOUND_UPDATES = listOf(UPDATE_VOLUME, UPDATE_MUTE, UPDATE_STOCK_LEVEL)
    }
}
