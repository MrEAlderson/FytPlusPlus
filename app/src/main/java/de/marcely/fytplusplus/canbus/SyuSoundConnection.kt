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
 * Reads the head unit's optical/SPDIF output mode from the FYT MCU service (com.syu.ms).
 *
 * The optical mode lives in the **Sound module (4)** under update code **90** — the same value the
 * stock Settings "Optical Type" dialog reads and writes (`setCmd(4, 90, n)` + reboot). Registering an
 * [IModuleCallback][CALLBACK_DESCRIPTOR] for code 90 makes ms answer immediately with the current
 * value as `ints[0]`, and again whenever it changes (which only happens across a reboot, since
 * applying the setting reboots the unit). Values:
 * - 0 = normal (built-in DSP on, with sound effects),
 * - 1 = through the DSP but sound-effects off ("near-source"),
 * - 2 = [full bypass][MODE_FULL_BYPASS] ("bypassing the built-in DSP" entirely).
 *
 * Binding `com.syu.ms.toolkit` needs no permission. Mirrors [SyuCanbusConnection]; the module id and
 * update code are the only real difference.
 */
class SyuSoundConnection(context: Context) {
    private val appContext = context.applicationContext

    private val _opticalMode = MutableStateFlow<Int?>(null)
    /** Current optical/SPDIF mode (0/1/2), or null until ms reports it (or if it can't be reached). */
    val opticalMode: StateFlow<Int?> = _opticalMode.asStateFlow()

    private val _ampVolumeFraction = MutableStateFlow<Float?>(null)
    /**
     * The head unit's main (MCU amp) volume as a 0..1 fraction, or null until ms reports it. The
     * absolute max isn't exposed by the protocol, so it auto-ranges from [DEFAULT_VOL_MAX] upward.
     */
    val ampVolumeFraction: StateFlow<Float?> = _ampVolumeFraction.asStateFlow()

    @Volatile
    private var observedVolMax = DEFAULT_VOL_MAX

    /** The volume range [ampVolumeFraction] is based on. */
    val volumeMax: Int get() = observedVolMax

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
            if (ints != null && ints.isNotEmpty()) {
                when (updateCode) {
                    UPDATE_OPTICAL_TYPE -> _opticalMode.value = ints[0]
                    UPDATE_VOLUME -> {
                        val cur = ints[0]
                        if (cur in 0..1000) {
                            if (cur > observedVolMax) observedVolMax = cur
                            _ampVolumeFraction.value = (cur.toFloat() / observedVolMax).coerceIn(0f, 1f)
                        }
                    }
                }
            }
            return true
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            try {
                val sound = getModule(service, MODULE_SOUND) ?: return
                register(sound, UPDATE_OPTICAL_TYPE, true)
                register(sound, UPDATE_VOLUME, true)
                module = sound
            } catch (e: Exception) {
                Log.e(TAG, "Connecting to the sound module failed", e)
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            module = null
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
                register(it, UPDATE_OPTICAL_TYPE, false)
                register(it, UPDATE_VOLUME, false)
            } catch (_: Exception) {
                // ms already gone
            }
        }
        module = null
        if (bound) {
            try {
                appContext.unbindService(serviceConnection)
            } catch (_: IllegalArgumentException) {
            }
            bound = false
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
    private fun register(module: IBinder, updateCode: Int, register: Boolean) {
        val data = Parcel.obtain()
        try {
            data.writeInterfaceToken(MODULE_DESCRIPTOR)
            data.writeStrongBinder(callback)
            data.writeInt(updateCode)
            if (register) data.writeInt(1)
            module.transact(if (register) TX_REGISTER else TX_UNREGISTER, data, null, IBinder.FLAG_ONEWAY)
        } finally {
            data.recycle()
        }
    }

    companion object {
        private const val TAG = "SyuSound"
        private const val MS_PACKAGE = "com.syu.ms"
        private const val ACTION_TOOLKIT = "com.syu.ms.toolkit"
        private const val TOOLKIT_DESCRIPTOR = "com.syu.ipc.IRemoteToolkit"
        private const val MODULE_DESCRIPTOR = "com.syu.ipc.IRemoteModule"
        private const val CALLBACK_DESCRIPTOR = "com.syu.ipc.IModuleCallback"
        private const val MODULE_SOUND = 4
        private const val TX_REGISTER = IBinder.FIRST_CALL_TRANSACTION + 2
        private const val TX_UNREGISTER = IBinder.FIRST_CALL_TRANSACTION + 3

        /** Sound-module update/command code for the optical output type. */
        const val UPDATE_OPTICAL_TYPE = 90

        /** Sound-module update code for the main (MCU amp) volume — `FinalSound.U_VOL`, confirmed in com.syu.*. */
        const val UPDATE_VOLUME = 2

        /** Starting assumption for the main-volume range (FYT default is 0..40); auto-ranges upward. */
        private const val DEFAULT_VOL_MAX = 40

        /** Optical mode value for "bypass the built-in DSP entirely" — our effects don't reach optical. */
        const val MODE_FULL_BYPASS = 2
    }
}
