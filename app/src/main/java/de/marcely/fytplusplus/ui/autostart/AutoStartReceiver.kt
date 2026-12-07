package de.marcely.fytplusplus.ui.autostart

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import de.marcely.fytplusplus.assistant.AssistantButton
import de.marcely.fytplusplus.events.EventCategory
import de.marcely.fytplusplus.events.EventLevel
import de.marcely.fytplusplus.events.EventLog
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.ui.misc.ExtraDimResync
import de.marcely.fytplusplus.ui.misc.WifiFastConnect
import de.marcely.fytplusplus.util.AccListenerService
import de.marcely.fytplusplus.util.DeviceState
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.SleepCleanupExemption
import de.marcely.fytplusplus.util.AppScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

open class AutoStartReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "AutoStartReceiver"
        const val ACTION_PERIODIC_CHECK = "de.marcely.fytplusplus.ACTION_PERIODIC_AUTO_START_CHECK"

        /** Max time the receiver keeps the broadcast open; remaining work continues on [AppScope]. */
        private const val RECEIVER_WAIT_MS = 8_000L

        private const val PERIODIC_REQUEST_CODE = 1002

        private const val ACTION_ACC_ON = "com.glsx.boot.ACCON"
        internal const val ACTION_ACC_OFF = "com.glsx.boot.ACCOFF"

        /**
         * While the display is off (car switched off) the periodic check does no work and re-arms
         * itself with this long, non-wakeup interval. A non-wakeup alarm that comes due while the
         * unit is suspended fires right after wake-up, which resumes the normal cycle.
         */
        private const val SCREEN_OFF_BACKOFF_SECONDS = 300

        /** Boot / ACC ON: how long to wait for root/Shizuku/adbd to become available before running. */
        private const val ACCESS_WAIT_MS = 45_000L

        /** Boot / ACC ON: how long Wi-Fi dependent items wait for Wi-Fi (off during sleep: ro.fyt.sleep_airplane=1). */
        private const val WIFI_WAIT_AFTER_WAKE_MS = 60_000L

        /** Actions accepted by the exported receiver (sent by the system / FYT firmware). */
        internal val SYSTEM_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            ACTION_ACC_ON,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON"
        )

        /** The same ACC event delivered twice (manifest + runtime receiver) within this window runs once. */
        private const val DUPLICATE_EVENT_WINDOW_MS = 5_000L

        @Volatile
        private var lastAccEvent: Pair<String, Long>? = null

        /**
         * An ACC ON that arrives this soon after the periodic check already ran the wake-up steps in
         * its place is the same wake-up (the overdue alarm can beat the broadcast).
         */
        private const val LATE_ACC_ON_WINDOW_MS = 60_000L

        /** elapsedRealtime of the last wake-up the periodic check handled; 0 = none, or ACC OFF since. */
        @Volatile
        private var fallbackWakeAt = 0L

        @Volatile
        private var runtimeReceiver: AutoStartReceiver? = null

        /**
         * The FYT firmware sends ACCON/ACCOFF as *implicit* broadcasts. Since Android 8, apps
         * targeting API 26+ never get implicit broadcasts in a manifest receiver unless the sender
         * adds FLAG_RECEIVER_INCLUDE_BACKGROUND, so the manifest entry alone may never fire.
         * A receiver registered at runtime does get them for as long as the process lives (on a
         * FYT unit the process survives ACC-off sleep unless the sleep cleanup kills it).
         */
        fun registerRuntimeReceiver(context: Context) {
            if (runtimeReceiver != null) return
            val appContext = context.applicationContext ?: context
            val receiver = AutoStartReceiver()
            val filter = IntentFilter().apply {
                addAction(ACTION_ACC_ON)
                addAction(ACTION_ACC_OFF)
            }
            try {
                ContextCompat.registerReceiver(appContext, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
                runtimeReceiver = receiver
                Log.i(TAG, "Registered runtime receiver for ACC ON/OFF.")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to register runtime ACC receiver", e)
            }
        }

        /** True if [action] was already handled moments ago (both receivers got the same broadcast). */
        @Synchronized
        internal fun isDuplicateAccEvent(action: String, now: Long = SystemClock.elapsedRealtime()): Boolean {
            val last = lastAccEvent
            if (last != null && last.first == action && now - last.second in 0 until DUPLICATE_EVENT_WINDOW_MS) {
                return true
            }
            lastAccEvent = action to now
            return false
        }

        @androidx.annotation.VisibleForTesting
        internal fun resetForTesting() {
            lastAccEvent = null
            fallbackWakeAt = 0L
        }

        fun schedulePeriodicCheck(context: Context, intervalSeconds: Int, enabled: Boolean) {
            val alarmManager = try {
                context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            } catch (_: Exception) {
                null
            } ?: return

            // Alarms scheduled by older versions targeted the exported receiver; drop them.
            cancelLegacyAlarm(context, alarmManager)

            val intent = Intent(context, AutoStartAlarmReceiver::class.java).apply {
                action = ACTION_PERIODIC_CHECK
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                PERIODIC_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            ) ?: return

            alarmManager.cancel(pendingIntent)

            if (enabled) {
                val validInterval = intervalSeconds.coerceAtLeast(1)
                val intervalMillis = validInterval * 1000L
                val triggerAt = SystemClock.elapsedRealtime() + intervalMillis
                // Non-wakeup alarm: it does not wake the head unit during ACC-off sleep (car battery).
                // A check that comes due while asleep is delivered on the next wake-up.
                try {
                    val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
                    if (canExact) {
                        try {
                            alarmManager.setExact(AlarmManager.ELAPSED_REALTIME, triggerAt, pendingIntent)
                        } catch (_: SecurityException) {
                            alarmManager.set(AlarmManager.ELAPSED_REALTIME, triggerAt, pendingIntent)
                        }
                    } else {
                        alarmManager.set(AlarmManager.ELAPSED_REALTIME, triggerAt, pendingIntent)
                    }
                    Log.i(TAG, "Scheduled periodic auto-start check in $validInterval seconds.")
                } catch (e: Exception) {
                    Log.e(TAG, "Error scheduling periodic auto-start check alarm", e)
                }
            } else {
                MissedAccOnDetector.reset(PreferenceManager.getInstance(context))
                Log.i(TAG, "Cancelled periodic auto-start checks.")
            }
        }

        private fun cancelLegacyAlarm(context: Context, alarmManager: AlarmManager) {
            try {
                val legacyIntent = Intent(context, AutoStartReceiver::class.java).apply {
                    action = ACTION_PERIODIC_CHECK
                }
                val legacy = PendingIntent.getBroadcast(
                    context,
                    PERIODIC_REQUEST_CODE,
                    legacyIntent,
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
                )
                if (legacy != null) {
                    alarmManager.cancel(legacy)
                    legacy.cancel()
                }
            } catch (_: Exception) {}
        }
    }

    /** Actions this receiver handles. The exported receiver only accepts system actions. */
    protected open val acceptedActions: Set<String> get() = SYSTEM_ACTIONS

    /** Only the exported receiver gets the firmware's ACC OFF. */
    protected open val handlesAccOff: Boolean get() = true

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        Log.i(TAG, "Received broadcast action: $action")

        if ((action == ACTION_ACC_ON || action == ACTION_ACC_OFF) && isDuplicateAccEvent(action)) {
            Log.i(TAG, "Ignoring duplicate $action (already handled by the other receiver).")
            return
        }

        if (action == ACTION_ACC_OFF && handlesAccOff) {
            // Car is being switched off: stop anything that costs power before the unit sleeps.
            // Nothing waits here (no access wait, no alarms): the unit is about to suspend.
            EventLog.add(EventCategory.CAR, EventLevel.INFO, "Car switched off", "ACC OFF received")
            DeviceState.onAccOff()
            fallbackWakeAt = 0L
            val prefs = PreferenceManager.getInstance(context)
            if (prefs.isAutoStartPeriodicEnabled) MissedAccOnDetector.onCarOff(prefs)
            WifiFastConnect.abort("ACC OFF")
            // Remembers whether Extra Dim was on as the display goes dark (one quick read, if enabled).
            ExtraDimResync.onAccOff(context)
            return
        }

        if (action != null && action in acceptedActions) {
            val appContext = context.applicationContext ?: context
            val prefs = PreferenceManager.getInstance(appContext)

            if (action == ACTION_PERIODIC_CHECK && !DeviceState.isCarOn(appContext)) {
                // Car is off: no shell commands, no dumpsys, no wake lock. Just re-arm with a long
                // non-wakeup alarm (or stop if the feature was disabled meanwhile).
                MissedAccOnDetector.onCarOff(prefs)
                schedulePeriodicCheck(
                    appContext,
                    maxOf(prefs.autoStartPeriodicIntervalSeconds, SCREEN_OFF_BACKOFF_SECONDS),
                    prefs.isAutoStartPeriodicEnabled
                )
                Log.i(TAG, "Display off: skipped periodic check, next one in >= ${SCREEN_OFF_BACKOFF_SECONDS}s.")
                return
            }
            // The periodic check stands in for an ACC ON that never arrived (process killed during ACC-off).
            val isMissedAccOn = action == ACTION_PERIODIC_CHECK && prefs.isAutoStartPeriodicEnabled &&
                MissedAccOnDetector.isWakeUpMissed(prefs, prefs.autoStartPeriodicIntervalSeconds)
            val event: String = if (isMissedAccOn) ACTION_ACC_ON else action
            val isWakeOrBoot = event != ACTION_PERIODIC_CHECK
            MissedAccOnDetector.onCarOn(prefs)

            if (isMissedAccOn) {
                Log.i(TAG, "The car was off and no ACC ON arrived: running the wake-up steps now.")
                fallbackWakeAt = SystemClock.elapsedRealtime()
            } else if (action == ACTION_ACC_ON) {
                val handledAt = fallbackWakeAt
                if (handledAt != 0L && SystemClock.elapsedRealtime() - handledAt in 0 until LATE_ACC_ON_WINDOW_MS) {
                    // Running it all again would restart the Wi-Fi search and the auto-start run.
                    Log.i(TAG, "ACC ON arrived after the periodic check had already handled this wake-up.")
                    DeviceState.onAccOn()
                    return
                }
            }

            // Recorded right away: the work below waits for access and the process may be killed meanwhile.
            when (event) {
                ACTION_ACC_ON -> EventLog.add(
                    EventCategory.CAR, EventLevel.INFO, "Car switched on",
                    if (isMissedAccOn) "Wake-up detected by the periodic check (no ACC ON received)" else "ACC ON received"
                )
                ACTION_PERIODIC_CHECK -> Unit
                else -> EventLog.add(EventCategory.CAR, EventLevel.INFO, "Head unit booted")
            }

            // Also brings the service back if the process had been killed.
            AccListenerService.sync(appContext)

            if (isWakeOrBoot) {
                DeviceState.onAccOn()
                // The firmware restores Wi-Fi after sleep (ro.fyt.sleep_airplane=1), and Android then
                // scans only every 20-160 s. Search for the hotspot right away instead (no-op unless
                // "Wi-Fi with Bluetooth" is configured; never switches Wi-Fi on by itself).
                WifiFastConnect.start(appContext, WifiFastConnect.Trigger.WAKE)
                // The display hardware can lose (or never get) Extra Dim across sleep and boot, and
                // Android never re-sends it by itself (no-op unless the option is switched on).
                ExtraDimResync.start(appContext, ExtraDimResync.Trigger.WAKE)
            }

            // Reschedule next exact alarm if periodic check is enabled
            if (prefs.isAutoStartPeriodicEnabled) {
                schedulePeriodicCheck(appContext, prefs.autoStartPeriodicIntervalSeconds, true)
            } else {
                schedulePeriodicCheck(appContext, prefs.autoStartPeriodicIntervalSeconds, false)
            }

            val jsonStr = prefs.autoStartItemsJson
            val items = parseItemsFromJson(jsonStr)

            val pendingResult = goAsync()
            val work = AppScope.scope.launch {
                try {
                    if (isWakeOrBoot) {
                        // After a full boot su/Shizuku/adbd may still be starting, and after sleep a
                        // connection may have to be re-established. Without this, the first commands
                        // after waking up would simply fail.
                        val hasAccess = SUExecutor.awaitAccess(ACCESS_WAIT_MS)
                        Log.i(TAG, "Access ${if (hasAccess) "ready" else "not available"} for $event.")
                        // Re-add the sleep cleanup exemption if the user opted in and it went missing.
                        SleepCleanupExemption.ensureRequestedState(appContext)
                        // No-op unless the assistant button fix is on and lost its place.
                        AssistantButton.claimButton(appContext)
                    }
                    if (items.isNotEmpty()) {
                        AutoStartCoordinator.runFromSystemTrigger(
                            appContext,
                            items,
                            when (event) {
                                ACTION_ACC_ON -> AutoStartSource.ACC_ON
                                ACTION_PERIODIC_CHECK -> AutoStartSource.PERIODIC
                                else -> AutoStartSource.BOOT
                            },
                            waitForWifiMs = if (isWakeOrBoot) WIFI_WAIT_AFTER_WAKE_MS else 0L
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Log.e(TAG, "Error executing auto-start receiver actions", e)
                }
            }
            // Release the broadcast before the system's receiver timeout (ANR). The work itself
            // keeps running in AppScope (it holds its own wake lock while launching apps).
            AppScope.scope.launch {
                try {
                    if (withTimeoutOrNull(RECEIVER_WAIT_MS) { work.join() } == null) {
                        Log.w(TAG, "Auto-start work still running after ${RECEIVER_WAIT_MS}ms; finishing broadcast early.")
                    }
                } finally {
                    try { pendingResult.finish() } catch (_: Exception) {}
                }
            }
        }
    }

    private fun parseItemsFromJson(jsonStr: String): List<AutoStartItem> = AutoStartStore.parse(jsonStr)
}

/**
 * Non-exported receiver for the internal periodic alarm, so other apps cannot trigger
 * auto-start runs through [AutoStartReceiver.ACTION_PERIODIC_CHECK].
 */
class AutoStartAlarmReceiver : AutoStartReceiver() {
    override val acceptedActions: Set<String> get() = setOf(ACTION_PERIODIC_CHECK)
    override val handlesAccOff: Boolean get() = false
}
