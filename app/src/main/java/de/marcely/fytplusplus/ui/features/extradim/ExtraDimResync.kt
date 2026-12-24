package de.marcely.fytplusplus.ui.features.extradim

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.annotation.StringRes
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.events.EventCategory
import de.marcely.fytplusplus.ui.features.wifi.WifiShellOutput
import de.marcely.fytplusplus.events.EventLevel
import de.marcely.fytplusplus.events.EventLog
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
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Re-applies Android's Extra Dim (Reduce Bright Colors) to the display after a wake-up or boot.
 *
 * Why the setting and the screen drift apart on the DUDU7 (Android 13):
 *  - Extra Dim is a color matrix: ColorDisplayService hands it to SurfaceFlinger, which passes it
 *    to the hardware composer. Every step forwards only *changes*: SettingsProvider does not notify
 *    when an app writes the value the setting already has, ColorDisplayService never re-applies on
 *    screen on, DisplayTransformManager skips an unchanged matrix, and SurfaceFlinger sends the
 *    matrix to the hardware composer only when it changed (not again when the display powers on).
 *  - The display hardware loses the matrix when the panel powers down (ACC-off sleep, boot) or does
 *    not take one sent while the panel is off. Afterwards the setting says on while the screen is
 *    bright (or off while it is still dim), and writing the same value again changes nothing.
 *
 * Fix: once the display has been on for a moment, push the current state through the whole chain
 * again with a real change that can't be seen:
 *  - Extra Dim on: intensity one step lower, then back.
 *  - Extra Dim off: intensity 1 (almost no dimming), on, off, intensity back. Only when Extra Dim
 *    was on when the car was switched off (or that is unknown): only then can the panel still be dim.
 *  - ColorDisplayService itself out of step with the setting: the opposite value, then the setting's.
 * Each step waits until ColorDisplayService has taken it (`dumpsys color_display`) and a frame has
 * been composed, so the hardware composer receives every matrix. If another app changes Extra Dim
 * meanwhile, FYT++ stops and leaves that app's values alone.
 *
 * Power: once per ACC ON / boot, only while the car is on, a handful of shell commands, no wake lock.
 * At ACC OFF it only records whether Extra Dim was on (one shell read, no waiting).
 */
object ExtraDimResync {
    private const val TAG = "ExtraDimResync"

    internal const val KEY_ACTIVATED = "reduce_bright_colors_activated"
    internal const val KEY_LEVEL = "reduce_bright_colors_level"

    /** Extra Dim state when the car was switched off ([PreferenceManager.extraDimStateAtSleep]). */
    const val SLEEP_STATE_NONE = -1
    const val SLEEP_STATE_OFF = 0
    const val SLEEP_STATE_ON = 1
    const val SLEEP_STATE_UNKNOWN = 2

    enum class Trigger(@param:StringRes private val labelRes: Int) {
        /** ACC ON / boot: waits for the display, then re-applies. */
        WAKE(R.string.extra_dim_resync_wake_up),

        /** "Re-apply now" in the Extra Dim details: right away, also with the option switched off. */
        MANUAL(R.string.extra_dim_resync_manual_re_apply);

        val label: String get() = str(labelRes)
    }

    data class Status(val isRunning: Boolean, val message: String, val atMillis: Long)

    /** Extra Dim as ColorDisplayService holds it in memory (`dumpsys color_display`). */
    data class ServiceState(val isAvailable: Boolean, val isActivated: Boolean?, val strength: Int?)

    /** Output of `settings get`: [value] is null when the setting is not set. */
    data class SettingValue(val value: Int?)

    private const val CAR_ON_WAIT_MS = 60_000L
    private const val CAR_ON_POLL_MS = 500L

    /** After the display comes on: time for the panel and hardware composer to power up, and for other apps to apply their values. */
    private const val SETTLE_AFTER_WAKE_MS = 2_000L

    /**
     * Cold boot: FYT++ only starts at BOOT_COMPLETED, by which time the panel and hardware composer
     * have been up for a long while (~40 s), so waiting for them to power up would only delay Extra Dim.
     */
    private const val SETTLE_AFTER_BOOT_MS = 1_000L

    private const val WAKE_ACCESS_WAIT_MS = 30_000L
    private const val MANUAL_ACCESS_WAIT_MS = 1_000L

    private const val STEP_TIMEOUT_MS = 2_000L
    private const val STEP_POLL_MS = 100L

    /** After ColorDisplayService took a step: its apply message plus a composed frame. */
    private const val FRAME_SETTLE_MS = 250L

    /** Intensity used for the "off" pulse: about 0.25 % dimmer, not visible. */
    internal const val PULSE_LEVEL = 1

    /** Without a recorded ACC OFF, a wake-up this soon after boot is a cold start (the display starts untinted). */
    internal const val FRESH_BOOT_MS = 3 * 60_000L

    private val lock = Any()

    /** Guarded by [lock]. */
    private var job: Job? = null

    /** Guarded by [lock]. elapsedRealtime of the last cold-boot run; 0 = none in this process. */
    private var lastColdBootRunAt = 0L

    private val _status = MutableStateFlow<Status?>(null)

    /** Live progress and the outcome of the latest run in this process. */
    val status: StateFlow<Status?> = _status.asStateFlow()

    /** Starts a run unless one is already running. WAKE runs only with the option switched on. */
    fun start(context: Context, trigger: Trigger, coldBoot: Boolean = false): Job? {
        val appContext = context.applicationContext ?: context
        if (trigger == Trigger.WAKE && !PreferenceManager.getInstance(appContext).isExtraDimResyncEnabled) return null
        synchronized(lock) {
            if (job?.isActive == true) {
                Log.i(TAG, "$trigger: re-apply already running.")
                return null
            }
            if (coldBoot) {
                // The notification listener and BOOT_COMPLETED both report the same boot: run once.
                val now = SystemClock.elapsedRealtime()
                if (lastColdBootRunAt != 0L && now - lastColdBootRunAt in 0 until FRESH_BOOT_MS) return null
                lastColdBootRunAt = now
            }
            val newJob = AppScope.scope.launch { execute(appContext, trigger, coldBoot) }
            job = newJob
            return newJob
        }
    }

    /**
     * ACC OFF: remember whether Extra Dim is on while the display goes dark. Marked unknown first;
     * one quick shell read refines it if access is up. Nothing waits: the unit is about to suspend.
     */
    fun onAccOff(context: Context) {
        val appContext = context.applicationContext ?: context
        val prefs = PreferenceManager.getInstance(appContext)
        if (!prefs.isExtraDimResyncEnabled) return
        prefs.extraDimStateAtSleep = SLEEP_STATE_UNKNOWN
        if (!SUExecutor.isAccessActive.value) return
        AppScope.scope.launch {
            val activated = readSetting(KEY_ACTIVATED) ?: return@launch
            // A read that only completes after the wake-up would describe the new state, not the old one.
            if (!DeviceState.isAccOff()) return@launch
            val isOn = activated.value == 1
            prefs.extraDimStateAtSleep = if (isOn) SLEEP_STATE_ON else SLEEP_STATE_OFF
            Log.i(TAG, "Extra Dim at ACC OFF: ${if (isOn) "on" else "off"}.")
        }
    }

    // ------------------------------------------------------------------ pure helpers (unit tested)

    /** Parses `settings get secure <key>`; null if the output is neither an integer nor "null". */
    internal fun parseSettingOutput(output: String): SettingValue? {
        val text = output.trim()
        if (text == "null") return SettingValue(null)
        return text.toIntOrNull()?.let { SettingValue(it) }
    }

    /**
     * Parses the "Reduce bright colors:" section of `dumpsys color_display` (Android 12/13):
     * ```
     * Reduce bright colors:
     *     Activated: true
     *     mStrength = 45
     * Color mode: 0
     * ```
     * Returns null if the section is missing or unreadable.
     */
    internal fun parseServiceDump(output: String): ServiceState? {
        val lines = output.lines()
        val header = lines.indexOfFirst { it.trim() == "Reduce bright colors:" }
        if (header < 0) return null
        val section = lines.drop(header + 1)
            .takeWhile { it.isBlank() || it.first().isWhitespace() }
            .joinToString("\n")
        if (section.contains(str(R.string.common_not_available))) return ServiceState(false, null, null)
        val activated = Regex("""Activated:\s*(true|false)""").find(section)?.groupValues?.get(1)?.toBoolean()
        val strength = Regex("""mStrength\s*=\s*(-?\d+)""").find(section)?.groupValues?.get(1)?.toIntOrNull()
        if (activated == null && strength == null) return null
        return ServiceState(true, activated, strength)
    }

    /** A different intensity next to [strength], so a new matrix goes out but nothing visibly changes. */
    internal fun nudgeTarget(strength: Int): Int {
        val s = strength.coerceIn(0, 100)
        return if (s > 0) s - 1 else 1
    }

    /** With Extra Dim off: can the panel still show an old tint, so that the "off" pulse is needed? */
    internal fun shouldPulseOff(sleepState: Int, trigger: Trigger, elapsedRealtimeMs: Long): Boolean {
        if (trigger == Trigger.MANUAL) return true
        return when (sleepState) {
            SLEEP_STATE_ON, SLEEP_STATE_UNKNOWN -> true
            SLEEP_STATE_OFF -> false
            // No ACC OFF seen: right after a cold start the display has no tint; otherwise assume the worst.
            else -> elapsedRealtimeMs >= FRESH_BOOT_MS
        }
    }

    // ------------------------------------------------------------------ run

    private fun publish(isRunning: Boolean, message: String) {
        _status.value = Status(isRunning, message, System.currentTimeMillis())
    }

    private suspend fun execute(context: Context, trigger: Trigger, coldBoot: Boolean) {
        var message: String? = null
        var level: EventLevel? = null
        try {
            publish(true, str(R.string.extra_dim_resync_re_applying_extra_dim, trigger.label))
            val result = run(context, trigger, coldBoot)
            message = result.message
            level = result.level
        } catch (e: CancellationException) {
            message = str(R.string.common_stopped, e.message ?: "cancelled")
            throw e
        } catch (e: Throwable) {
            Log.e(TAG, "Re-apply failed", e)
            message = str(R.string.common_failed, e.message ?: e.javaClass.simpleName)
            level = EventLevel.ERROR
        } finally {
            val text = message ?: str(R.string.common_stopped_2)
            Log.i(TAG, text)
            publish(false, text)
            // A failed cold-boot run must not stop the other boot signal (BOOT_COMPLETED) from trying again.
            if (coldBoot && (level == EventLevel.WARNING || level == EventLevel.ERROR)) {
                synchronized(lock) { lastColdBootRunAt = 0L }
            }
            level?.let {
                val title = when (it) {
                    EventLevel.SUCCESS -> str(R.string.extra_dim_resync_extra_dim_re_applied)
                    EventLevel.INFO -> str(R.string.extra_dim_resync_extra_dim_left_as)
                    else -> str(R.string.extra_dim_resync_extra_dim_not_re_applied)
                }
                EventLog.add(EventCategory.EXTRA_DIM, it, title, str(R.string.common_trigger, text, trigger.label))
            }
            val prefs = PreferenceManager.getInstance(context)
            prefs.extraDimResyncLastStatus = text
            prefs.extraDimResyncLastAt = System.currentTimeMillis()
        }
    }

    /** @param level for the event history; null = nothing happened, no entry. */
    private class RunResult(val message: String, val level: EventLevel?)

    private suspend fun run(context: Context, trigger: Trigger, coldBoot: Boolean): RunResult {
        val startedAt = SystemClock.elapsedRealtime()
        if (trigger == Trigger.WAKE) {
            if (!awaitCarOn(context)) return RunResult(str(R.string.extra_dim_resync_skipped_display_did_not_come), null)
            delay(if (coldBoot) SETTLE_AFTER_BOOT_MS else SETTLE_AFTER_WAKE_MS)
            if (!DeviceState.isCarOn(context)) return RunResult(str(R.string.extra_dim_resync_skipped_car_was_switched_off), null)
        }
        val waitMs = if (trigger == Trigger.WAKE) WAKE_ACCESS_WAIT_MS else MANUAL_ACCESS_WAIT_MS
        if (!SUExecutor.awaitAccess(waitMs)) {
            return RunResult(str(R.string.extra_dim_resync_not_re_applied_fyt_plus), EventLevel.WARNING)
        }

        val prefs = PreferenceManager.getInstance(context)
        val sleepState = prefs.extraDimStateAtSleep
        prefs.extraDimStateAtSleep = SLEEP_STATE_NONE // Consumed by this run, whatever its outcome.

        val activated = readSetting(KEY_ACTIVATED) ?: return RunResult(str(R.string.extra_dim_resync_could_not_read_extra_dim), EventLevel.WARNING)
        val level = readSetting(KEY_LEVEL) ?: return RunResult(str(R.string.extra_dim_resync_could_not_read_extra_dim_2), EventLevel.WARNING)
        val service = readServiceState() ?: return RunResult(str(R.string.extra_dim_resync_could_not_read_extra_dims), EventLevel.WARNING)
        if (!service.isAvailable) return RunResult(str(R.string.extra_dim_resync_extra_dim_not_available_this), EventLevel.WARNING)

        val wantOn = activated.value == 1
        val outcome = when {
            service.isActivated != wantOn -> reassertActivation(wantOn)
            wantOn -> nudgeStrength(level.value, service.strength)
            shouldPulseOff(sleepState, trigger, SystemClock.elapsedRealtime()) -> pulseOff(level.value)
            else -> return RunResult(
                str(R.string.extra_dim_resync_extra_dim_off_as_was), null
            )
        }
        if (!outcome.applied) {
            val isOtherApp = outcome.message == CHANGED_BY_OTHER_APP
            return RunResult(outcome.message, if (isOtherApp) EventLevel.INFO else EventLevel.WARNING)
        }
        val seconds = String.format(Locale.US, "%.1f", (SystemClock.elapsedRealtime() - startedAt) / 1000.0)
        val after = if (trigger == Trigger.WAKE) str(R.string.extra_dim_resync_after, seconds, trigger.label) else ""
        return RunResult("${outcome.message}$after.", EventLevel.SUCCESS)
    }

    private class Outcome(val applied: Boolean, val message: String)

    private val CHANGED_BY_OTHER_APP: String
        get() = str(R.string.extra_dim_resync_extra_dim_was_changed_by)

    /** ColorDisplayService is out of step with the setting: make it read the setting again with a real change. */
    private suspend fun reassertActivation(wantOn: Boolean): Outcome {
        Log.i(TAG, "ColorDisplayService disagrees with the setting (${if (wantOn) "on" else "off"}); re-asserting it.")
        val opposite = if (wantOn) 0 else 1
        val wanted = if (wantOn) 1 else 0
        // The opposite value matches what the panel already shows, so this step is not visible.
        putSetting(KEY_ACTIVATED, opposite)
        if (awaitService { it.isActivated == !wantOn }) delay(FRAME_SETTLE_MS)
        // A failed read counts as "still ours": the wanted value must always be written back.
        val current = readActivated()
        if (current != null && current != opposite) return Outcome(false, CHANGED_BY_OTHER_APP)
        putSetting(KEY_ACTIVATED, wanted)
        val took = awaitService { it.isActivated == wantOn }
        if (!took) return Outcome(false, str(R.string.extra_dim_resync_re_sent_extra_dim_but, STEP_TIMEOUT_MS / 1000))
        delay(FRAME_SETTLE_MS)
        return Outcome(true, str(R.string.extra_dim_resync_extra_dim_re_applied_android, if (wantOn) str(R.string.common_on_3) else str(R.string.common_off_2)))
    }

    /** Extra Dim on: one intensity step away and back, so the matrix is sent to the hardware twice. */
    private suspend fun nudgeStrength(level: Int?, serviceStrength: Int?): Outcome {
        // Where the intensity ends up: the setting, or (unset) the default ColorDisplayService reports.
        val strength = level ?: serviceStrength ?: return Outcome(false, str(R.string.extra_dim_resync_could_not_read_extra_dim_2))
        val target = nudgeTarget(strength)
        putSetting(KEY_LEVEL, target)
        val took = awaitService { it.strength == target }
        if (took) delay(FRAME_SETTLE_MS)
        // A failed read counts as "still ours": the intensity must always be restored.
        val current = readSetting(KEY_LEVEL)
        if (current != null && current.value != target) return Outcome(false, CHANGED_BY_OTHER_APP)
        restoreLevel(level)
        val restored = awaitService { it.strength == strength }
        if (!took || !restored) {
            return Outcome(false, str(R.string.extra_dim_resync_re_sent_extra_dim_but, STEP_TIMEOUT_MS / 1000))
        }
        delay(FRAME_SETTLE_MS)
        return Outcome(true, str(R.string.extra_dim_resync_extra_dim_re_applied_intensity, strength))
    }

    /**
     * Extra Dim off, but the panel may still show the tint from before the sleep: send a barely
     * visible tint, then none. Extra Dim is never left on by FYT++.
     */
    private suspend fun pulseOff(level: Int?): Outcome {
        if (level != PULSE_LEVEL) {
            putSetting(KEY_LEVEL, PULSE_LEVEL)
            awaitService { it.strength == PULSE_LEVEL }
        }
        val before = readActivated()
        if (before != null && before != 0) {
            restoreLevelIfOurs(level)
            return Outcome(false, CHANGED_BY_OTHER_APP)
        }
        putSetting(KEY_ACTIVATED, 1)
        val on = awaitService { it.isActivated == true }
        if (on) delay(FRAME_SETTLE_MS)
        // Another app that switched Extra Dim on meanwhile would normally also set its own intensity.
        // A failed read counts as "still ours": Extra Dim must never be left on by FYT++.
        val current = readSetting(KEY_LEVEL)
        if (current != null && current.value != PULSE_LEVEL) return Outcome(false, CHANGED_BY_OTHER_APP)
        putSetting(KEY_ACTIVATED, 0)
        val off = awaitService { it.isActivated == false }
        if (off) delay(FRAME_SETTLE_MS)
        restoreLevelIfOurs(level)
        if (!on || !off) {
            return Outcome(false, str(R.string.extra_dim_resync_re_sent_extra_dim_off, STEP_TIMEOUT_MS / 1000))
        }
        return Outcome(true, str(R.string.extra_dim_resync_extra_dim_re_applied_off))
    }

    private fun restoreLevel(level: Int?) {
        if (level != null) putSetting(KEY_LEVEL, level) else deleteSetting(KEY_LEVEL)
    }

    /**
     * Puts the user's intensity back unless another app has set its own meanwhile. Leaving the pulse
     * intensity behind would make the next "Extra Dim on" practically invisible.
     */
    private fun restoreLevelIfOurs(level: Int?) {
        if (level == PULSE_LEVEL) return
        val current = readSetting(KEY_LEVEL)
        if (current == null || current.value == PULSE_LEVEL) restoreLevel(level)
    }

    /** `reduce_bright_colors_activated` (unset = 0), or null if it could not be read. */
    private fun readActivated(): Int? = readSetting(KEY_ACTIVATED)?.let { it.value ?: 0 }

    private suspend fun awaitCarOn(context: Context): Boolean {
        val deadline = SystemClock.elapsedRealtime() + CAR_ON_WAIT_MS
        while (!DeviceState.isCarOn(context)) {
            if (SystemClock.elapsedRealtime() >= deadline) return false
            delay(CAR_ON_POLL_MS)
        }
        return true
    }

    private suspend fun awaitService(predicate: (ServiceState) -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + STEP_TIMEOUT_MS
        while (true) {
            val state = readServiceState()
            if (state != null && predicate(state)) return true
            if (SystemClock.elapsedRealtime() >= deadline) return false
            delay(STEP_POLL_MS)
        }
    }

    // ------------------------------------------------------------------ shell

    private fun readSetting(key: String): SettingValue? {
        val result = SUExecutor.execute("settings get secure $key")
        val parsed = if (result.isSuccess && !WifiShellOutput.looksLikeError(result.stderr)) {
            parseSettingOutput(result.stdout)
        } else {
            null
        }
        if (parsed == null) {
            Log.w(TAG, "Could not read $key (${result.exitCode}): ${result.stderr.ifBlank { result.stdout }.take(200)}")
        }
        return parsed
    }

    private fun putSetting(key: String, value: Int) {
        val result = SUExecutor.execute("settings put secure $key $value")
        if (!result.isSuccess) Log.w(TAG, "Could not set $key=$value (${result.exitCode}): ${result.stderr.take(200)}")
    }

    private fun deleteSetting(key: String) {
        val result = SUExecutor.execute("settings delete secure $key")
        if (!result.isSuccess) Log.w(TAG, "Could not delete $key (${result.exitCode}): ${result.stderr.take(200)}")
    }

    /** Whether the device has Extra Dim, null if that can't be told. Blocking. */
    internal fun isAvailable(): Boolean? = readServiceState()?.isAvailable

    private fun readServiceState(): ServiceState? {
        val result = SUExecutor.execute("dumpsys color_display")
        if (!result.isSuccess) {
            Log.w(TAG, "dumpsys color_display failed (${result.exitCode}): ${result.stderr.take(200)}")
            return null
        }
        return parseServiceDump(result.stdout)
    }
}
