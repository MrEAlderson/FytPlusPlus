package de.marcely.fytplusplus.util

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock

object DeviceState {
    /** ACC OFF is ignored after this much awake time, in case the matching ACC ON was never delivered. */
    private const val ACC_OFF_MAX_AWAKE_MS = 15 * 60_000L

    /** More missing uptime than this since ACC OFF means the unit was suspended in between. */
    private const val SUSPEND_DETECT_MS = 5_000L

    private class Mark(val elapsedRealtime: Long, val uptime: Long)

    @Volatile
    private var accOffMark: Mark? = null

    /**
     * True while the display is on. On a FYT head unit the display goes off with ACC OFF (car
     * switched off), so this is the cheapest "is the car in use?" signal available without root.
     * Defaults to true if it cannot be determined, so features never silently stop.
     */
    fun isScreenOn(context: Context): Boolean {
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
            pm.isInteractive
        } catch (_: Exception) {
            true
        }
    }

    /** The firmware reported ACC OFF (`com.glsx.boot.ACCOFF`): the car is being switched off. */
    fun onAccOff() {
        accOffMark = Mark(SystemClock.elapsedRealtime(), SystemClock.uptimeMillis())
    }

    /** The firmware reported ACC ON, or the unit booted. */
    fun onAccOn() {
        accOffMark = null
    }

    /**
     * True between ACC OFF and the next ACC ON. The display can stay "interactive" for a moment
     * after ACC OFF (or longer, depending on how the firmware turns the panel off), and that is
     * exactly when the phone drops Bluetooth. Acting on that event would switch Wi-Fi back on
     * right before the unit sleeps.
     *
     * The state expires by itself if the unit was suspended since ACC OFF (uptime stops in deep
     * sleep; FYT units only wake up again with ACC ON) or after [ACC_OFF_MAX_AWAKE_MS], so a missed
     * ACC ON broadcast can never disable the features for good.
     */
    fun isAccOff(): Boolean {
        val mark = accOffMark ?: return false
        val awake = SystemClock.uptimeMillis() - mark.uptime
        val total = SystemClock.elapsedRealtime() - mark.elapsedRealtime
        if (total - awake > SUSPEND_DETECT_MS) return false
        return awake in 0 until ACC_OFF_MAX_AWAKE_MS
    }

    /** The car is in use: display on and no pending ACC OFF. Gate for anything that costs power. */
    fun isCarOn(context: Context): Boolean = isScreenOn(context) && !isAccOff()

    @androidx.annotation.VisibleForTesting
    fun resetForTesting() {
        accOffMark = null
    }
}
