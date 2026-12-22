package de.marcely.fytplusplus.canboxupdate

import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.lang.reflect.Field

/**
 * Experimental: makes the firmware's canbox update ("CANBUS UPDATE" screen) keep asking.
 *
 * `com.syu.ms` (class `m0.r`/`m0.s`, protocol 447) asks the canbox to enter its upgrade mode from a
 * 1 s timer: three requests, then on the fourth tick a reset of the canbox through the MCU, and again.
 * So every request reaches the canbox 1-3 s after a reset, and the next reset kills the attempt. This
 * skips every reset but the first one (made when START is confirmed): the request goes out on every tick.
 *
 * Also stops the updater from restarting by itself after a failure: the canbox stays in its upgrade mode
 * and keeps announcing "ready" (0x69 .. 0x01), and the firmware starts the whole transfer again on each
 * one. After the canbox reported a failure (0x69 .. 0x84) those announcements are ignored until START
 * is pressed again.
 *
 * Only touches the timer callback and the canbox's replies, which only matter during an update. Does nothing (and logs why) when the
 * firmware isn't the version the names below were read from (26.1113D).
 *
 * Off unless the user turned it on in Settings > Developer: that sets [PROP_ENABLED] (written by the app as root,
 * read here on every call, so it takes effect without restarting the head unit).
 */
object CanboxUpdateRetryHook {
    private const val TAG = "FytPPCanboxUpdate"
    private const val PACKAGE = "com.syu.ms"

    /** "1" = on. Set by the app (see CanboxUpdateFeature); this runs inside com.syu.ms, so it can't share preferences. */
    const val PROP_ENABLED = "persist.fyt.canbox_update_retry"

    /**
     * "1" = also log what goes to and comes from the canbox, and listen to [DEBUG_PROP]. For finding faults
     * only: set by hand as root (`setprop persist.fyt.canbox_debug 1`), read once when com.syu.ms starts.
     */
    private const val PROP_DEBUG = "persist.fyt.canbox_debug"

    private const val COMMAND: Byte = 0x69
    private const val READY: Byte = 0x01
    private const val FAILED: Byte = 0x84.toByte()

    /** The updater classes of the firmware, identical code, picked by canbus protocol/model. */
    private val UPDATERS = listOf("m0.r", "m0.s")

    /** `m0.r.g`: how many ticks since the last reset. The timer resets the canbox when it hits 4. */
    private const val TICK_FIELD = "g"

    /** The canbox reported a failure and START hasn't been pressed since. */
    @Volatile private var failed = false

    private val getProp by lazy {
        try {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java, String::class.java)
        } catch (_: Throwable) {
            null
        }
    }

    private fun isEnabled(): Boolean = isSet(PROP_ENABLED)

    private fun isSet(property: String): Boolean = try {
        getProp?.invoke(null, property, "") == "1"
    } catch (_: Throwable) {
        false
    }

    @Volatile private var installed = false

    /**
     * com.syu.ms is a persistent system app: the module can be loaded into its process after its classloader
     * exists, and then [onPackageReady] never comes. So also look for the classloader ourselves.
     */
    fun onModuleLoaded(module: XposedModule, processName: String) {
        module.log(Log.INFO, TAG, "onModuleLoaded process=$processName enabled=${isEnabled()}")
        if (processName != PACKAGE) return
        Thread {
            // This is the firmware's own process, which runs the head unit: nothing may escape and end it.
            try {
                findLoaderAndInstall(module)
            } catch (t: Throwable) {
                module.log(Log.WARN, TAG, "Not hooking $PACKAGE: $t")
            }
        }.apply { isDaemon = true; name = "FytPPCanboxUpdateInstall" }.start()
    }

    private fun findLoaderAndInstall(module: XposedModule) {
        repeat(60) {
            if (installed) return
            val loader = try {
                val thread = Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null)
                (thread as? android.app.Application)?.classLoader
            } catch (t: Throwable) {
                null
            }
            if (loader != null) {
                module.log(Log.INFO, TAG, "Found the classloader of $PACKAGE (onPackageReady didn't come)")
                installAll(module, loader)
                return
            }
            Thread.sleep(500)
        }
        module.log(Log.WARN, TAG, "Gave up looking for the classloader of $PACKAGE")
    }

    fun onPackageReady(module: XposedModule, param: XposedModuleInterface.PackageReadyParam) {
        module.log(Log.INFO, TAG, "onPackageReady ${param.packageName} first=${param.isFirstPackage} enabled=${isEnabled()}")
        if (param.packageName != PACKAGE || !param.isFirstPackage) return
        installAll(module, param.classLoader)
    }

    @Synchronized
    private fun installAll(module: XposedModule, loader: ClassLoader) {
        if (installed) return
        installed = true
        for (name in UPDATERS) {
            try {
                install(module, loader, name)
            } catch (t: Throwable) {
                module.log(Log.WARN, TAG, "Not hooking $name (other firmware?): $t")
            }
        }
        if (!isSet(PROP_DEBUG)) return
        try {
            startDebugTrigger(module, loader)
        } catch (t: Throwable) {
            module.log(Log.WARN, TAG, "Debug trigger off: $t")
        }
        logTunnelFrames(module, loader)
    }

    /**
     * Debug: every frame the firmware writes to the canbox goes through `l0.a.d(int[])`. Logs the ones that carry the
     * app tunnel's TYPE 0x8A (the first 6 and then every 100th), to see whether FYT++'s hello leaves the head unit.
     */
    private fun logTunnelFrames(module: XposedModule, loader: ClassLoader) {
        try {
            val send = loader.loadClass("l0.a").getDeclaredMethod("d", IntArray::class.java)
            var seen = 0
            module.hook(send).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                val frame = chain.args[0] as? IntArray
                if (frame != null && frame.size in 3..24 && frame.take(4).contains(0x8A)) {
                    if (seen < 400) {
                        module.log(Log.INFO, TAG, "to canbox #$seen: " + frame.joinToString(" ") { "%02X".format(it and 0xFF) })
                    }
                    seen++
                }
                chain.proceed()
            }
            module.log(Log.INFO, TAG, "Logging tunnel frames (TYPE 0x8A) to the canbox")
        } catch (t: Throwable) {
            module.log(Log.WARN, TAG, "Not logging tunnel frames: $t")
        }
        // The way back, from the serial port: `z.i.f(byte[], offset, count)`. Raw stream; looks for FD <len> B5/B6.
        try {
            val read = loader.loadClass("z.i").getDeclaredMethod("f", ByteArray::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            // Frames are FD, LEN, TYPE, DATA, SUM_HI, SUM_LO with LEN = data + 4 (so FD + LEN + TYPE + data + 2 = LEN + 1 bytes);
            // reads are only a few bytes, so frames are put together from a rolling buffer.
            val pending = java.io.ByteArrayOutputStream()
            val perType = java.util.TreeMap<Int, Int>()
            var found = 0
            var rawReads = 0
            var badSum = 0
            var since = android.os.SystemClock.elapsedRealtime()
            module.hook(read).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                val buf = chain.args[0] as? ByteArray
                val off = chain.args[1] as? Int
                val count = chain.args[2] as? Int
                if (buf != null && off != null && count != null && off >= 0 && count > 0 && off + count <= buf.size) {
                    if (rawReads < 1500) {
                        rawReads++
                        module.log(Log.INFO, TAG, "serial read: " + (off until off + count).joinToString(" ") { "%02X".format(buf[it]) })
                    }
                    synchronized(pending) {
                        pending.write(buf, off, count)
                        var data = pending.toByteArray()
                        var i = 0
                        while (i < data.size) {
                            if (data[i] != 0xFD.toByte()) { i++; continue }
                            if (i + 1 >= data.size) break
                            val total = (data[i + 1].toInt() and 0xFF) + 1
                            if (total < 5 || total > 80) { i++; continue }
                            if (i + total > data.size) break
                            var sum = 0
                            for (k in i + 1 until i + total - 2) sum += data[k].toInt() and 0xFF
                            val want = ((data[i + total - 2].toInt() and 0xFF) shl 8) or (data[i + total - 1].toInt() and 0xFF)
                            if ((sum and 0xFFFF) != want) { badSum++; i++; continue }
                            val type = data[i + 2].toInt() and 0xFF
                            perType[type] = (perType[type] ?: 0) + 1
                            if ((type == 0xB5 || type == 0xB6) && found < 400) {
                                module.log(Log.INFO, TAG, "from canbox #$found: " + (i until i + total).joinToString(" ") { "%02X".format(data[it]) })
                            }
                            if (type == 0xB5 || type == 0xB6) found++
                            i += total
                        }
                        pending.reset()
                        if (i < data.size) pending.write(data, i, minOf(data.size - i, 200))
                    }
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now - since >= 10_000) {
                        module.log(Log.INFO, TAG, "from canbox, last ${(now - since) / 1000} s, frames by TYPE: " +
                            perType.entries.joinToString(" ") { "%02X=%d".format(it.key, it.value) } +
                            " | bad checksums $badSum | tunnel frames so far $found")
                        perType.clear()
                        since = now
                    }
                }
                chain.proceed()
            }
            module.log(Log.INFO, TAG, "Logging the serial stream from the canbox")
        } catch (t: Throwable) {
            module.log(Log.WARN, TAG, "Not logging the serial stream: $t")
        }
        // Frames passed to `l0.a.c(byte[])` (probably not used on this firmware).
        try {
            val receive = loader.loadClass("l0.a").getDeclaredMethod("c", ByteArray::class.java)
            var total = 0
            var tunnel = 0
            var since = android.os.SystemClock.elapsedRealtime()
            module.hook(receive).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                val frame = chain.args[0] as? ByteArray
                if (frame != null) {
                    total++
                    if (frame.size in 3..40 && frame.take(4).any { it == 0xB5.toByte() || it == 0xB6.toByte() }) {
                        if (tunnel < 10 || tunnel % 100 == 0) {
                            module.log(Log.INFO, TAG, "from canbox #$tunnel: " + frame.joinToString(" ") { "%02X".format(it) })
                        }
                        tunnel++
                    }
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now - since >= 10_000) {
                        module.log(Log.INFO, TAG, "from canbox: $total frames in the last ${(now - since) / 1000} s, $tunnel tunnel frames so far")
                        total = 0
                        since = now
                    }
                }
                chain.proceed()
            }
            module.log(Log.INFO, TAG, "Logging frames from the canbox")
        } catch (t: Throwable) {
            module.log(Log.WARN, TAG, "Not logging frames from the canbox: $t")
        }
    }

    /** Debug: `setprop debug.fytpp.canbox <cmd>:<anything new>` with cmd f, g or cycle. Read-only for everyone but root. */
    private const val DEBUG_PROP = "debug.fytpp.canbox"

    private fun startDebugTrigger(module: XposedModule, loader: ClassLoader) {
        val get = getProp ?: return
        val d = loader.loadClass("m0.d")
        // f(): MCU 01 56 AA 55 11 (what the updater calls to reset the canbox); g(): the same ending in 12.
        val f = d.getMethod("f")
        val g = d.getMethod("g")
        Thread {
            var last = try { get.invoke(null, DEBUG_PROP, "") as String } catch (_: Throwable) { "" }
            while (true) {
                Thread.sleep(300)
                val now = try { get.invoke(null, DEBUG_PROP, "") as String } catch (_: Throwable) { continue }
                if (now == last || now.isEmpty()) continue
                last = now
                try {
                    when (now.substringBefore(':')) {
                        "f" -> { module.log(Log.INFO, TAG, "debug: m0.d.f()"); f.invoke(null) }
                        "g" -> { module.log(Log.INFO, TAG, "debug: m0.d.g()"); g.invoke(null) }
                        "cycle" -> {
                            module.log(Log.INFO, TAG, "debug: f(), 3 s, g()")
                            f.invoke(null); Thread.sleep(3000); g.invoke(null)
                        }
                        else -> module.log(Log.INFO, TAG, "debug: unknown '$now'")
                    }
                } catch (t: Throwable) {
                    module.log(Log.WARN, TAG, "debug trigger failed: $t")
                }
            }
        }.apply { isDaemon = true; name = "FytPPCanboxDebug" }.start()
        module.log(Log.INFO, TAG, "Debug trigger ready: setprop $DEBUG_PROP f|g|cycle:<n>")
    }

    private fun install(module: XposedModule, loader: ClassLoader, name: String) {
        val outer = loader.loadClass(name)
        val timer = loader.loadClass("$name\$a")
        val tick = outer.getDeclaredField(TICK_FIELD).apply { isAccessible = true }
        val owner = timer.declaredFields.single { it.type == outer && it.isSynthetic }.apply { isAccessible = true }
        val run = timer.getDeclaredMethod("run")
        // The frame handler: (buffer, offset of the command byte 0x69, length). Sub-command at offset + 2.
        val frame = outer.getDeclaredMethod("U2", ByteArray::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
        val start = outer.getDeclaredMethod("Z0", Int::class.javaPrimitiveType, IntArray::class.java, FloatArray::class.java, Array<String>::class.java)
        // Everything is looked up before anything is hooked: another firmware may use the same short names
        // for something else, and then nothing of it must be touched.
        check(tick.type == Int::class.javaPrimitiveType) { "$name.$TICK_FIELD is a ${tick.type}" }

        module.hook(run).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
            val on = isEnabled()
            val updater = owner.get(chain.thisObject)
            if (updater != null) module.log(Log.DEBUG, TAG, "$name tick=${tick.getInt(updater)} enabled=$on")
            if (on) skipReset(owner, tick, chain.thisObject)
            chain.proceed()
        }
        module.log(Log.INFO, TAG, "Canbox update: no repeated resets ($name)")

        module.hook(frame).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
            if (!isEnabled()) return@intercept chain.proceed()
            val data = chain.args[0] as? ByteArray
            val at = chain.args[1] as? Int
            val sub = if (data != null && at != null && at >= 0 && at + 2 < data.size && data[at] == COMMAND) data[at + 2] else null
            // 0x02 is the file transfer (dozens a second); everything else is rare.
            if (sub != null && sub != 0x02.toByte()) module.log(Log.INFO, TAG, "$name canbox frame sub=0x%02x failed=$failed".format(sub))
            when {
                sub == READY && failed -> null // the canbox only repeats itself; wait for START
                sub == FAILED -> chain.proceed().also {
                    failed = true
                    module.log(Log.INFO, TAG, "Canbox update failed: not restarting by itself")
                }
                else -> chain.proceed()
            }
        }
        // START (confirmed on the update screen): allowed to start again.
        module.hook(start).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
            failed = false
            chain.proceed()
        }
    }

    /** One tick before the reset: start counting again, so the tick sends its request instead. */
    private fun skipReset(owner: Field, tick: Field, timer: Any?) {
        val updater = owner.get(timer) ?: return
        if (tick.getInt(updater) == 3) tick.setInt(updater, 0)
    }
}
