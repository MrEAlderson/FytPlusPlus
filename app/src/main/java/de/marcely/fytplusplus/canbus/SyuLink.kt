package de.marcely.fytplusplus.canbus

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Parcel
import android.util.Log

/**
 * The connection to FYT's MCU service (`com.syu.ms`) that all the Syu...Connection classes share. Binding
 * `com.syu.ms.toolkit` needs no permission. See [SyuCanbusConnection] for the protocol.
 *
 * Asking the service for a module waits for its answer, which can take long while the unit boots. That
 * happens on a thread of its own, never on the caller's or the main thread. All methods can be called from
 * any thread.
 *
 * @param modules the update codes to register for, by module id
 * @param needsAll register for nothing until every module is there; otherwise each counts by itself
 * @param withStrings also hand over the texts of an update
 * @param onUpdate called on a binder thread; every module numbers its updates from 0
 * @param onStatus called with the link locked: must not block or call back into it
 */
class SyuLink(
    context: Context,
    private val tag: String,
    private val modules: Map<Int, List<Int>>,
    private val needsAll: Boolean = true,
    private val withStrings: Boolean = false,
    private val onStatus: (Status, error: String?) -> Unit = { _, _ -> },
    private val onUpdate: (module: Int, code: Int, ints: IntArray?, strings: Array<String?>?) -> Unit,
) {
    enum class Status { DISCONNECTED, CONNECTING, CONNECTED, NOT_AVAILABLE, FAILED }

    private val appContext = context.applicationContext

    // Guarded by this.
    private var bound = false
    /** Goes up whenever the service comes, goes or is given up: work begun for an earlier one is void. */
    private var session = 0

    /** Between [connect] and [disconnect]. */
    @Volatile
    private var isWanted = false

    /** The modules registered with, by id. Replaced, never changed. */
    @Volatile
    private var registered: Map<Int, IBinder> = emptyMap()

    /** The IModuleCallback implementations ms calls into (oneway). */
    private val callbacks: Map<Int, Binder> = modules.keys.associateWith(::callback)

    private fun callback(module: Int) = object : Binder() {
        init {
            attachInterface(null, CALLBACK_DESCRIPTOR)
        }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(CALLBACK_DESCRIPTOR)
            // One that was still on its way when the link was closed.
            if (!isWanted) return true
            val updateCode = data.readInt()
            val ints = data.createIntArray()
            var strings: Array<String?>? = null
            if (withStrings) {
                data.createFloatArray()
                strings = data.createStringArray()
            }
            onUpdate(module, updateCode, ints, strings)
            return true
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            val current = synchronized(this@SyuLink) {
                if (!bound) return
                registered = emptyMap()
                ++session
            }
            worker.post { open(service, current, emptyMap(), attempt = 0) }
        }

        // The binding stays; onServiceConnected comes again once ms is back.
        override fun onServiceDisconnected(name: ComponentName) = onLost()

        override fun onBindingDied(name: ComponentName) {
            onLost()
            // This one never comes back by itself.
            val current = synchronized(this@SyuLink) { session }
            worker.postDelayed({ rebind(current) }, REBIND_MS)
        }
    }

    private fun onLost(): Unit = synchronized(this) {
        if (!bound) return
        session++
        registered = emptyMap()
        onStatus(Status.CONNECTING, null)
    }

    /** False if there is no head unit service to bind to. */
    @Synchronized
    fun connect(): Boolean {
        if (bound) return true
        isWanted = true
        onStatus(Status.CONNECTING, null)
        var error: String? = null
        bound = try {
            appContext.bindService(
                Intent(ACTION_TOOLKIT).setPackage(MS_PACKAGE), serviceConnection, Context.BIND_AUTO_CREATE
            )
        } catch (e: SecurityException) {
            error = e.message
            false
        }
        if (!bound) {
            // The docs ask for this even after a failed bindService.
            unbind()
            onStatus(Status.NOT_AVAILABLE, error)
        }
        return bound
    }

    @Synchronized
    fun disconnect() {
        isWanted = false
        session++
        registered.forEach { (id, binder) -> modules.getValue(id).forEach { code -> tryRegister(binder, id, code, false) } }
        registered = emptyMap()
        if (bound) unbind()
        bound = false
        onStatus(Status.DISCONNECTED, null)
    }

    /** Sends a command (IRemoteModule.cmd, oneway); false while there is no connection. */
    fun send(module: Int, code: Int, vararg ints: Int): Boolean {
        val binder = registered[module] ?: return false
        val data = Parcel.obtain()
        return try {
            data.writeInterfaceToken(MODULE_DESCRIPTOR)
            data.writeInt(code)
            data.writeIntArray(ints)
            data.writeFloatArray(null)
            data.writeStringArray(null)
            binder.transact(TX_COMMAND, data, null, IBinder.FLAG_ONEWAY)
        } catch (e: Exception) {
            Log.w(tag, "Command $code failed", e)
            false
        } finally {
            data.recycle()
        }
    }

    /** On [worker]. Asks for the modules that aren't [found] yet, and again a bit later if one doesn't come. */
    private fun open(service: IBinder, current: Int, found: Map<Int, IBinder>, attempt: Int) {
        val all = LinkedHashMap(found)
        var error: String? = null
        for (id in modules.keys) {
            if (id in all) continue
            if (!isCurrent(current)) return
            try {
                val module = getModule(service, id)
                if (module != null) all[id] = module else error = "com.syu.ms returned no module $id"
            } catch (e: Exception) {
                Log.w(tag, "Asking for module $id failed", e)
                error = e.message ?: e.javaClass.simpleName
            }
        }
        val isComplete = all.size == modules.size
        synchronized(this) {
            if (session != current) return
            if (isComplete || !needsAll) {
                val added = all.filterKeys { it !in registered }
                // First of all: ms answers a registration at once, and a listener may answer with a command.
                registered = registered + added
                val broken = added.filterNot { (id, binder) -> modules.getValue(id).all { tryRegister(binder, id, it, true) } }
                if (broken.isNotEmpty()) {
                    registered = registered - broken.keys
                    error = "Registering with com.syu.ms failed"
                }
            }
            if (registered.size == modules.size) onStatus(Status.CONNECTED, null) else onStatus(Status.FAILED, error)
            if (registered.size == modules.size) return
        }
        val delay = RETRY_DELAYS_MS.getOrNull(attempt)
        if (delay == null) {
            Log.w(tag, "Giving up on part of com.syu.ms: $error")
            return
        }
        // Only what works is kept: a module that refused is asked for anew.
        val kept = if (needsAll && !isComplete) all else synchronized(this) { registered }
        worker.postDelayed({ open(service, current, kept, attempt + 1) }, delay)
    }

    @Synchronized
    private fun isCurrent(current: Int) = session == current

    @Synchronized
    private fun rebind(current: Int) {
        if (!isWanted || session != current) return
        if (bound) unbind()
        bound = false
        session++
        if (connect()) return
        val next = session
        worker.postDelayed({ rebind(next) }, REBIND_MS)
    }

    private fun unbind() {
        try {
            appContext.unbindService(serviceConnection)
        } catch (_: IllegalArgumentException) {
            // Never bound, or already gone.
        }
    }

    /** IRemoteToolkit.getRemoteModule(id). Waits for the answer. */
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
    private fun tryRegister(binder: IBinder, module: Int, updateCode: Int, register: Boolean): Boolean {
        val data = Parcel.obtain()
        return try {
            data.writeInterfaceToken(MODULE_DESCRIPTOR)
            data.writeStrongBinder(callbacks.getValue(module))
            data.writeInt(updateCode)
            // 1: send the current value right away.
            if (register) data.writeInt(1)
            binder.transact(if (register) TX_REGISTER else TX_UNREGISTER, data, null, IBinder.FLAG_ONEWAY)
            true
        } catch (e: Exception) {
            // Expected on the way out: ms may be gone already.
            if (register) Log.w(tag, "Registering for update $updateCode of module $module failed", e)
            false
        } finally {
            data.recycle()
        }
    }

    companion object {
        const val MS_PACKAGE = "com.syu.ms"

        /** False only if the firmware's service certainly isn't there: then nothing of [SyuLink] can ever work. */
        fun isInstalled(context: Context): Boolean = try {
            context.packageManager.getPackageInfo(MS_PACKAGE, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        } catch (_: Exception) {
            true
        }
        private const val ACTION_TOOLKIT = "com.syu.ms.toolkit"
        private const val TOOLKIT_DESCRIPTOR = "com.syu.ipc.IRemoteToolkit"
        private const val MODULE_DESCRIPTOR = "com.syu.ipc.IRemoteModule"
        private const val CALLBACK_DESCRIPTOR = "com.syu.ipc.IModuleCallback"
        private const val TX_COMMAND = IBinder.FIRST_CALL_TRANSACTION
        private const val TX_REGISTER = IBinder.FIRST_CALL_TRANSACTION + 2
        private const val TX_UNREGISTER = IBinder.FIRST_CALL_TRANSACTION + 3

        private const val REBIND_MS = 5_000L

        /** While the unit boots, ms can be there before its modules. A firmware may also lack one for good. */
        private val RETRY_DELAYS_MS = listOf(1_000L, 2_000L, 5_000L, 10_000L, 30_000L)

        /** One for all links: they all wait for the same service. */
        private val worker by lazy { Handler(HandlerThread("syu-link").apply { start() }.looper) }
    }
}
