package de.marcely.fytplusplus.deepsleep

import android.annotation.SuppressLint
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.util.Log
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Modifier

/**
 * Runs inside `com.syu.ms`. When that service starts, it takes a wake lock (tag [LOCK_TAG], kept in a static
 * field of its Application class) and never releases it, so the processor stays awake for as long as the car
 * is parked. This releases the lock once the unit is asleep, and takes it back as soon as the display is on.
 *
 * Nothing is hooked: only that one lock is touched, and only while parked. So it can't disturb the start
 * of the unit. The lock is found by its type and tag, not by the firmware's (obfuscated) names.
 *
 * Off unless switched on in Settings > Developer, which sets [PROP_ENABLED] as root; read again every time.
 */
object DeepSleepHook {
    private const val TAG = "FytPPDeepSleep"
    private const val PACKAGE = "com.syu.ms"
    private const val LOCK_TAG = "WAKE_LOCK"

    /** "1" = on. */
    const val PROP_ENABLED = "persist.fyt.deep_sleep"

    /** A [HookStatus]; gone after a restart of the unit. */
    const val PROP_STATUS = "sys.fyt.deep_sleep_state"

    /**
     * Set to "yes" by the firmware's own power manager when it goes to sleep, "false" on waking up. That is part of
     * every display-off (`PowerGroup.sleepLocked`) and comes before it, so looking once after
     * [RELEASE_DELAY_MS] is enough.
     */
    private const val PROP_ASLEEP = "sys.fyt.sleep"

    /** The firmware switches off USB, GPS, Bluetooth and Wi-Fi when it goes to sleep; let it finish. */
    private const val RELEASE_DELAY_MS = 60_000L

    private const val FIND_ATTEMPTS = 120
    private const val FIND_INTERVAL_MS = 1_000L

    fun onModuleLoaded(module: XposedModule, processName: String) {
        if (processName != PACKAGE) return
        // This is the firmware's own process, which runs the head unit: nothing may escape and end it.
        Thread {
            try {
                install(module)
            } catch (t: Throwable) {
                module.log(Log.WARN, TAG, "Not installed: $t")
            }
        }.apply { isDaemon = true; name = "FytPPDeepSleepInstall" }.start()
    }

    private fun install(module: XposedModule) {
        repeat(FIND_ATTEMPTS) {
            val app = currentApplication()
            val lock = app?.let(::findLock)
            if (lock != null) {
                watch(module, app, lock)
                return
            }
            Thread.sleep(FIND_INTERVAL_MS)
        }
        module.log(Log.WARN, TAG, "This firmware doesn't hold the lock")
        setProperty(PROP_STATUS, HookStatus(HookState.NO_LOCK, 0).toString())
    }

    private fun currentApplication(): Application? = try {
        Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null) as? Application
    } catch (_: Throwable) {
        null
    }

    private fun findLock(app: Application): PowerManager.WakeLock? = app.javaClass.declaredFields
        .filter { Modifier.isStatic(it.modifiers) && it.type == PowerManager.WakeLock::class.java }
        .mapNotNull { field ->
            field.isAccessible = true
            field.get(null) as? PowerManager.WakeLock
        }
        .firstOrNull { it.isHeld && tagOf(it) == LOCK_TAG }

    @SuppressLint("SoonBlockedPrivateApi", "DiscouragedPrivateApi")
    private fun tagOf(lock: PowerManager.WakeLock): String? = try {
        PowerManager.WakeLock::class.java.getDeclaredField("mTag").apply { isAccessible = true }.get(lock) as? String
    } catch (_: Throwable) {
        null
    }

    private fun watch(module: XposedModule, app: Application, lock: PowerManager.WakeLock) {
        val power = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        val keeper = LockKeeper(
            lock = object : HeldLock {
                override val isHeld get() = lock.isHeld
                // The firmware's own lock, held without a limit by design.
                @SuppressLint("WakelockTimeout")
                override fun acquire() = lock.acquire()
                override fun release() = lock.release()
            },
            isEnabled = { getProperty(PROP_ENABLED) == "1" },
            isParked = { !power.isInteractive && getProperty(PROP_ASLEEP) == "yes" },
            report = {
                module.log(Log.INFO, TAG, "Lock $it")
                setProperty(PROP_STATUS, it.toString())
            }
        )
        val handler = Handler(HandlerThread("FytPPDeepSleep").apply { start() }.looper)
        fun guarded(action: () -> Unit) = Runnable {
            try {
                action()
            } catch (t: Throwable) {
                module.log(Log.WARN, TAG, "Failed: $t")
            }
        }
        val release = guarded(keeper::onParked)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                // Not always the real display: SoundChip.reload() tells com.syu.ms the same to reset the chip.
                handler.removeCallbacks(release)
                if (intent.action == Intent.ACTION_SCREEN_ON) {
                    guarded(keeper::onAwake).run()
                } else {
                    handler.postDelayed(release, RELEASE_DELAY_MS)
                }
            }
        }
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            addAction(Intent.ACTION_SCREEN_ON)
            // Ahead of everybody else who reacts to the display.
            priority = IntentFilter.SYSTEM_HIGH_PRIORITY - 1
        }
        app.registerReceiver(receiver, filter, null, handler)
        handler.post(guarded(keeper::start))
        // com.syu.ms was restarted while the unit is parked.
        if (!power.isInteractive) handler.postDelayed(release, RELEASE_DELAY_MS)
    }

    private val properties by lazy { Class.forName("android.os.SystemProperties") }

    private fun getProperty(name: String): String = try {
        properties.getMethod("get", String::class.java, String::class.java).invoke(null, name, "") as String
    } catch (_: Throwable) {
        ""
    }

    private fun setProperty(name: String, value: String) {
        try {
            properties.getMethod("set", String::class.java, String::class.java).invoke(null, name, value)
        } catch (_: Throwable) {
            // Only the display in FYT++ depends on it.
        }
    }
}
