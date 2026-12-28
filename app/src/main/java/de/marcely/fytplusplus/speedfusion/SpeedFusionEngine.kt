package de.marcely.fytplusplus.speedfusion

import android.Manifest
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Criteria
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Messenger
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.canbus.SyuCanbusConnection
import de.marcely.fytplusplus.canbus.raise.FrameAssembler
import de.marcely.fytplusplus.events.EventCategory
import de.marcely.fytplusplus.events.EventLevel
import de.marcely.fytplusplus.events.EventLog
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the screen shows. */
data class SpeedFusionStatus(
    val support: CanSpeed.Support = CanSpeed.Support.UNKNOWN,
    val canbusId: Int? = null,
    /** As the canbox reports it, uncorrected; null when it is silent. */
    val canboxKmh: Float? = null,
    /** Null without a current GPS position. */
    val gpsKmh: Float? = null,
    val phase: FusionController.Phase = FusionController.Phase.GPS,
    val followsTurns: Boolean = false,
    val data: FusionData = FusionData(),
    val hasLocationAccess: Boolean = true,
    /** FYT++ is the mock location app, which replacing GPS takes. */
    val canReplaceLocation: Boolean = true,
    val headUnitReachable: Boolean = true,
    /** The advanced mode is chosen. */
    val advanced: Boolean = false,
    /** Whether the Vector module answers in Android's location service. Only asked in the advanced mode. */
    val moduleState: ModuleState = ModuleState.CHECKING,
    /** What the module does right now; null without it. */
    val moduleMode: GnssFusion.Mode? = null,
    val handoverMs: Long = FusionController.DEFAULT_HANDOVER_MS,
)

/**
 * Feeds [FusionController] with the canbox speed, the real GPS and the gyroscope, and carries its
 * estimates to all apps as Android test ("mock") providers. That works for everything that reads
 * Android's location, Google's location services included.
 *
 * In the advanced mode, with the Vector module active, the motion goes to [hook.GnssHook] in Android's
 * location service instead, which blends it into GPS itself; the controller then only calibrates and
 * keeps the statistics. Without the module the basic mode stands in.
 *
 * Runs while the feature is on or its page is open. Everything happens on one background thread.
 */
@SuppressLint("StaticFieldLeak") // Only ever the application context.
object SpeedFusionEngine {
    private const val TAG = "SpeedFusion"
    private const val TICK_MS = 1000L
    private const val IDLE_TICK_MS = 5000L
    private const val MOTION_MS = 500L
    private const val DRIVING_KMH = 20f
    private const val NO_SPEED_PROOF_MS = 30_000L
    /** The framework's "fused" provider, a name since Android 12. */
    private const val FUSED = "fused"
    private val ALL_REPLACED = listOf(LocationManager.GPS_PROVIDER, FUSED)
    private const val GIVE_BACK_RETRY_MS = 10_000L

    private val _status = MutableStateFlow(SpeedFusionStatus())
    val status: StateFlow<SpeedFusionStatus> = _status.asStateFlow()

    private val thread by lazy { HandlerThread("speed-fusion").apply { start() } }
    private val handler by lazy { Handler(thread.looper) }

    // All of the below only on [handler].
    private lateinit var context: Context
    private var running = false
    private var pageOpen = false
    private var controller: FusionController? = null
    private var canbus: SyuCanbusConnection? = null
    private val assembler = FrameAssembler()
    private var speedSeenFor: Int? = null
    /** The canbus ID for which GPS showed driving while the canbox reported no speed. */
    private var noSpeedFor: Int? = null
    private var drivingWithoutSpeedSince = 0L
    /** Last value of update code 1031; null when it can't be a speed. */
    private var sharedKmh: Float? = null
    /** When the canbox last sent anything: 1031 only arrives on a change, so this says it is still there. */
    private var canboxAliveAt = 0L
    private var speedKmh = 0f
    private var speedAt = 0L
    private var gpsKmh = 0f
    private var gpsAt = 0L
    private var listening = false
    private var replacing = emptyList<String>()
    private var giveBackTriedAt = 0L
    /** Whether FYT++ is the mock location app, as of the last tick (a binder call to find out). */
    private var canReplace = false
    private val turns = TurnMeter()
    private val module = ModuleWatch()
    private var moduleMode: GnssFusion.Mode? = null
    private var motionSentAt = 0L
    private val moduleReplies by lazy {
        Messenger(Handler(thread.looper) { message ->
            guarded { onModuleAnswer(message.data) }
            true
        })
    }

    /** Starts or stops to match the settings. Safe to call at any time. */
    fun apply(context: Context) {
        val appContext = context.applicationContext ?: context
        handler.post {
            this.context = appContext
            update()
        }
    }

    /** The feature's page needs speed and GPS while it is open, whether the feature is on or not. */
    fun setPageOpen(context: Context, open: Boolean) {
        val appContext = context.applicationContext ?: context
        handler.post {
            this.context = appContext
            pageOpen = open
            update()
        }
    }

    fun clearStatistics() {
        handler.post {
            // Nothing was ever started, so there is nothing to clear either.
            if (!::context.isInitialized) return@post
            val current = controller
            if (current != null) {
                current.clearStatistics()
            } else {
                val preferences = PreferenceManager.getInstance(context)
                preferences.speedFusionData =
                    FusionData(calibration = FusionData.parse(preferences.speedFusionData).calibration).serialize()
            }
            publishStatus()
        }
    }

    private fun update() {
        val preferences = PreferenceManager.getInstance(context)
        // A process that died while replacing GPS leaves the test providers behind: GPS would stay dead.
        if (preferences.isSpeedFusionReplacing && replacing.isEmpty()) {
            removeTestProviders(ALL_REPLACED)
        }

        val wanted = preferences.isSpeedFusionEnabled || pageOpen
        if (wanted && !running) start() else if (!wanted && running) stop()
        publishStatus()
    }

    private fun start() {
        running = true
        val preferences = PreferenceManager.getInstance(context)
        controller = FusionController(Output(), FusionData.parse(preferences.speedFusionData))
        assembler.reset()
        canbus = SyuCanbusConnection(
            context,
            onFrame = { frame -> handler.post { onFrame(frame) } },
            onSpeed = { value -> handler.post { onSharedSpeed(value) } },
        ).also { it.connect() }
        ContextCompat.registerReceiver(
            context,
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        handler.post(tick)
    }

    private fun stop() {
        running = false
        handler.removeCallbacks(tick)
        context.unregisterReceiver(screenReceiver)
        controller?.reset()
        controller?.let { PreferenceManager.getInstance(context).speedFusionData = it.data.serialize() }
        listen(false)
        canbus?.disconnect()
        canbus = null
        controller = null
        forgetModule()
        speedSeenFor = null
        noSpeedFor = null
        drivingWithoutSpeedSince = 0L
        sharedKmh = null
        canboxAliveAt = 0L
        speedAt = 0L
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            handler.post {
                // The screen goes off with ACC OFF: give GPS back and let it sleep.
                if (intent.action == Intent.ACTION_SCREEN_OFF) {
                    controller?.reset()
                    listen(false)
                    forgetModule()
                }
            }
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            val current = controller ?: return
            val awake = context.getSystemService(PowerManager::class.java)?.isInteractive != false
            guarded {
                val preferences = PreferenceManager.getInstance(context)
                // Android refused to take the test providers away: GPS stays dead until it does.
                if (replacing.isEmpty() && preferences.isSpeedFusionReplacing &&
                    SystemClock.elapsedRealtime() - giveBackTriedAt >= GIVE_BACK_RETRY_MS
                ) {
                    removeTestProviders(ALL_REPLACED)
                }
                listen(awake)
                canReplace = canReplaceLocation()
                current.handoverMs = preferences.speedFusionHandoverMs.toLong()
                    .coerceIn(FusionController.HANDOVER_RANGE_MS)
                if (preferences.isSpeedFusionAdvanced && awake) sendMotion() else forgetModule()
                // The basic mode only stands in once the module is known to be missing: replacing GPS also cuts
                // off a module that is there.
                val moduleMissing = module.state(SystemClock.elapsedRealtime()) == ModuleState.MISSING
                current.allowed = preferences.isSpeedFusionEnabled && support() == CanSpeed.Support.SUPPORTED &&
                    canReplace && (!preferences.isSpeedFusionAdvanced || moduleMissing)
                if (awake) {
                    // At a steady speed 1031 stays quiet; the controller still needs it every tick.
                    feedSharedSpeed()
                    watchForMissingSpeed(SystemClock.elapsedRealtime())
                    current.onTurn(turns.take())
                    current.tick(SystemClock.elapsedRealtime())
                }
                publishStatus()
            }
            // Nothing to do while the unit is off but notice it coming back.
            handler.postDelayed(this, if (awake) TICK_MS else IDLE_TICK_MS)
        }
    }

    /**
     * Runs [block]; a failure must not kill the process while GPS is replaced, or GPS would stay dead
     * until FYT++ starts again. So it gives GPS back and carries on.
     */
    private inline fun guarded(block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            Log.e(TAG, "Speed fusion failed; back to GPS", e)
            try {
                controller?.reset()
                if (replacing.isNotEmpty()) removeTestProviders(replacing)
            } catch (e2: Exception) {
                Log.e(TAG, "Giving GPS back failed", e2)
            }
        }
    }

    /** Tells the module how the car moves; its answer ([onModuleAnswer]) says whether it is there. */
    private fun sendMotion() {
        val now = SystemClock.elapsedRealtime()
        motionSentAt = now
        val current = controller ?: return
        val preferences = PreferenceManager.getInstance(context)
        val speed = current.speed(now)
        val allowed = preferences.isSpeedFusionEnabled && support() == CanSpeed.Support.SUPPORTED && speed != null &&
            current.data.calibration.quality != Calibration.Quality.POOR
        val extras = Bundle().apply {
            putFloat(FusionLink.SPEED, speed ?: 0f)
            putFloat(FusionLink.YAW_RATE, turns.rate)
            putBoolean(FusionLink.FOLLOWS_TURNS, current.followsTurns)
            putBoolean(FusionLink.ALLOWED, allowed)
            putParcelable(FusionLink.REPLY_TO, moduleReplies)
        }
        module.onAsked(now)
        try {
            context.getSystemService(LocationManager::class.java)
                ?.sendExtraCommand(LocationManager.GPS_PROVIDER, FusionLink.COMMAND, extras)
            // The module of an older FYT++, in use until the unit restarts, answers in here, if it is quick enough.
            if (extras.getBoolean(FusionLink.ACTIVE)) onModuleAnswer(extras)
        } catch (e: Exception) {
            // No location permission, or GPS replaced by the basic mode right now.
            Log.w(TAG, "Sending to the module failed", e)
        }
    }

    private fun onModuleAnswer(answer: Bundle) {
        // Too late: switched off meanwhile.
        val current = controller ?: return
        if (!PreferenceManager.getInstance(context).isSpeedFusionAdvanced) return
        val wasActive = module.state(SystemClock.elapsedRealtime()) == ModuleState.ACTIVE
        module.onAnswer()
        moduleMode = answer.getString(FusionLink.MODE)?.let { name -> GnssFusion.Mode.entries.firstOrNull { it.name == name } }
        answer.getDoubleArray(FusionLink.GAPS)?.let { gaps ->
            for (i in 0 until gaps.size / 3) current.recordGap(gaps[i * 3], gaps[i * 3 + 1], gaps[i * 3 + 2])
        }
        if (!wasActive) publishStatus()
    }

    private fun forgetModule() {
        module.reset()
        moduleMode = null
    }

    private fun onFrame(chunk: IntArray) {
        if (!running) return
        canboxAliveAt = SystemClock.elapsedRealtime()
        guarded {
            readSpeed(chunk)
            feedSharedSpeed()
        }
    }

    /** Profiles without a frame of their own get the speed com.syu.ms decodes. */
    private fun usesSharedSpeed(): Boolean = canbus?.canbusId?.value?.let { !CanSpeed.hasPreciseFrame(it) } == true

    private fun onSharedSpeed(value: Int) {
        if (!running) return
        sharedKmh = CanSpeed.shared(value)
        val id = canbus?.canbusId?.value
        // 0 is also what a canbox without speed reports; only a moving car shows support.
        if (id != null && usesSharedSpeed() && (sharedKmh ?: 0f) > 0f) speedSeenFor = id
        guarded { feedSharedSpeed() }
    }

    /** The last 1031 value stays true until it changes, as long as the canbox still talks. */
    private fun feedSharedSpeed() {
        val kmh = sharedKmh ?: return
        val now = SystemClock.elapsedRealtime()
        if (!usesSharedSpeed() || now - canboxAliveAt > FusionController.SPEED_TIMEOUT_MS) return
        speedKmh = kmh
        speedAt = now
        turns.standing = kmh == 0f
        controller?.onSpeed(kmh, now)
    }

    /** A canbox whose speed never shows while GPS sees the car drive doesn't report it. */
    private fun watchForMissingSpeed(now: Long) {
        val id = canbus?.canbusId?.value
        val driving = gpsAt > 0 && now - gpsAt <= FusionController.GPS_TIMEOUT_MS && gpsKmh >= DRIVING_KMH
        val canboxThere = now - canboxAliveAt <= FusionController.SPEED_TIMEOUT_MS
        if (id == null || speedSeenFor == id || !driving || !canboxThere) {
            drivingWithoutSpeedSince = 0L
            if (id != null && speedSeenFor == id) noSpeedFor = null
            return
        }
        if (drivingWithoutSpeedSince == 0L) drivingWithoutSpeedSince = now
        if (now - drivingWithoutSpeedSince >= NO_SPEED_PROOF_MS) noSpeedFor = id
    }

    private fun readSpeed(chunk: IntArray) {
        for (frame in assembler.add(chunk)) {
            val kmh = CanSpeed.parse(frame) ?: continue
            val id = canbus?.canbusId?.value ?: continue
            if (!CanSpeed.hasPreciseFrame(id)) continue
            speedSeenFor = id
            speedKmh = kmh
            speedAt = SystemClock.elapsedRealtime()
            turns.standing = kmh == 0f
            controller?.onSpeed(kmh, speedAt)
        }
        // A changing speed reaches the module twice a second, not only with the tick.
        val now = SystemClock.elapsedRealtime()
        if (now - motionSentAt >= MOTION_MS && module.state(now) == ModuleState.ACTIVE) sendMotion()
    }

    private fun support(): CanSpeed.Support {
        val id = canbus?.canbusId?.value
        return CanSpeed.support(
            id, speedSeen = id != null && speedSeenFor == id, noSpeedWhileDriving = id != null && noSpeedFor == id
        )
    }

    private fun publishStatus() {
        val now = SystemClock.elapsedRealtime()
        val current = controller
        val preferences = PreferenceManager.getInstance(context)
        val moduleState = module.state(now)
        _status.value = SpeedFusionStatus(
            support = support(),
            canbusId = canbus?.canbusId?.value,
            canboxKmh = speedKmh.takeIf { speedAt > 0 && now - speedAt <= FusionController.SPEED_TIMEOUT_MS },
            gpsKmh = gpsKmh.takeIf { gpsAt > 0 && now - gpsAt <= FusionController.GPS_TIMEOUT_MS },
            phase = current?.phase ?: FusionController.Phase.GPS,
            followsTurns = current?.followsTurns == true,
            data = current?.data ?: FusionData.parse(preferences.speedFusionData),
            hasLocationAccess = hasLocationAccess(context),
            canReplaceLocation = if (running) canReplace else canReplaceLocation(),
            headUnitReachable = canbus?.state?.value.let {
                it != SyuCanbusConnection.State.NOT_AVAILABLE && it != SyuCanbusConnection.State.FAILED
            },
            advanced = preferences.isSpeedFusionAdvanced,
            moduleState = moduleState,
            moduleMode = moduleMode.takeIf { moduleState == ModuleState.ACTIVE },
            handoverMs = preferences.speedFusionHandoverMs.toLong().coerceIn(FusionController.HANDOVER_RANGE_MS),
        )
    }

    fun hasLocationAccess(context: Context): Boolean =
        listOfNotNull(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_BACKGROUND_LOCATION.takeIf { Build.VERSION.SDK_INT >= 29 },
        ).all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    private fun canReplaceLocation(): Boolean = try {
        val appOps = context.getSystemService(AppOpsManager::class.java)
        val uid = context.applicationInfo.uid
        @Suppress("DEPRECATION")
        appOps.checkOpNoThrow(AppOpsManager.OPSTR_MOCK_LOCATION, uid, context.packageName) == AppOpsManager.MODE_ALLOWED
    } catch (e: Exception) {
        false
    }

    // ---- The real receiver -------------------------------------------------------------------

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            // While replacing, the provider hands back our own positions.
            @Suppress("DEPRECATION")
            val mock = if (Build.VERSION.SDK_INT >= 31) location.isMock else location.isFromMockProvider
            if (mock) return
            val extras = location.extras
            // Made up by the module while GPS was silent: nothing the receiver measured.
            if (extras?.containsKey(FusionLink.ESTIMATE) == true) return
            // Changed by the module: the statistics and calibration need what the receiver measured.
            val raw = extras?.getDoubleArray(FusionLink.RAW)?.takeIf { it.size == 3 }
            val fix = Fix(
                latitude = raw?.get(0) ?: location.latitude,
                longitude = raw?.get(1) ?: location.longitude,
                accuracy = raw?.get(2)?.toFloat() ?: if (location.hasAccuracy()) location.accuracy else Float.MAX_VALUE,
                timeMs = location.elapsedRealtimeNanos / 1_000_000,
                speed = if (location.hasSpeed()) location.speed else null,
                bearing = if (location.hasBearing()) location.bearing else null,
                altitude = if (location.hasAltitude()) location.altitude else null,
            )
            if (fix.accuracy <= FusionController.USABLE_ACCURACY && fix.speed != null) {
                gpsKmh = fix.speed * 3.6f
                gpsAt = fix.timeMs
            }
            guarded {
                // The turns up to this moment, so they line up with the GPS heading.
                controller?.onTurn(turns.take())
                controller?.onFix(fix)
            }
        }

        // Called by older Android versions; without them they crash.
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    private fun listen(wanted: Boolean) {
        if (wanted == listening) return
        val manager = context.getSystemService(LocationManager::class.java) ?: return
        try {
            if (wanted) {
                manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, locationListener, thread.looper)
                turns.start(context, handler)
            } else {
                manager.removeUpdates(locationListener)
                turns.stop()
            }
            listening = wanted
        } catch (e: SecurityException) {
            // No location permission yet; tried again with the next tick.
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "No GPS provider", e)
        }
    }

    // ---- What the other apps see -------------------------------------------------------------

    private class Output : FusionController.Output {
        override fun publish(fix: Fix) {
            if (replacing.isEmpty()) addTestProviders()
            val manager = context.getSystemService(LocationManager::class.java) ?: return
            for (provider in replacing) {
                try {
                    manager.setTestProviderLocation(provider, fix.toLocation(provider))
                } catch (e: Exception) {
                    Log.w(TAG, "Setting the location of $provider failed", e)
                }
            }
        }

        override fun release() {
            if (replacing.isNotEmpty()) removeTestProviders(replacing)
        }

        override fun save(data: FusionData) {
            val preferences = PreferenceManager.getInstance(context)
            val gaps = FusionData.parse(preferences.speedFusionData).gaps
            preferences.speedFusionData = data.serialize()
            if (data.gaps.count > gaps.count) {
                EventLog.add(
                    EventCategory.SYSTEM, EventLevel.INFO, str(R.string.speed_fusion_engine_bridged_gps_gap),
                    str(R.string.speed_fusion_engine_m_driven_canbox_speed, data.gaps.distance.toInt() - gaps.distance.toInt())
                )
            }
        }

        private fun Fix.toLocation(provider: String) = Location(provider).also {
            it.latitude = latitude
            it.longitude = longitude
            it.accuracy = accuracy
            it.speed = speed ?: 0f
            bearing?.let { b -> it.bearing = b }
            altitude?.let { a -> it.altitude = a }
            it.time = System.currentTimeMillis()
            it.elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        }
    }

    // Criteria's constants have the same values as those of ProviderProperties, which Android 12 added.
    @SuppressLint("WrongConstant")
    private fun addTestProviders() {
        val manager = context.getSystemService(LocationManager::class.java) ?: return
        val preferences = PreferenceManager.getInstance(context)
        // Written first: whatever happens next, a restart knows to clean up.
        preferences.isSpeedFusionReplacing = true
        val providers = listOfNotNull(LocationManager.GPS_PROVIDER, FUSED.takeIf { Build.VERSION.SDK_INT >= 31 })
        replacing = providers.filter { provider ->
            try {
                manager.addTestProvider(
                    provider, false, false, false, false, true, true, true,
                    Criteria.POWER_LOW, Criteria.ACCURACY_FINE
                )
                manager.setTestProviderEnabled(provider, true)
                true
            } catch (e: Exception) {
                Log.w(TAG, "Replacing $provider failed", e)
                false
            }
        }
        if (replacing.isEmpty()) preferences.isSpeedFusionReplacing = false
    }

    private fun removeTestProviders(providers: List<String>) {
        giveBackTriedAt = SystemClock.elapsedRealtime()
        val manager = context.getSystemService(LocationManager::class.java) ?: return
        var failed = false
        for (provider in providers) {
            try {
                manager.removeTestProvider(provider)
            } catch (e: SecurityException) {
                failed = true
                Log.w(TAG, "Giving $provider back failed", e)
            } catch (e: IllegalArgumentException) {
                // Not replaced.
            }
        }
        replacing = emptyList()
        // Stays set if not allowed to remove them, to be tried again.
        if (!failed) PreferenceManager.getInstance(context).isSpeedFusionReplacing = false
    }

    // ---- Turns -------------------------------------------------------------------------------

    /** Degrees turned around the vertical axis, however the unit is mounted. */
    private class TurnMeter : SensorEventListener {
        private var manager: SensorManager? = null
        private val gravity = FloatArray(3)
        private var bias = 0.0
        private var turned = 0.0
        private var lastNanos = 0L

        /** A standing car shows the gyroscope's own drift. */
        var standing = false

        /** Degrees per second clockwise, smoothed over a fraction of a second. */
        var rate = 0f
            private set

        fun start(context: Context, handler: Handler) {
            val sensors = context.getSystemService(SensorManager::class.java) ?: return
            val gyroscope = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE) ?: return
            val down = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY)
                ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
            manager = sensors
            lastNanos = 0L
            // 25 Hz is plenty for a car's turns.
            sensors.registerListener(this, gyroscope, 40_000, handler)
            sensors.registerListener(this, down, SensorManager.SENSOR_DELAY_UI, handler)
        }

        fun stop() {
            manager?.unregisterListener(this)
            manager = null
            turned = 0.0
            rate = 0f
        }

        /** Degrees clockwise since the last call. */
        fun take(): Float = turned.toFloat().also { turned = 0.0 }

        override fun onSensorChanged(event: SensorEvent) {
            val v = event.values
            if (event.sensor.type != Sensor.TYPE_GYROSCOPE) {
                // Smoothed over several seconds, so braking, bumps and long bends don't tilt the vertical axis.
                for (i in 0..2) gravity[i] += (v[i] - gravity[i]) * 0.02f
                return
            }
            val length = kotlin.math.sqrt((gravity[0] * gravity[0] + gravity[1] * gravity[1] + gravity[2] * gravity[2]).toDouble())
            val previous = lastNanos
            lastNanos = event.timestamp
            if (length < 1 || previous == 0L) return
            // Positive = counterclockwise seen from above.
            val rate = (v[0] * gravity[0] + v[1] * gravity[1] + v[2] * gravity[2]) / length
            if (standing) bias += (rate - bias) * 0.01
            val seconds = (event.timestamp - previous) / 1e9
            if (seconds < 0.5) {
                turned -= Math.toDegrees((rate - bias) * seconds)
                this.rate += (-Math.toDegrees(rate - bias).toFloat() - this.rate) * 0.3f
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }
}
