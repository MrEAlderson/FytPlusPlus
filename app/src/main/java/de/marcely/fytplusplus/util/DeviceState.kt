package de.marcely.fytplusplus.util

import android.content.Context
import android.os.PowerManager

object DeviceState {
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
}
