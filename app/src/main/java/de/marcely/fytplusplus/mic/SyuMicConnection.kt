package de.marcely.fytplusplus.mic

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Reads and switches the head unit's front/back microphone through the FYT MCU service (com.syu.ms).
 *
 * This is what the stock Settings "Back MIC switch" does (General > Personal settings, hidden when
 * `persist.fyt.settingversion` is 2): it sends **command 172** to the **main module (0)** and ms
 * drives an MCU IO line that selects the microphone input. Registering for update code 172 makes ms
 * answer with the current value, and again after every change. Values (as ms stores them):
 * - 1 = front microphone (the default),
 * - 0 = back microphone (the extra input on the unit's back).
 *
 * On a UIS7870 (platform 6318) ms confirms and stores the change, but recordings sound the same in both
 * positions: the audio HAL always records both mics, one per channel (see [MicMeter]).
 *
 * ms only reacts on some boards (the platform list is in `u0/i.java e3()`); on any other it never
 * answers, so [isBackMic] stays null. Binding `com.syu.ms.toolkit` needs no permission. Mirrors
 * [de.marcely.fytplusplus.canbus.SyuSoundConnection].
 */
class SyuMicConnection(context: Context) {
    private val appContext = context.applicationContext

    private val _isBackMic = MutableStateFlow<Boolean?>(null)
    /** True = back microphone, false = front; null until ms reports it (or if it never does). */
    val isBackMic: StateFlow<Boolean?> = _isBackMic.asStateFlow()

    private val _isConnected = MutableStateFlow(false)
    /** Whether the ms service could be reached. */
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private var bound = false
    private var module: IBinder? = null

    private val callback = object : Binder() {
        init {
            attachInterface(null, CALLBACK_DESCRIPTOR)
        }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != IBinder.FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(CALLBACK_DESCRIPTOR)
            val updateCode = data.readInt()
            val ints = data.createIntArray()
            if (updateCode == UPDATE_MIC && ints != null && ints.isNotEmpty()) {
                _isBackMic.value = ints[0] <= 0
            }
            return true
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            try {
                val main = getModule(service, MODULE_MAIN) ?: return
                register(main, true)
                module = main
                _isConnected.value = true
            } catch (e: Exception) {
                Log.e(TAG, "Connecting to the main module failed", e)
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            module = null
            _isConnected.value = false
        }
    }

    fun connect() {
        if (bound) return
        val intent = Intent(ACTION_TOOLKIT).setPackage(MS_PACKAGE)
        bound = try {
            appContext.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        } catch (e: SecurityException) {
            false
        }
        if (!bound) {
            try {
                appContext.unbindService(serviceConnection)
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    fun disconnect() {
        module?.let {
            try {
                register(it, false)
            } catch (_: Exception) {
                // ms already gone
            }
        }
        module = null
        _isConnected.value = false
        if (bound) {
            try {
                appContext.unbindService(serviceConnection)
            } catch (_: IllegalArgumentException) {
            }
            bound = false
        }
    }

    /** Switches the microphone. Returns false if ms isn't reachable. The new state arrives via [isBackMic]. */
    fun setBackMic(back: Boolean): Boolean {
        val main = module ?: return false
        val data = Parcel.obtain()
        return try {
            // IRemoteModule.cmd (1), oneway.
            data.writeInterfaceToken(MODULE_DESCRIPTOR)
            data.writeInt(UPDATE_MIC)
            data.writeIntArray(intArrayOf(if (back) 0 else 1))
            data.writeFloatArray(null)
            data.writeStringArray(null)
            main.transact(IBinder.FIRST_CALL_TRANSACTION, data, null, IBinder.FLAG_ONEWAY)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Switching the microphone failed", e)
            false
        } finally {
            data.recycle()
        }
    }

    /** IRemoteToolkit.getRemoteModule(id). */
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
    private fun register(module: IBinder, register: Boolean) {
        val data = Parcel.obtain()
        try {
            data.writeInterfaceToken(MODULE_DESCRIPTOR)
            data.writeStrongBinder(callback)
            data.writeInt(UPDATE_MIC)
            if (register) data.writeInt(1)
            module.transact(if (register) TX_REGISTER else TX_UNREGISTER, data, null, IBinder.FLAG_ONEWAY)
        } finally {
            data.recycle()
        }
    }

    companion object {
        private const val TAG = "SyuMic"
        private const val MS_PACKAGE = "com.syu.ms"
        private const val ACTION_TOOLKIT = "com.syu.ms.toolkit"
        private const val TOOLKIT_DESCRIPTOR = "com.syu.ipc.IRemoteToolkit"
        private const val MODULE_DESCRIPTOR = "com.syu.ipc.IRemoteModule"
        private const val CALLBACK_DESCRIPTOR = "com.syu.ipc.IModuleCallback"
        private const val MODULE_MAIN = 0
        private const val TX_REGISTER = IBinder.FIRST_CALL_TRANSACTION + 2
        private const val TX_UNREGISTER = IBinder.FIRST_CALL_TRANSACTION + 3

        /** Main-module command and update code of the front/back microphone switch. */
        const val UPDATE_MIC = 172
    }
}
