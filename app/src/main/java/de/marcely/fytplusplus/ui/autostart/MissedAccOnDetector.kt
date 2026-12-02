package de.marcely.fytplusplus.ui.autostart

import android.os.SystemClock
import de.marcely.fytplusplus.util.PreferenceManager

/**
 * Notices from the periodic check that the car was switched off and on again without FYT++ getting
 * ACC ON. The firmware's ACC ON is an implicit broadcast that only reaches the receiver registered
 * at runtime, and Android kills the idle FYT++ process during ACC-off ("too many empty
 * processes"). The periodic alarm survives that and starts the process again.
 *
 * Either of two signs is enough:
 *  - The car was seen off: ACC OFF arrived, or a periodic check found the car off.
 *  - The check is far overdue. Nothing may run while the car is off: the unit can be suspended, and
 *    Android holds back non-wakeup alarms while the display is off.
 *
 * Both are persisted, because the process may be killed at any time in between. A very short off
 * phase in which neither ACC OFF nor a check was seen goes unnoticed. A display that was switched
 * off by hand with ACC still on looks like a wake-up too; the wake-up steps are harmless then.
 */
internal object MissedAccOnDetector {
    /**
     * A check is overdue after twice the interval (inexact alarms may be late by up to 75 % of it)
     * plus this margin.
     */
    private const val LATE_MARGIN_MS = 60_000L

    /** The car was seen off (ACC OFF, or a periodic check with the car off). */
    fun onCarOff(prefs: PreferenceManager) {
        if (!prefs.isCarOffSeen) prefs.isCarOffSeen = true
    }

    /** A wake-up is being handled, or a periodic check ran with the car on. */
    fun onCarOn(prefs: PreferenceManager, now: Long = SystemClock.elapsedRealtime()) {
        if (prefs.isCarOffSeen) prefs.isCarOffSeen = false
        prefs.lastCarOnCheckElapsed = now
    }

    /** Periodic checks stopped: the time until they run again says nothing about the car. */
    fun reset(prefs: PreferenceManager) {
        if (prefs.isCarOffSeen) prefs.isCarOffSeen = false
        if (prefs.lastCarOnCheckElapsed != 0L) prefs.lastCarOnCheckElapsed = 0L
    }

    /** For a periodic check with the car on, before [onCarOn]: was there a wake-up nobody handled? */
    fun isWakeUpMissed(
        prefs: PreferenceManager,
        intervalSeconds: Int,
        now: Long = SystemClock.elapsedRealtime()
    ): Boolean {
        if (prefs.isCarOffSeen) return true
        val last = prefs.lastCarOnCheckElapsed
        // 0: nothing to compare with. In the future: stored before a reboot (BOOT_COMPLETED covers that).
        if (last <= 0L || last > now) return false
        return now - last > intervalSeconds.coerceAtLeast(1) * 2_000L + LATE_MARGIN_MS
    }
}
