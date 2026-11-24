package de.marcely.fytplusplus.ui.misc

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import de.marcely.fytplusplus.util.AppScope
import de.marcely.fytplusplus.util.DeviceState
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * FYT's Bluetooth event (the phone connected). Starts [WifiFastConnect], which switches Wi-Fi on
 * and gets the head unit onto the configured hotspot as fast as possible.
 */
class WifiBluetoothReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "WifiBluetoothReceiver"
        private const val RECEIVER_WAIT_MS = 8_000L
        const val ACTION_FYT_BT = "com.fyt.launcher.systemui.bt"

        /** Logs the extras so their meaning (connected/disconnected, device) can be read on the unit. */
        internal fun describeExtras(intent: Intent): String {
            val extras = intent.extras ?: return "no extras"
            return try {
                extras.keySet().sorted().joinToString(prefix = "{", postfix = "}") { key ->
                    @Suppress("DEPRECATION")
                    "$key=${extras.get(key)}"
                }
            } catch (e: Exception) {
                "unreadable extras (${e.javaClass.simpleName})"
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_FYT_BT) return
        Log.i(TAG, "Bluetooth event: ${describeExtras(intent)}")

        // BT events also arrive while the car is being switched off (the phone disconnects). Acting
        // on them then would switch Wi-Fi back on right before the unit sleeps.
        if (!DeviceState.isCarOn(context)) {
            Log.d(TAG, "Car is off (display off or ACC OFF): ignoring Bluetooth event.")
            return
        }

        val prefs = PreferenceManager.getInstance(context)
        if (!prefs.isWifiWithBluetoothEnabled) {
            Log.d(TAG, "Wi-Fi with Bluetooth feature disabled in settings.")
            return
        }

        // Starts a session, or restarts the scan schedule of a running one (null: nothing new started).
        val job = WifiFastConnect.start(context, WifiFastConnect.Trigger.BLUETOOTH) ?: return

        // Keep the broadcast open for a few seconds so the process stays at receiver priority while
        // the first scans run; the session itself continues in AppScope.
        val pendingResult = goAsync()
        AppScope.scope.launch {
            try {
                withTimeoutOrNull(RECEIVER_WAIT_MS) { job.join() }
            } finally {
                try {
                    pendingResult.finish()
                } catch (_: Exception) {}
            }
        }
    }
}
