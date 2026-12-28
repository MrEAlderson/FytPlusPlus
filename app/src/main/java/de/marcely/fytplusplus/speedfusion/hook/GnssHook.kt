package de.marcely.fytplusplus.speedfusion.hook

import android.location.Location
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import android.os.SystemClock
import android.util.Log
import de.marcely.fytplusplus.canboxupdate.CanboxUpdateRetryHook
import de.marcely.fytplusplus.deepsleep.DeepSleepHook
import de.marcely.fytplusplus.smoothvolume.SmoothVolumeHook
import de.marcely.fytplusplus.speedfusion.Fix
import de.marcely.fytplusplus.speedfusion.FusionLink
import de.marcely.fytplusplus.speedfusion.GnssFusion
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.lang.reflect.Method

/**
 * Tunnel positioning, advanced mode. Vector loads this into system_server, where Android's
 * GnssLocationProvider hands each position of the receiver to every app. There [GnssFusion] blends in
 * the canbox speed FYT++ sends, and fills gaps in GPS, while the real receiver keeps running.
 *
 * Fails towards plain GPS: anything unexpected passes the receiver's position on untouched, and so does
 * everything once FYT++ stops sending (after [GnssFusion.MOTION_TIMEOUT_MS]).
 */
class GnssHook : XposedModule() {
    private val lock = Any()
    private val fusion = GnssFusion()
    private val gaps = ArrayList<GnssFusion.Gap>()

    private lateinit var gnssClass: Class<*>
    private lateinit var report: Method
    // android.location.LocationResult is hidden from the SDK.
    private lateinit var resultClass: Class<*>
    private lateinit var resultCreate: Method
    private lateinit var resultSize: Method
    private lateinit var resultGet: Method
    @Volatile private var provider: Any? = null
    private var ownUid = -1
    private var handler: Handler? = null

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        CanboxUpdateRetryHook.onModuleLoaded(this, param.processName)
        DeepSleepHook.onModuleLoaded(this, param.processName)
        SmoothVolumeHook.onModuleLoaded(this, param.processName)
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        CanboxUpdateRetryHook.onPackageReady(this, param)
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        if (Build.VERSION.SDK_INT < 31) return // LocationResult
        try {
            install(param.classLoader)
            log(Log.INFO, TAG, "Tunnel positioning installed")
        } catch (t: Throwable) {
            log(Log.ERROR, TAG, "Tunnel positioning not installed; GPS stays as it is", t)
        }
    }

    private fun install(loader: ClassLoader) {
        ownUid = moduleApplicationInfo.uid
        gnssClass = loader.loadClass("com.android.server.location.gnss.GnssLocationProvider")
        val base = loader.loadClass("com.android.server.location.provider.AbstractLocationProvider")
        resultClass = Class.forName("android.location.LocationResult")
        resultCreate = resultClass.getMethod("create", List::class.java)
        resultSize = resultClass.getMethod("size")
        resultGet = resultClass.getMethod("get", Int::class.javaPrimitiveType)
        report = base.getDeclaredMethod("reportLocation", resultClass).apply { isAccessible = true }
        val extraCommand = gnssClass.getDeclaredMethod(
            "onExtraCommand", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java, Bundle::class.java
        )
        // Every provider reports through here; only GPS is touched.
        hook(report).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain -> onReport(chain) }
        hook(extraCommand).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
            if (chain.args[2] == FusionLink.COMMAND) {
                onCommand(chain)
                null
            } else {
                chain.proceed()
            }
        }
    }

    private fun onReport(chain: XposedInterface.Chain): Any? {
        val self = chain.thisObject
        val result = chain.args[0]
        if (!gnssClass.isInstance(self) || !resultClass.isInstance(result) || resultSize.invoke(result) != 1) {
            return chain.proceed()
        }
        val location = resultGet.invoke(result, 0) as Location
        // Our own estimates, from tick.
        if (location.extras?.containsKey(FusionLink.ESTIMATE) == true) return chain.proceed()
        provider = self

        val fix = try {
            val outcome = synchronized(lock) {
                fusion.onFix(location.toFix(), SystemClock.elapsedRealtime()).also { it.gap?.let(gaps::add) }
            }
            outcome.fix
        } catch (t: Throwable) {
            log(Log.ERROR, TAG, "Blending failed", t)
            null
        } ?: return chain.proceed()

        val changed = Location(location).apply {
            latitude = fix.latitude
            longitude = fix.longitude
            accuracy = fix.accuracy
            fix.bearing?.let { bearing = it }
            extras = Bundle(extras ?: Bundle()).apply {
                putDoubleArray(FusionLink.RAW, doubleArrayOf(location.latitude, location.longitude, location.accuracy.toDouble()))
            }
        }
        return chain.proceed(arrayOf(resultOf(changed)))
    }

    private fun onCommand(chain: XposedInterface.Chain) {
        val uid = chain.args[0] as Int
        val extras = chain.args[3] as? Bundle ?: return
        // Only FYT++ itself may steer GPS.
        if (uid != ownUid && uid != Process.SYSTEM_UID) return
        provider = chain.thisObject
        val (mode, done) = synchronized(lock) {
            fusion.onMotion(
                extras.getFloat(FusionLink.SPEED),
                extras.getFloat(FusionLink.YAW_RATE),
                extras.getBoolean(FusionLink.FOLLOWS_TURNS),
                extras.getBoolean(FusionLink.ALLOWED),
                SystemClock.elapsedRealtime(),
            )
            fusion.mode to gaps.toList().also { gaps.clear() }
        }
        startTicking()
        // Not in the Bundle: this runs on the provider's thread, and the call of the app may have returned already.
        @Suppress("DEPRECATION")
        val replyTo = extras.getParcelable<Messenger>(FusionLink.REPLY_TO) ?: return
        val answer = Bundle().apply {
            putBoolean(FusionLink.ACTIVE, true)
            putString(FusionLink.MODE, mode.name)
            if (done.isNotEmpty()) {
                putDoubleArray(FusionLink.GAPS, done.flatMap { listOf(it.driven, it.withSpeed, it.without) }.toDoubleArray())
            }
        }
        try {
            replyTo.send(Message.obtain().apply { data = answer })
        } catch (_: RemoteException) {
            // FYT++ is gone.
        }
    }

    private fun startTicking() {
        if (handler != null) return
        synchronized(lock) {
            if (handler != null) return
            handler = Handler(HandlerThread("fytpp-gnss-fusion").apply { start() }.looper).also { it.post(tick) }
        }
    }

    /** Hands out estimates while GPS is silent. */
    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            var active = false
            try {
                val estimate = synchronized(lock) {
                    active = fusion.isActive(now)
                    fusion.tick(now)
                }
                val target = provider
                if (estimate != null && target != null) {
                    report.invoke(target, resultOf(estimate.toLocation()))
                }
            } catch (t: Throwable) {
                log(Log.ERROR, TAG, "Reporting an estimate failed", t)
            }
            handler?.postDelayed(this, if (active) TICK_MS else IDLE_TICK_MS)
        }
    }

    private fun resultOf(location: Location): Any = resultCreate.invoke(null, listOf(location))!!

    private fun Location.toFix() = Fix(
        latitude = latitude,
        longitude = longitude,
        accuracy = if (hasAccuracy()) accuracy else Float.MAX_VALUE,
        timeMs = elapsedRealtimeNanos / 1_000_000,
        speed = if (hasSpeed()) speed else null,
        bearing = if (hasBearing()) bearing else null,
        altitude = if (hasAltitude()) altitude else null,
    )

    private fun Fix.toLocation() = Location("gps").also {
        it.latitude = latitude
        it.longitude = longitude
        it.accuracy = accuracy
        it.speed = speed ?: 0f
        bearing?.let { b -> it.bearing = b }
        altitude?.let { a -> it.altitude = a }
        it.time = System.currentTimeMillis()
        it.elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        it.extras = Bundle().apply { putBoolean(FusionLink.ESTIMATE, true) }
    }

    private companion object {
        const val TAG = "FytPlusPlus/GnssHook"
        const val TICK_MS = 1000L
        const val IDLE_TICK_MS = 5000L
    }
}
