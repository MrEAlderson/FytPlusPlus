package de.marcely.fytplusplus.ui.features.wifi

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.core.content.ContextCompat
import de.marcely.fytplusplus.util.AppScope
import de.marcely.fytplusplus.util.DeviceState
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * FYT's Bluetooth event, sent by FYT's SystemUI when the phone connects to the head unit's own
 * Bluetooth chip (not the one behind Android's Bluetooth API), and also when it disconnects. Starts [WifiFastConnect], which switches Wi-Fi on
 * and gets the head unit onto the configured hotspot as fast as possible.
 */
class WifiBluetoothReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "WifiBluetoothReceiver"
        private const val RECEIVER_WAIT_MS = 8_000L
        const val ACTION_FYT_BT = "com.fyt.launcher.systemui.bt"

        /** True when a phone connected, false when it disconnected (seen on the DUDU7). */
        private const val EXTRA_BT_VISIBLE = "BT_Visible"

        /** Only an explicit `BT_Visible=false` counts; a firmware without the extra keeps working. */
        internal fun isDisconnect(intent: Intent): Boolean = try {
            !intent.getBooleanExtra(EXTRA_BT_VISIBLE, true)
        } catch (e: RuntimeException) {
            // Any app can send this broadcast, also with extras that can't be unpacked here.
            false
        }

        @Volatile
        private var runtimeReceiver: WifiBluetoothReceiver? = null

        /**
         * The event is an *implicit* broadcast, so Android blocks it for the manifest receiver
         * ("Background execution not allowed", seen on the DUDU7). A receiver registered at runtime
         * gets it for as long as the process lives.
         */
        @Synchronized
        fun registerRuntimeReceiver(context: Context) {
            if (runtimeReceiver != null) return
            val appContext = context.applicationContext ?: context
            val receiver = WifiBluetoothReceiver()
            try {
                // Exported: the sender is SystemUI, another app.
                ContextCompat.registerReceiver(
                    appContext, receiver, IntentFilter(ACTION_FYT_BT), ContextCompat.RECEIVER_EXPORTED
                )
                runtimeReceiver = receiver
                Log.i(TAG, "Registered runtime receiver for the FYT Bluetooth event.")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to register the runtime Bluetooth receiver", e)
            }
        }

        @androidx.annotation.VisibleForTesting
        internal fun resetForTesting() {
            runtimeReceiver = null
        }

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

        // The phone leaving is no reason to search for its hotspot or to switch Wi-Fi on.
        if (isDisconnect(intent)) {
            Log.d(TAG, "Phone disconnected: ignoring Bluetooth event.")
            return
        }

        // BT events can also arrive while the car is being switched off. Acting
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
