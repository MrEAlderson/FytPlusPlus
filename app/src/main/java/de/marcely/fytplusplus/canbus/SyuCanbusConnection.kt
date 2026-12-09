package de.marcely.fytplusplus.canbus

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
 * Taps the frames the canbox sends to the head unit, through the FYT MCU service (com.syu.ms).
 *
 * How it works (from the decompiled com.syu.ms):
 * - com.syu.ms exports `com.syu.ms.toolkit` (no permission). Its binder is `com.syu.ipc.IRemoteToolkit`;
 *   transaction 1 (int moduleId) returns a `com.syu.ipc.IRemoteModule`. Module 7 is the canbus module.
 * - Registering a `com.syu.ipc.IModuleCallback` for update code [UPDATE_RAW_FRAME] (1019) turns on ms's
 *   raw forwarding: every canbox frame the MCU delivers (MCU packet type 0xE3) is then also sent to the
 *   callback as ints `[len, cmd, data...]`. ms never turns that forwarding off again until it restarts.
 * - Registering for [UPDATE_CANBUS_ID] (1000) answers right away with the canbus ID set in the head unit
 *   (car << 16 | protocol), and again whenever it changes.
 *
 * Only the canbox → head unit direction is visible. What the head unit sends to the canbox is not echoed.
 */
class SyuCanbusConnection(
    context: Context,
    private val onFrame: (IntArray) -> Unit,
) {
    enum class State { DISCONNECTED, CONNECTING, CONNECTED, NOT_AVAILABLE, FAILED }

    private val appContext = context.applicationContext
    private val _state = MutableStateFlow(State.DISCONNECTED)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _canbusId = MutableStateFlow<Int?>(null)
    /** The canbus ID selected in the head unit's settings; null until com.syu.ms reported it. */
    val canbusId: StateFlow<Int?> = _canbusId.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private var bound = false
    private var module: IBinder? = null

    private val deathRecipient = IBinder.DeathRecipient {
        Log.w(TAG, "com.syu.ms died")
        module = null
        _state.value = State.CONNECTING
        // The binding stays; onServiceConnected fires again once ms is back.
    }

    /** The IModuleCallback implementation ms calls into (oneway, on a binder thread). */
    private val callback = object : Binder() {
        init {
            attachInterface(null, CALLBACK_DESCRIPTOR)
        }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(CALLBACK_DESCRIPTOR)
            val updateCode = data.readInt()
            val ints = data.createIntArray()
            // floats and strings follow; not used for raw frames.
            // A chunk can be a single byte: the tail of a split frame (see FrameAssembler).
            // Registering answers once with [0] (the current "value"); the assembler drops that.
            when {
                updateCode == UPDATE_RAW_FRAME && ints != null && ints.isNotEmpty() ->
                    onFrame(IntArray(ints.size) { ints[it] and 0xFF })
                updateCode == UPDATE_CANBUS_ID && ints != null && ints.isNotEmpty() ->
                    _canbusId.value = ints[0]
            }
            return true
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            try {
                val canbus = getModule(service, MODULE_CANBUS)
                    ?: throw IllegalStateException("com.syu.ms returned no canbus module")
                canbus.linkToDeath(deathRecipient, 0)
                register(canbus, UPDATE_CANBUS_ID, true)
                register(canbus, UPDATE_RAW_FRAME, true)
                module = canbus
                _error.value = null
                _state.value = State.CONNECTED
            } catch (e: Exception) {
                Log.e(TAG, "Connecting to the canbus module failed", e)
                _error.value = e.message ?: e.javaClass.simpleName
                _state.value = State.FAILED
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            module = null
            _state.value = State.CONNECTING
        }
    }

    fun connect() {
        if (bound) return
        _state.value = State.CONNECTING
        val intent = Intent(ACTION_TOOLKIT).setPackage(MS_PACKAGE)
        bound = try {
            appContext.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        } catch (e: SecurityException) {
            _error.value = e.message
            false
        }
        if (!bound) {
            _state.value = State.NOT_AVAILABLE
            // The docs ask for unbindService even after a failed bindService; it may also throw.
            try {
                appContext.unbindService(serviceConnection)
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    fun disconnect() {
        module?.let {
            try {
                register(it, UPDATE_RAW_FRAME, false)
                register(it, UPDATE_CANBUS_ID, false)
                it.unlinkToDeath(deathRecipient, 0)
            } catch (_: Exception) {
                // ms already gone
            }
        }
        module = null
        if (bound) {
            appContext.unbindService(serviceConnection)
            bound = false
        }
        _state.value = State.DISCONNECTED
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
    private fun register(canbus: IBinder, updateCode: Int, register: Boolean) {
        val data = Parcel.obtain()
        try {
            data.writeInterfaceToken(MODULE_DESCRIPTOR)
            data.writeStrongBinder(callback)
            data.writeInt(updateCode)
            if (register) data.writeInt(1)
            canbus.transact(if (register) TX_REGISTER else TX_UNREGISTER, data, null, IBinder.FLAG_ONEWAY)
        } finally {
            data.recycle()
        }
    }

    companion object {
        private const val TAG = "SyuCanbus"
        const val MS_PACKAGE = "com.syu.ms"
        private const val ACTION_TOOLKIT = "com.syu.ms.toolkit"
        private const val TOOLKIT_DESCRIPTOR = "com.syu.ipc.IRemoteToolkit"
        private const val MODULE_DESCRIPTOR = "com.syu.ipc.IRemoteModule"
        private const val CALLBACK_DESCRIPTOR = "com.syu.ipc.IModuleCallback"
        private const val MODULE_CANBUS = 7
        private const val TX_REGISTER = IBinder.FIRST_CALL_TRANSACTION + 2
        private const val TX_UNREGISTER = IBinder.FIRST_CALL_TRANSACTION + 3
        const val UPDATE_RAW_FRAME = 1019
        const val UPDATE_CANBUS_ID = 1000
    }
}
