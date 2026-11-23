package de.marcely.fytplusplus.ui.misc

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.SupplicantState
import android.net.wifi.WifiManager
import android.util.Log
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.DeviceState
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.AppScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

class WifiBluetoothReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "WifiBluetoothReceiver"
        private const val RECEIVER_WAIT_MS = 8_000L
        private const val AUTO_CONNECT_WAIT_MS = 8_000L
        private const val AUTO_CONNECT_POLL_MS = 1_000L

        private suspend fun awaitWifiConnected(context: Context, timeoutMs: Long): Boolean {
            var waited = 0L
            while (waited < timeoutMs) {
                if (isWifiConnected(context)) return true
                delay(AUTO_CONNECT_POLL_MS)
                waited += AUTO_CONNECT_POLL_MS
            }
            return isWifiConnected(context)
        }
        const val ACTION_FYT_BT = "com.fyt.launcher.systemui.bt"

        private val isExecuting = AtomicBoolean(false)

        fun isWifiConnected(context: Context): Boolean {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null) {
                val activeNetwork = cm.activeNetwork
                if (activeNetwork != null) {
                    val capabilities = cm.getNetworkCapabilities(activeNetwork)
                    if (capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                        return true
                    }
                }
            }
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (wifiManager != null && wifiManager.isWifiEnabled) {
                try {
                    @Suppress("DEPRECATION")
                    val info = wifiManager.connectionInfo
                    if (info != null && info.networkId != -1 && info.supplicantState == SupplicantState.COMPLETED) {
                        return true
                    }
                } catch (e: SecurityException) {
                    Log.w(TAG, "SecurityException checking connectionInfo: ${e.message}")
                }
            }
            return false
        }

        fun isWifiEnabled(context: Context): Boolean {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            return wifiManager?.isWifiEnabled == true
        }

        fun enableWifi(context: Context) {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            try {
                @Suppress("DEPRECATION")
                wifiManager?.isWifiEnabled = true
            } catch (e: Exception) {
                Log.w(TAG, "Failed to enable wifi via WifiManager: ${e.message}")
            }
            SUExecutor.execute("svc wifi enable")
            SUExecutor.execute("cmd wifi set-wifi-enabled enabled")
        }

        fun connectToSsid(context: Context, targetSsid: String) {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val cleanSsid = targetSsid.trim()
            if (cleanSsid.isEmpty()) return

            Log.i(TAG, "Connecting to Wi-Fi SSID: $cleanSsid")

            if (wifiManager != null) {
                try {
                    @Suppress("DEPRECATION")
                    val configuredNetworks = wifiManager.configuredNetworks
                    if (configuredNetworks != null) {
                        val matchingConfig = configuredNetworks.firstOrNull { config ->
                            val s = config.SSID?.replace("\"", "") ?: ""
                            s.equals(cleanSsid, ignoreCase = true)
                        }
                        if (matchingConfig != null) {
                            @Suppress("DEPRECATION")
                            wifiManager.disconnect()
                            @Suppress("DEPRECATION")
                            wifiManager.enableNetwork(matchingConfig.networkId, true)
                            @Suppress("DEPRECATION")
                            wifiManager.reassociate()
                            Log.i(TAG, "Enabled networkId ${matchingConfig.networkId} for SSID $cleanSsid via WifiManager")
                        }
                    }
                } catch (e: SecurityException) {
                    Log.w(TAG, "SecurityException matching configured networks: ${e.message}")
                } catch (e: Exception) {
                    Log.w(TAG, "Error matching configured networks via WifiManager: ${e.message}")
                }
            }

            // Shell fallback via SUExecutor
            val safeSsid = cleanSsid.replace("\\", "\\\\").replace("\"", "\\\"")
            SUExecutor.execute("cmd wifi connect-network \"$safeSsid\"")
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != ACTION_FYT_BT) return

        Log.i(TAG, "Received Bluetooth action: $action")

        // BT events also arrive when the car is switched off (phone disconnects). Enabling Wi-Fi and
        // polling for a connection then would only cost power, so do nothing while the display is off.
        if (!DeviceState.isScreenOn(context)) {
            Log.d(TAG, "Display off (car off): ignoring Bluetooth event.")
            return
        }

        val prefs = PreferenceManager.getInstance(context)
        if (!prefs.isWifiWithBluetoothEnabled) {
            Log.d(TAG, "Wi-Fi with Bluetooth feature disabled in settings.")
            return
        }

        val targetSsid = prefs.wifiWithBluetoothSsid.trim()
        if (targetSsid.isEmpty()) {
            Log.d(TAG, "No Wi-Fi SSID configured for Wi-Fi with Bluetooth feature.")
            return
        }

        if (!isExecuting.compareAndSet(false, true)) {
            Log.d(TAG, "Wi-Fi with Bluetooth task is already running. Skipping execution.")
            return
        }

        val pendingResult = goAsync()
        val appContext = context.applicationContext ?: context

        val work = AppScope.scope.launch {
            try {
                // Step 1: Already connected with wifi? Stop further logic
                if (isWifiConnected(appContext)) {
                    Log.i(TAG, "Already connected to Wi-Fi. Stopping further logic.")
                    return@launch
                }

                // Step 2: Is Wifi enabled?
                if (!isWifiEnabled(appContext)) {
                    Log.i(TAG, "Wi-Fi is disabled. Enabling Wi-Fi and waiting 2s...")
                    enableWifi(appContext)
                    delay(2000)
                } else {
                    Log.i(TAG, "Wi-Fi is already enabled. Waiting 1s...")
                    delay(1000)
                }

                // Step 3: For targetSdk >= 29 the WifiManager connect APIs are no-ops, and
                // `cmd wifi connect-network` needs the security type and passphrase. The reliable path
                // is Android auto-connecting to the saved network once Wi-Fi is on, so wait for that first.
                if (awaitWifiConnected(appContext, AUTO_CONNECT_WAIT_MS)) {
                    Log.i(TAG, "Wi-Fi auto-connected to a saved network.")
                    return@launch
                }

                // Step 4: Fallback: explicitly connect with the configured SSID
                Log.i(TAG, "No auto-connect after ${AUTO_CONNECT_WAIT_MS}ms. Trying explicit connect to $targetSsid.")
                connectToSsid(appContext, targetSsid)

            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "Error executing Wi-Fi on Bluetooth logic", e)
            } finally {
                // Cooldown before the next BT event may start another attempt
                // (separate job so it does not hold the broadcast open).
                AppScope.scope.launch {
                    delay(5000)
                    isExecuting.set(false)
                }
            }
        }

        // Finish the broadcast before the receiver timeout; the work continues in AppScope.
        AppScope.scope.launch {
            try {
                withTimeoutOrNull(RECEIVER_WAIT_MS) { work.join() }
            } finally {
                try {
                    pendingResult.finish()
                } catch (_: Exception) {}
            }
        }
    }
}
