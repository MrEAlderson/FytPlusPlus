package de.marcely.fytplusplus.battery

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.util.Log
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.canbus.SyuLink
import de.marcely.fytplusplus.events.EventCategory
import de.marcely.fytplusplus.events.EventLevel
import de.marcely.fytplusplus.events.EventLog
import de.marcely.fytplusplus.util.AppScope
import de.marcely.fytplusplus.util.DeviceState
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * @param tenths the current voltage, null if it isn't known
 * @param isMissing the unit is on, but doesn't tell the voltage
 */
data class BatteryState(val isRunning: Boolean = false, val tenths: Int? = null, val isMissing: Boolean = false)

/**
 * Watches the voltage of the car battery, warns once per drive if it is low, and keeps a history of it.
 *
 * The unit's power controller measures its supply all the time. `com.syu.ms` passes each change on, as whole
 * tenths of a volt, so nothing has to be asked for.
 *
 * Made to never cost any battery itself: it only runs while the car and the display are on. Otherwise there is no
 * loop, no timer, no alarm and no connection to the firmware, only receivers that wait for the next start. It never
 * holds a wake lock. [de.marcely.fytplusplus.util.AccListenerService] keeps the process alive for it.
 */
object BatteryMonitor {
    private const val TAG = "BatteryMonitor"

    private const val MODULE_MAIN = 0

    /** `U_CAR_BATTERY_VATAGE` in the firmware's apps. */
    private const val UPDATE_BATTERY_VOLTAGE = 114

    /** In km/h, from the car or from GPS. */
    private const val UPDATE_SPEED = 101

    private const val MODULE_CANBUS = 7

    /** `U_DRIVER_ON_RIGHT` in the firmware's apps. */
    private const val UPDATE_DRIVER_ON_RIGHT = 1003

    /** `U_ENGINE_SPEED`; stays 0 with a canbox that doesn't report it. */
    private const val UPDATE_ENGINE_SPEED = 1032

    /** How often the history gets a new entry. The first comes a minute after the start. */
    internal const val RECORD_INTERVAL_MS = 5 * 60_000L

    /** The voltage comes right after connecting, if at all. Leaves time for the unit to boot. */
    private const val MISSING_AFTER_MS = 20_000L

    /**
     * [SyuLink] gives up on a service that isn't ready after about 48 seconds. Without another try, a slow boot
     * would mean no warning for the whole drive. Not for ever: a firmware can lack the module for good, and all
     * links share one thread.
     */
    private const val RECONNECT_MS = 2 * 60_000L
    private const val MAX_RECONNECTS = 5

    /** After a shorter break without an ACC OFF, only the display was off. */
    private const val NEW_DRIVE_AFTER_MS = 10 * 60_000L

    private val _state = MutableStateFlow(BatteryState())
    val state: StateFlow<BatteryState> = _state.asStateFlow()

    private val _revision = MutableStateFlow(0)

    /** Changes whenever the history got a new entry. */
    val revision: StateFlow<Int> = _revision.asStateFlow()

    /** Held by the job as long as it runs: one that was cancelled may still be writing. */
    private val watchLock = Mutex()

    /** On which side the driver sits, as set in the head unit. The left until it tells otherwise. */
    @Volatile
    var isDriverOnRight = false
        private set

    // Guarded by this.
    private var job: Job? = null
    private var link: SyuLink? = null

    /** All that is nice to know. On its own, so that a unit without it doesn't affect the voltage. */
    private var sideLink: SyuLink? = null
    private var displayReceiver: BroadcastReceiver? = null
    private var isPageOpen = false
    private var stoppedAt = 0L
    private var isNewDrive = true
    private var history: BatteryHistory? = null

    @Volatile
    private var isConnected = false

    // Only used by the job.
    private val detector = LowVoltageDetector()

    /**
     * Starts or stops, according to the settings and whether the car is on. Cheap and safe to call repeatedly:
     * whenever one of them may have changed.
     */
    @Synchronized
    fun update(context: Context) {
        val app = context.applicationContext ?: context
        val isWanted = isPageOpen || PreferenceManager.getInstance(app).isLowBatteryWarningEnabled
        listenToDisplay(app, isWanted)
        if (DeviceState.isAccOff()) isNewDrive = true
        val shouldRun = isWanted && DeviceState.isCarOn(app)
        if (shouldRun == (job?.isActive == true)) return
        if (shouldRun) start(app) else stop()
    }

    fun setPageOpen(context: Context, isOpen: Boolean) {
        synchronized(this) { isPageOpen = isOpen }
        update(context)
    }

    @Synchronized
    private fun start(context: Context) {
        val now = SystemClock.elapsedRealtime()
        val isNew = isNewDrive || now - stoppedAt >= NEW_DRIVE_AFTER_MS
        isNewDrive = false
        _state.value = BatteryState(isRunning = true)
        link = SyuLink(
            context, TAG, mapOf(MODULE_MAIN to listOf(UPDATE_BATTERY_VOLTAGE)),
            onStatus = { status, _ ->
                isConnected = status == SyuLink.Status.CONNECTED
                // The last voltage says nothing anymore once the firmware's service is gone.
                if (status != SyuLink.Status.CONNECTED) _state.update { it.copy(tenths = null) }
            }
        ) { _, _, ints, _ ->
            val tenths = ints?.firstOrNull()?.let(CarBattery::fromUnit)
            if (tenths != null) _state.update { if (it.isRunning) it.copy(tenths = tenths, isMissing = false) else it }
        }.also { it.connect() }
        val engine = EngineWatch()
        sideLink = SyuLink(
            context, TAG,
            mapOf(
                MODULE_CANBUS to listOf(UPDATE_DRIVER_ON_RIGHT, UPDATE_ENGINE_SPEED),
                MODULE_MAIN to listOf(UPDATE_SPEED)
            ),
            needsAll = false
        ) { module, code, ints, _ ->
            val value = ints?.firstOrNull() ?: return@SyuLink
            when {
                module == MODULE_MAIN -> engine.onSpeed(value, SystemClock.elapsedRealtime())
                code == UPDATE_ENGINE_SPEED -> engine.onEngineSpeed(value, SystemClock.elapsedRealtime())
                else -> isDriverOnRight = value != 0
            }
        }.also { it.connect() }
        job = AppScope.scope.launch {
            watchLock.withLock {
                if (isNew) detector.onNewDrive() else detector.onInterrupted()
                watch(context, engine, onSince = now)
            }
        }
    }

    @Synchronized
    private fun stop() {
        stoppedAt = SystemClock.elapsedRealtime()
        job?.cancel()
        job = null
        link?.disconnect()
        link = null
        sideLink?.disconnect()
        sideLink = null
        _state.value = BatteryState()
        LowBatteryOverlay.close()
    }

    /** @param current the job that asks for it, which may have been stopped meanwhile */
    @Synchronized
    private fun reconnect(current: Job) {
        if (job !== current) return
        Log.i(TAG, "No connection yet, trying again")
        listOfNotNull(link, sideLink).forEach {
            it.disconnect()
            it.connect()
        }
    }

    /** ACC ON and OFF come from [de.marcely.fytplusplus.ui.autostart.AutoStartReceiver]. */
    private fun listenToDisplay(context: Context, isWanted: Boolean) {
        val current = displayReceiver
        if (isWanted == (current != null)) return
        if (current != null) {
            context.unregisterReceiver(current)
            displayReceiver = null
            return
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = update(context)
        }
        // Only protected broadcasts, which nobody else can send.
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON) })
        displayReceiver = receiver
    }

    private suspend fun watch(context: Context, engine: EngineWatch, onSince: Long) {
        val prefs = PreferenceManager.getInstance(context)
        val unsaved = mutableListOf<Int>()
        var saveAt = onSince + LowVoltageDetector.MIN_ON_MS
        var reconnectAt = onSince + RECONNECT_MS
        var reconnects = 0
        try {
            while (true) {
                delay(LowVoltageDetector.SAMPLE_INTERVAL_MS)
                try {
                    val now = SystemClock.elapsedRealtime()
                    val tenths = _state.value.tenths
                    if (tenths == null && now - onSince >= MISSING_AFTER_MS) _state.update { it.copy(isMissing = true) }
                    if (!isConnected && now >= reconnectAt && reconnects < MAX_RECONNECTS) {
                        reconnects++
                        reconnectAt = now + RECONNECT_MS
                        reconnect(currentCoroutineContext().job)
                    }
                    // With only the page open, it is shown but nothing else.
                    if (!prefs.isLowBatteryWarningEnabled) {
                        unsaved.clear()
                        continue
                    }
                    // If wanted, only what is measured with the engine running counts.
                    val counts = !prefs.isLowBatteryOnlyWhenRunning || engine.isRunning(now)
                    detector.onSample(tenths.takeIf { counts }, now - onSince, prefs.lowBatteryLimit)?.let { warn(context, it, prefs.lowBatteryLimit) }

                    if (tenths != null) unsaved += tenths
                    if (now >= saveAt) {
                        saveAt = now + RECORD_INTERVAL_MS
                        save(context, prefs, unsaved)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Check failed", e)
                }
            }
        } finally {
            // The end of the drive.
            save(context, prefs, unsaved)
        }
    }

    private suspend fun warn(context: Context, tenths: Int, limit: Int) {
        Log.i(TAG, "Low: $tenths, limit $limit")
        EventLog.add(
            EventCategory.CAR, EventLevel.WARNING, str(R.string.battery_monitor_car_battery_low),
            str(R.string.battery_monitor_your_limit, CarBattery.format(tenths), CarBattery.format(limit))
        )
        withContext(Dispatchers.Main) { LowBatteryOverlay.show(context, tenths) }
    }

    /** Blocking. Leaves [voltages] empty; too few of them to mean anything are dropped. */
    private fun save(context: Context, prefs: PreferenceManager, voltages: MutableList<Int>) {
        if (prefs.isBatteryHistoryEnabled && voltages.size >= LowVoltageDetector.SAMPLES) {
            try {
                history(context).add(BatteryRecord(System.currentTimeMillis(), CarBattery.median(voltages)))
                _revision.update { it + 1 }
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't write the history", e)
            }
        }
        voltages.clear()
    }

    /** Blocking. Oldest first. */
    fun readHistory(context: Context): List<BatteryRecord> = try {
        history(context).read()
    } catch (e: Exception) {
        Log.e(TAG, "Couldn't read the history", e)
        emptyList()
    }

    @Synchronized
    private fun history(context: Context): BatteryHistory =
        history ?: BatteryHistory(File(context.applicationContext.filesDir, "battery_history.csv")).also { history = it }
}
