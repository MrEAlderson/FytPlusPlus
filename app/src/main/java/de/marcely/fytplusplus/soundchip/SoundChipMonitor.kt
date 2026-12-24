package de.marcely.fytplusplus.soundchip

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.canbus.SyuLink
import de.marcely.fytplusplus.events.EventCategory
import de.marcely.fytplusplus.events.EventLevel
import de.marcely.fytplusplus.events.EventLog
import de.marcely.fytplusplus.shell.AccessMode
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.AppScope
import de.marcely.fytplusplus.util.DeviceState
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class SoundChipState(
    val phase: Phase = Phase.CHECKING,
    /** Sample rate of the optical output, null until read. */
    val opticalKhz: Int? = null,
    /** What came back instead of a usable answer, null while the chip can be read. */
    val problem: String? = null,
    /** elapsedRealtime of the latest answer, 0 = none yet. */
    val readAt: Long = 0,
    /** Repairing it didn't last, so it is left alone until the next start of the car. */
    val hasGivenUp: Boolean = false,
    /** It was just repaired: the firmware takes a few seconds more to let the sound through. */
    val isSoundReturning: Boolean = false
) {
    enum class Phase {
        CHECKING,

        /** No AK7739 in this unit. */
        UNSUPPORTED,

        /** The car or the unit is off: the chip may be without power. */
        PAUSED,
        WORKING,

        /** Something is off, waiting to be sure. */
        SUSPICIOUS,
        DROPPED,
        REPAIRING,

        /** No usable answer, e.g. while root isn't there yet. */
        UNREADABLE,

        /** Never seen working with this firmware, and not what is expected. Could be fine all the same. */
        UNFAMILIAR
    }
}

/**
 * Notices when the sound chip lost its settings, which leaves the unit without any sound, and has it set up
 * again. Short dips of the supply do this, typically when the engine starts. The firmware's own check misses
 * them: it only remembers whether the last setup went well.
 *
 * Runs while it is switched on or its page is open, and only looks while the car and the unit are on.
 * [de.marcely.fytplusplus.util.AccListenerService] keeps the process alive for it.
 */
object SoundChipMonitor {
    private const val TAG = "SoundChipMonitor"

    private const val INTERVAL_MS = 3_000L
    private const val SUSPICIOUS_INTERVAL_MS = 1_000L

    /**
     * While parked, too. Such a check only looks at the display and ACC. It notices what no broadcast tells: a
     * missed ACC ON, and the unit's own standby.
     */
    private const val IDLE_INTERVAL_MS = 5_000L
    private const val UNSUPPORTED_INTERVAL_MS = 60_000L

    /** After this long the firmware is done setting the chip up, also after a cold start. */
    private const val SETTLE_MS = 15_000L

    private const val REPAIR_MAX_MS = 15_000L

    /** From when the chip runs again until `com.syu.ms` unmutes it. */
    private const val SOUND_RETURNS_MS = 5_000L

    /** More missing uptime than this means the unit was suspended. */
    private const val SUSPEND_DETECT_MS = 5_000L

    private const val MODULE_MAIN = 0

    /** 1 while the unit is on, 0 in standby. */
    private const val UPDATE_UNIT_ON = 1

    private val _state = MutableStateFlow(SoundChipState())
    val state: StateFlow<SoundChipState> = _state.asStateFlow()

    /** Held by the job as long as it runs: one that was cancelled may still wait for the shell. */
    private val watchLock = Mutex()

    // Guarded by this.
    private var job: Job? = null
    private var link: SyuLink? = null
    private var isPageOpen = false

    /** Null until the firmware reported it: then the display alone has to do. */
    @Volatile
    private var isUnitOn: Boolean? = null

    // Only used by the job.
    private var chip: SoundChip? = null
    private val detector = DropDetector()
    private val budget = RepairBudget()
    private val accessRetry = AccessRetry()
    private var isDropReported = false
    private var repairedAt = 0L

    /** Starts or stops according to the preferences and whether the page is open. */
    @Synchronized
    fun apply(context: Context) {
        val appContext = context.applicationContext ?: context
        val prefs = PreferenceManager.getInstance(appContext)
        if (!prefs.isSoundChipMonitorEnabled && !isPageOpen) {
            job?.cancel()
            job = null
            link?.disconnect()
            link = null
            isUnitOn = null
            return
        }
        if (job?.isActive == true) return
        link = SyuLink(appContext, TAG, mapOf(MODULE_MAIN to listOf(UPDATE_UNIT_ON))) { _, _, ints, _ ->
            ints?.firstOrNull()?.let { isUnitOn = it != 0 }
        }.also { it.connect() }
        job = AppScope.scope.launch { watchLock.withLock { watch(appContext, prefs) } }
    }

    fun setPageOpen(context: Context, isOpen: Boolean) {
        synchronized(this) { isPageOpen = isOpen }
        apply(context)
    }

    private suspend fun watch(context: Context, prefs: PreferenceManager) {
        var wasUsable = false
        var asleepBefore = asleepMillis()
        while (true) {
            val pause = try {
                val asleep = asleepMillis()
                if (asleep - asleepBefore > SUSPEND_DETECT_MS) wasUsable = false
                asleepBefore = asleep

                if (!isUsable(context)) {
                    wasUsable = false
                    show(SoundChipState.Phase.PAUSED)
                    IDLE_INTERVAL_MS
                } else {
                    val hasJustStarted = !wasUsable
                    wasUsable = true
                    check(context, prefs, hasJustStarted)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Check failed", e)
                IDLE_INTERVAL_MS
            }
            delay(pause)
        }
    }

    /** @return how long to wait before the next check */
    private suspend fun check(context: Context, prefs: PreferenceManager, hasJustStarted: Boolean): Long {
        if (hasJustStarted) {
            detector.settle(SystemClock.uptimeMillis() + SETTLE_MS)
            budget.reset()
            _state.update { it.copy(hasGivenUp = false) }
        }
        // Asked for by the selected mode only: root must not bring up a prompt by itself.
        if (SUExecutor.activeMode.value != AccessMode.ROOT || !hasRoot()) {
            show(SoundChipState.Phase.UNREADABLE)
            return IDLE_INTERVAL_MS
        }
        val chip = findChip(context)
        if (chip == null) {
            // Also the answer if root was lost meanwhile, so it is asked again.
            val isRootMissing = !hasRoot(isDoubtful = true)
            show(if (isRootMissing) SoundChipState.Phase.UNREADABLE else SoundChipState.Phase.UNSUPPORTED)
            return if (isRootMissing) IDLE_INTERVAL_MS else UNSUPPORTED_INTERVAL_MS
        }

        val reading = chip.read()
        remember(reading)
        if (reading.health == ChipHealth.UNKNOWN) hasRoot(isDoubtful = true)
        val firmware = firmwareId(context)
        return when (detector.onReading(reading.health, SystemClock.uptimeMillis())) {
            DropDetector.Verdict.HEALTHY -> {
                if (prefs.soundChipFirmware != firmware) prefs.soundChipFirmware = firmware
                if (isDropReported) {
                    isDropReported = false
                    log(EventLevel.INFO, str(R.string.sound_chip_monitor_sound_chip_works_again), str(R.string.sound_chip_monitor_firmware_set_up_itself))
                }
                val isSoundReturning = _state.value.isSoundReturning &&
                    SystemClock.uptimeMillis() - repairedAt < SOUND_RETURNS_MS
                _state.update { it.copy(hasGivenUp = false, isSoundReturning = isSoundReturning) }
                show(SoundChipState.Phase.WORKING)
                INTERVAL_MS
            }
            DropDetector.Verdict.UNCLEAR -> {
                val isUnknown = reading.health == ChipHealth.UNKNOWN
                show(if (isUnknown) SoundChipState.Phase.UNREADABLE else SoundChipState.Phase.CHECKING)
                if (isUnknown) IDLE_INTERVAL_MS else INTERVAL_MS
            }
            DropDetector.Verdict.SUSPICIOUS -> {
                show(SoundChipState.Phase.SUSPICIOUS)
                SUSPICIOUS_INTERVAL_MS
            }
            DropDetector.Verdict.DROPPED -> {
                if (prefs.soundChipFirmware != firmware) {
                    // Maybe it just uses other settings. Repairing it for that would never end.
                    show(SoundChipState.Phase.UNFAMILIAR)
                    return IDLE_INTERVAL_MS
                }
                onDropped(context, prefs, reading)
                INTERVAL_MS
            }
        }
    }

    private suspend fun onDropped(context: Context, prefs: PreferenceManager, reading: ChipReading) {
        show(SoundChipState.Phase.DROPPED)
        // With only the page open it is shown, but not acted upon.
        if (!prefs.isSoundChipMonitorEnabled) return
        if (!isDropReported) {
            isDropReported = true
            val what = if (reading.health == ChipHealth.SILENT) str(R.string.sound_chip_monitor_doesnt_answer) else str(R.string.sound_chip_monitor_lost_settings)
            log(EventLevel.WARNING, str(R.string.sound_chip_monitor_sound_chip_stopped_working), "$what (${reading.describe()})")
        }
        // Until the car is started again, or the chip works after all.
        if (_state.value.hasGivenUp) return
        val now = SystemClock.uptimeMillis()
        if (budget.mayRepair(now)) {
            budget.onRepair(now)
            repair(context)
        } else {
            _state.update { it.copy(hasGivenUp = true) }
            log(
                EventLevel.ERROR, str(R.string.sound_chip_monitor_sound_chip_cant_be_repaired),
                str(R.string.sound_chip_monitor_repairs_didnt_last_next_try, RepairBudget.MAX_REPAIRS)
            )
        }
    }

    private suspend fun repair(context: Context) {
        show(SoundChipState.Phase.REPAIRING)
        val outcome = try {
            reload(context)
        } catch (e: CancellationException) {
            show(SoundChipState.Phase.CHECKING)
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Repair failed", e)
            Outcome.NOT_TOLD
        }
        // Counts from the start again, whatever came of it.
        detector.settle(SystemClock.uptimeMillis())
        when (outcome) {
            Outcome.REPAIRED -> {
                isDropReported = false
                repairedAt = SystemClock.uptimeMillis()
                _state.update { it.copy(isSoundReturning = true) }
                show(SoundChipState.Phase.WORKING)
                log(EventLevel.SUCCESS, str(R.string.sound_chip_monitor_sound_chip_repaired))
            }
            Outcome.NOT_BACK -> {
                show(SoundChipState.Phase.DROPPED)
                log(EventLevel.ERROR, str(R.string.sound_chip_monitor_sound_chip_didnt_come_back), str(R.string.sound_chip_monitor_firmware_didnt_set_up_within, REPAIR_MAX_MS / 1000))
            }
            Outcome.NOT_TOLD -> {
                show(SoundChipState.Phase.DROPPED)
                log(EventLevel.ERROR, str(R.string.sound_chip_monitor_sound_chip_not_repaired), str(R.string.sound_chip_monitor_firmware_could_not_be_told))
            }
            Outcome.INTERRUPTED -> show(SoundChipState.Phase.PAUSED)
        }
    }

    private enum class Outcome {
        REPAIRED, NOT_BACK, NOT_TOLD,

        /** The car or the unit was switched off meanwhile. */
        INTERRUPTED
    }

    private suspend fun reload(context: Context): Outcome {
        val chip = findChip(context) ?: return Outcome.NOT_TOLD
        if (!isUsable(context)) return Outcome.INTERRUPTED
        // If that is unsure, the chip tells: another reload could interrupt this one.
        if (chip.reload() == SoundChip.Reload.FAILED) return Outcome.NOT_TOLD

        val start = SystemClock.uptimeMillis()
        var goodReadings = 0
        while (goodReadings < 2) {
            if (SystemClock.uptimeMillis() - start >= REPAIR_MAX_MS) return Outcome.NOT_BACK
            delay(SUSPICIOUS_INTERVAL_MS)
            if (!isUsable(context)) return Outcome.INTERRUPTED
            val reading = chip.read()
            remember(reading)
            goodReadings = if (reading.health == ChipHealth.RUNNING) goodReadings + 1 else 0
        }
        return Outcome.REPAIRED
    }

    /**
     * Blocking. Asks again by itself: [SUExecutor] stops half a minute after the start of the process, and su can
     * come up later than that.
     *
     * @param isDoubtful root was there, but something that needs it didn't work
     */
    private fun hasRoot(isDoubtful: Boolean = false): Boolean {
        if (SUExecutor.isAccessActive.value && !isDoubtful) return true
        if (SUExecutor.isInitialCheckDone.value && accessRetry.mayAsk(SystemClock.uptimeMillis())) {
            SUExecutor.refreshActiveStatus()
        }
        return SUExecutor.isAccessActive.value
    }

    /** Null if the unit has another one, or while that can't be told. */
    private fun findChip(context: Context): SoundChip? =
        chip ?: SoundChip(context).takeIf { it.isPresent() }?.also { chip = it }

    private fun remember(reading: ChipReading) {
        _state.update {
            if (reading.health == ChipHealth.UNKNOWN) return@update it.copy(problem = reading.describe())
            it.copy(
                readAt = SystemClock.elapsedRealtime(),
                opticalKhz = reading.opticalKhz ?: it.opticalKhz,
                problem = null
            )
        }
    }

    private fun show(phase: SoundChipState.Phase) = _state.update { it.copy(phase = phase) }

    private fun log(level: EventLevel, title: String, detail: String? = null) =
        EventLog.add(EventCategory.SOUND, level, title, detail)

    /** The firmware switches the chip off together with the display, and in standby. */
    private fun isUsable(context: Context) = DeviceState.isCarOn(context) && isUnitOn != false

    /**
     * Another version may set the chip up differently. Not to be remembered for the drive: `com.syu.ms` can be
     * updated meanwhile, and must be seen working again before anything is repaired.
     */
    private fun firmwareId(context: Context): String {
        val ms = try {
            context.packageManager.getPackageInfo(SyuLink.MS_PACKAGE, 0).longVersionCode
        } catch (_: Exception) {
            0L
        }
        return "${Build.VERSION.INCREMENTAL}/$ms"
    }

    private fun asleepMillis() = SystemClock.elapsedRealtime() - SystemClock.uptimeMillis()
}
