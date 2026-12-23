package de.marcely.fytplusplus.smoothvolume

import android.annotation.SuppressLint
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.SystemClock
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Runs inside `com.syu.ms` and lets FYT++ add fractions of a knob step to the volume, which the firmware's
 * commands can't. The volume the unit shows and stores stays what the user chose.
 *
 * On every change of the volume, the driver of the AK7739 sound chip (`module.sound.C7739...`) writes two
 * levels in dB, each with a method of its own that takes one double. Those are hooked, see [VolumeOutputs]. The
 * firmware's own speed compensation works the same way, a bit further up. All method names are obfuscated and
 * differ between firmware versions, so they are found by their shape; if that is not exactly as expected,
 * nothing is touched and FYT++ keeps turning the volume in whole steps.
 *
 * Nothing is hooked until FYT++ asks, or from the start with [PROP_ENABLED]. When FYT++ dies, what was
 * added fades out.
 */
object SmoothVolumeHook {
    private const val TAG = "FytPPSmoothVolume"
    private const val PACKAGE = "com.syu.ms"

    /**
     * "1" = hook as soon as com.syu.ms starts, to see the volume it sets then. Without it, everything waits for the
     * next change of the volume.
     */
    const val PROP_ENABLED = "persist.fyt.smooth_volume"

    private const val DRIVER_BASE = "module.sound.AudioDevice"
    private val DRIVERS = listOf("C7739_48", "C7739", "C7739_QC", "C7739CH8").map { "module.sound.$it" }

    private const val FIND_ATTEMPTS = 240
    private const val FIND_INTERVAL_MS = 250L

    fun onModuleLoaded(module: XposedModule, processName: String) {
        if (processName != PACKAGE) return
        // This is the firmware's own process, which runs the head unit: nothing may escape and end it.
        Thread {
            try {
                repeat(FIND_ATTEMPTS) {
                    val app = currentApplication()
                    if (app != null) {
                        Session(module, app).start()
                        return@Thread
                    }
                    Thread.sleep(FIND_INTERVAL_MS)
                }
            } catch (t: Throwable) {
                module.log(Log.WARN, TAG, "Not installed: $t")
            }
        }.apply { isDaemon = true; name = "FytPPSmoothVolumeInstall" }.start()
    }

    private fun currentApplication(): Application? = try {
        Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null) as? Application
    } catch (_: Throwable) {
        null
    }

    private fun isEnabled(): Boolean = try {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java, String::class.java)
            .invoke(null, PROP_ENABLED, "") == "1"
    } catch (_: Throwable) {
        false
    }

    /** The two methods of a driver class that write a level; null unless there are exactly two. */
    internal fun findOutputs(driver: Class<*>): List<Method>? = driver.declaredMethods.filter {
        it.returnType == Void.TYPE && it.parameterTypes.contentEquals(arrayOf(Double::class.javaPrimitiveType)) &&
            Modifier.isPublic(it.modifiers) && !Modifier.isStatic(it.modifiers) && !it.isSynthetic
    }.takeIf { it.size == VolumeOutputs.COUNT }?.sortedBy { it.name }

    /** The static field with the table of levels. It is filled late, so it is looked for by its content. */
    internal fun findTable(base: Class<*>): Field? = base.declaredFields
        .filter { Modifier.isStatic(it.modifiers) && it.type == IntArray::class.java }
        .singleOrNull {
            it.isAccessible = true
            (it.get(null) as? IntArray)?.let(VolumeOutputs::isTable) == true
        }

    /** A driver object and the levels it was given. Guarded by [device], which the driver itself locks for writing. */
    private class Driver(val device: Any, val methods: List<Method>, val outputs: VolumeOutputs)

    private class Session(private val module: XposedModule, private val app: Application) {
        private val handler = Handler(HandlerThread(TAG).apply { start() }.looper, ::onMessage)
        private val messenger = Messenger(handler)
        private val glide = VolumeGlide()

        /** Null: not tried yet. */
        private var isHooked: Boolean? = null
        private lateinit var base: Class<*>
        private var tableField: Field? = null
        @Volatile private var driver: Driver? = null

        private var client: Messenger? = null
        private var reported: SmoothState? = null
        private val onClientDied = IBinder.DeathRecipient { handler.post { onClientGone() } }

        @SuppressLint("UnspecifiedRegisterReceiverFlag")
        fun start() {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = guarded {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra<Messenger>(SmoothVolumeLink.EXTRA_CLIENT)?.let(::onClient)
                }
            }
            val filter = IntentFilter(SmoothVolumeLink.ACTION)
            // Only FYT++ itself holds the permission.
            if (Build.VERSION.SDK_INT >= 33) {
                app.registerReceiver(receiver, filter, SmoothVolumeLink.PERMISSION, handler, Context.RECEIVER_EXPORTED)
            } else {
                app.registerReceiver(receiver, filter, SmoothVolumeLink.PERMISSION, handler)
            }
            if (isEnabled()) handler.post { guarded(::hook) }
        }

        private fun guarded(action: () -> Unit) {
            try {
                action()
            } catch (t: Throwable) {
                module.log(Log.WARN, TAG, "Failed: $t")
            }
        }

        private fun onClient(messenger: Messenger) {
            client?.binder?.unlinkToDeath(onClientDied, 0)
            client = messenger
            reported = null
            messenger.binder.linkToDeath(onClientDied, 0)
            guarded(::hook)
            report()
        }

        private fun onClientGone() {
            client = null
            setTarget(0f)
        }

        private fun onMessage(message: Message): Boolean {
            if (message.what == SmoothVolumeLink.MSG_STEPS) guarded { setTarget(message.arg1 / SmoothVolumeLink.STEPS_SCALE) }
            return true
        }

        private fun setTarget(steps: Float) {
            glide.target = steps.coerceIn(0f, SmoothVolumeLink.MAX_STEPS)
            handler.removeCallbacks(tick)
            handler.post(tick)
        }

        private fun hook() {
            if (isHooked != null) return
            isHooked = false
            val loader = app.classLoader
            base = loader.loadClass(DRIVER_BASE)
            // Everything is looked up before anything is hooked.
            val found = DRIVERS.mapNotNull { name ->
                val type = try {
                    loader.loadClass(name)
                } catch (_: ClassNotFoundException) {
                    return@mapNotNull null
                }
                if (base.isAssignableFrom(type)) findOutputs(type) else null
            }
            found.forEach { methods ->
                methods.forEachIndexed { output, method ->
                    module.hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                        onWrite(chain, methods, output)
                    }
                }
            }
            isHooked = found.isNotEmpty()
            module.log(Log.INFO, TAG, "Hooked: " + found.joinToString { list -> "${list[0].declaringClass.simpleName} ${list.map { it.name }}" })
        }

        /** On whatever thread the firmware sets the volume, and on ours from [tick]. */
        private fun onWrite(chain: XposedInterface.Chain, methods: List<Method>, output: Int): Any? {
            val device = chain.thisObject ?: return chain.proceed()
            val db = chain.args[0] as? Double ?: return chain.proceed()
            synchronized(device) {
                var current = driver
                if (current?.device !== device) {
                    current = Driver(device, methods, VolumeOutputs(::table))
                    driver = current
                }
                val level = current.outputs.onWrite(output, db, SystemClock.elapsedRealtime())
                if (!current.outputs.isReady) {
                    handler.removeCallbacks(decide)
                    handler.postDelayed(decide, VolumeOutputs.SETTLE_MS + 50)
                }
                return if (level == db) chain.proceed() else chain.proceed(arrayOf<Any>(level))
            }
        }

        private fun table(): IntArray? = tableField?.get(null) as? IntArray

        private val decide = Runnable {
            guarded {
                val current = driver ?: return@guarded
                if (tableField == null) tableField = findTable(base)
                synchronized(current.device) { current.outputs.decide(SystemClock.elapsedRealtime()) }
                report()
                if (current.outputs.isReady) handler.post(tick)
            }
        }

        private val tick: Runnable = object : Runnable {
            override fun run() = guarded {
                val current = driver
                if (current == null || !current.outputs.isReady) return@guarded
                glide.advance()
                synchronized(current.device) {
                    current.outputs.steps = glide.steps
                    current.methods.forEachIndexed { output, method ->
                        // Through the hook, which adds the steps.
                        if (current.outputs.isDue(output)) method.invoke(current.device, current.outputs.wanted(output))
                    }
                }
                if (glide.isMoving) handler.postDelayed(this, VolumeGlide.TICK_MS)
            }
        }

        private fun report() {
            val state = when {
                isHooked != true -> SmoothState.UNSUPPORTED
                driver?.outputs?.isReady != true -> SmoothState.WAITING
                tableField == null -> SmoothState.UNSUPPORTED
                else -> SmoothState.ACTIVE
            }
            if (state == reported) return
            reported = state
            module.log(Log.INFO, TAG, "State $state")
            client?.send(Message.obtain(null, SmoothVolumeLink.MSG_STATE, state.ordinal, 0).apply { replyTo = messenger })
        }
    }
}
