package de.marcely.fytplusplus.deepsleep

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.SystemProperties
import de.marcely.fytplusplus.events.EventCategory
import de.marcely.fytplusplus.events.EventLevel
import de.marcely.fytplusplus.events.EventLog
import de.marcely.fytplusplus.shell.CommandResult
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.AccListenerService
import de.marcely.fytplusplus.util.AppScope
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Measures how much the unit really sleeps while it is parked, whether or not [DeepSleepHook] is on:
 * Android's uptime clock stands still while the processor is suspended, its elapsed-time clock doesn't.
 *
 * It also is the safety net of the hook. If the unit had to start anew soon after it was parked, it may not
 * have woken up again, and the feature switches itself off.
 */
object SleepMonitor {
    private const val TAG = "SleepMonitor"

    /** Shorter times say nothing: the lock is only released a minute into it. */
    internal const val MIN_DURATION_MS = 10 * 60_000L

    /** Someone who has to reset the unit because it didn't wake up properly does so within this time. */
    private const val FRAGILE_MS = 3 * 60_000L

    /** Awake time after which a unit that should sleep is asked what keeps it awake. */
    private const val BLOCKER_CHECK_MS = 5 * 60_000L
    private const val ACCESS_WAIT_MS = 45_000L

    /** One at a time, in order. */
    private val worker = Dispatchers.IO.limitedParallelism(1)

    private val _revision = MutableStateFlow(0)

    /** Changes whenever there is something new to show. */
    val revision: StateFlow<Int> = _revision.asStateFlow()

    private class Clocks(
        val wall: Long = System.currentTimeMillis(),
        val elapsed: Long = SystemClock.elapsedRealtime(),
        val uptime: Long = SystemClock.uptimeMillis()
    )

    /** Called once, when the process starts. */
    fun register(context: Context) {
        val app = context.applicationContext ?: context
        val handler = Handler(Looper.getMainLooper())
        val checkBlockers = Runnable { launch("Blocker check") { noteBlockers(app) } }
        val endFragile = Runnable { launch("Probation") { SleepStore(app).fragileBoot = null } }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val clocks = Clocks()
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        launch("Parking") { onDisplayOff(app, clocks) }
                        handler.removeCallbacks(checkBlockers)
                        handler.postDelayed(checkBlockers, BLOCKER_CHECK_MS)
                    }
                    Intent.ACTION_SCREEN_ON -> {
                        handler.removeCallbacks(checkBlockers)
                        launch("Wake-up") { onDisplayOn(app, clocks) }
                        handler.removeCallbacks(endFragile)
                        handler.postDelayed(endFragile, FRAGILE_MS)
                    }
                    Intent.ACTION_TIME_CHANGED -> launch("Clock change") { judgeRestart(app, clocks, isLastChance = false) }
                }
            }
        }
        // Only protected broadcasts, which nobody else can send.
        app.registerReceiver(receiver, IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_TIME_CHANGED)
        })

        val clocks = Clocks()
        val isDisplayOn = isDisplayOn(app)
        handler.postDelayed(endFragile, FRAGILE_MS)
        launch("Start") {
            judgeRestart(app, clocks, isLastChance = false)
            val store = SleepStore(app)
            if (store.fragileBoot.let { it != null && it != bootCount(app) }) {
                store.fragileBoot = null
                trip(app, str(R.string.sleep_monitor_unit_was_restarted_right_after))
            }
            val mark = store.mark
            when {
                // Same start of the unit, but the wake-up was missed: when it was is unknown.
                mark != null && !isFromEarlierStart(app, mark, clocks) && isDisplayOn -> store.mark = null
                // The firmware's cleanup ended the process right before the display went off.
                mark == null && !isDisplayOn -> onDisplayOff(app, clocks)
            }
            // Switching off needs root, which may not have been there the last time.
            if (store.isTripped && readProperty(DeepSleepHook.PROP_ENABLED) != "0") switchOff(app)
        }
    }

    private fun launch(what: String, block: suspend () -> Unit) {
        AppScope.scope.launch(worker) {
            try {
                block()
            } catch (e: Exception) {
                Log.w(TAG, "$what failed", e)
            }
        }
    }

    private fun onDisplayOff(context: Context, now: Clocks) {
        judgeRestart(context, now, isLastChance = true)
        val store = SleepStore(context)
        // Parked again: it was in use, and from here on the new mark watches over it.
        store.fragileBoot = null
        // Kept at once, with what is known without the shell. That can take long, and the firmware's cleanup
        // often ends the process right now.
        val status = SystemProperties.get(DeepSleepHook.PROP_STATUS)
        val mark = ParkMark(
            now.wall, now.elapsed, now.uptime, bootCount(context), wasSwitchedOn(context),
            HookStatus.parse(status)?.releases ?: 0
        )
        store.mark = mark
        if (!status.isNullOrEmpty()) return
        // Android may hide it from apps; the shell sees it.
        val releases = hookStatus()?.releases ?: return
        if (releases != mark.releases) store.mark = mark.copy(releases = releases)
    }

    private fun onDisplayOn(context: Context, now: Clocks) {
        val store = SleepStore(context)
        val mark = store.mark ?: return
        if (isFromEarlierStart(context, mark, now)) return // judgeRestart takes care of it
        store.mark = null
        val record = mark.finish(now.wall, now.elapsed, now.uptime, hookStatus()?.releases ?: 0)
        if (record.wasReleased) store.fragileBoot = mark.boot
        if (record.durationMs < MIN_DURATION_MS) return
        store.add(record)
        _revision.value++
    }

    private fun noteBlockers(context: Context) {
        val store = SleepStore(context)
        val mark = store.mark ?: return
        if (isDisplayOn(context) || !SUExecutor.isAccessActive.value) return
        store.mark = mark.copy(blockers = LockProbe.read()?.others.orEmpty().take(MAX_BLOCKERS))
    }

    /** @param isLastChance decide now, even if the clock can't tell how long the unit was parked */
    private fun judgeRestart(context: Context, now: Clocks, isLastChance: Boolean) {
        val store = SleepStore(context)
        val mark = store.mark ?: return
        if (!isFromEarlierStart(context, mark, now)) return
        val parkedMs = mark.parkedUntilRestart(now.wall, now.elapsed)
        if (parkedMs == null && !isLastChance) return
        store.mark = null
        if (parkedMs != null) {
            store.add(SleepRecord(now.wall - now.elapsed, parkedMs, 0, wasReleased = mark.isOn, isRestart = true))
        }
        // Without a duration, the worst is assumed.
        val isSuspicious = parkedMs == null || RestartCause.of(parkedMs) == RestartCause.SUSPICIOUS
        if (mark.isOn && isSuspicious) trip(context, str(R.string.sleep_monitor_unit_started_anew_instead_waking))
        _revision.value++
    }

    /** For when it was on: only a certain "off" since then speaks against it. */
    private fun trip(context: Context, reason: String) {
        val store = SleepStore(context)
        if (store.isTripped || readProperty(DeepSleepHook.PROP_ENABLED) == "0") return
        store.isTripped = true
        EventLog.add(EventCategory.SYSTEM, EventLevel.WARNING, str(R.string.sleep_monitor_real_sleep_switched_itself_off), reason)
        launch("Switching off") { switchOff(context) }
    }

    private fun isFromEarlierStart(context: Context, mark: ParkMark, now: Clocks) =
        mark.boot != bootCount(context) || mark.elapsed > now.elapsed

    private suspend fun switchOff(context: Context) {
        PreferenceManager.getInstance(context).isDeepSleepEnabled = false
        // Unless the user switched it on again during the wait.
        if (SUExecutor.awaitAccess(ACCESS_WAIT_MS) && SleepStore(context).isTripped) writeProperty(false)
        _revision.value++
    }

    /** Like [isOn], but without the shell: where Android hides the property, what was set last counts. */
    private fun wasSwitchedOn(context: Context): Boolean {
        val value = SystemProperties.get(DeepSleepHook.PROP_ENABLED)
        val isSet = if (value.isNullOrEmpty()) PreferenceManager.getInstance(context).isDeepSleepEnabled else value == "1"
        return isSet && !SleepStore(context).isTripped
    }

    /** Blocking (shell I/O). */
    fun isOn(context: Context): Boolean = isPropertySet() && !SleepStore(context).isTripped

    private fun isPropertySet() = readProperty(DeepSleepHook.PROP_ENABLED) == "1"

    internal fun hookStatus(): HookStatus? = HookStatus.parse(readProperty(DeepSleepHook.PROP_STATUS))

    /** Returns null if it worked, otherwise what went wrong. */
    suspend fun setOn(context: Context, isOn: Boolean): String? = withContext(worker) {
        val result = writeProperty(isOn)
        val error = when {
            !result.isSuccess -> str(R.string.common_couldnt_change, result.stderr.ifBlank { str(R.string.common_exit_code, result.exitCode) })
            isPropertySet() != isOn -> str(R.string.common_unit_didnt_keep_change)
            else -> null
        }
        if (error == null) {
            SleepStore(context).run {
                isTripped = false
                if (isOn) onSince = System.currentTimeMillis()
            }
            PreferenceManager.getInstance(context).isDeepSleepEnabled = isOn
            AccListenerService.sync(context)
        }
        _revision.value++
        error
    }

    /** Blocking (shell I/O). */
    internal fun facts(context: Context): SleepFacts {
        val store = SleepStore(context)
        return SleepFacts(
            isOn(context), store.onSince, hookStatus(),
            if (SUExecutor.isAccessActive.value) LockProbe.read() else null,
            store.records, store.isTripped
        )
    }

    private fun writeProperty(isOn: Boolean): CommandResult = SUExecutor.execute(
        "setprop ${DeepSleepHook.PROP_ENABLED} ${if (isOn) "1" else "0"}", asRootUser = true
    )

    /** An app may be denied reading a property, which looks like an empty one; the shell isn't. */
    private fun readProperty(name: String): String {
        val direct = SystemProperties.get(name)
        if (!direct.isNullOrEmpty() || !SUExecutor.isAccessActive.value) return direct.orEmpty()
        return SUExecutor.execute("getprop $name").stdout.trim()
    }

    private fun bootCount(context: Context) = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

    private fun isDisplayOn(context: Context) =
        (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive != false

    private const val MAX_BLOCKERS = 4
}
