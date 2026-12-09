package de.marcely.fytplusplus.ui.features.wifi

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.util.Log
import de.marcely.fytplusplus.shell.SUExecutor
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged

/** The Wi-Fi network the head unit is connected to. */
internal object ConnectedWifi {
    private const val TAG = "ConnectedWifi"

    /** The connected Wi-Fi networks, updated on every connect and disconnect; empty while disconnected. */
    fun networks(context: Context): Flow<Set<Network>> = callbackFlow {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val connected = mutableSetOf<Network>()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                connected += network
                trySend(connected.toSet())
            }

            override fun onLost(network: Network) {
                connected -= network
                trySend(connected.toSet())
            }
        }
        // Nothing is reported while there is no Wi-Fi network at all.
        trySend(emptySet())
        var isRegistered = false
        try {
            // No INTERNET capability required: a hotspot without mobile data counts too.
            val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
            manager?.registerNetworkCallback(request, callback)
            isRegistered = manager != null
        } catch (e: Exception) {
            Log.w(TAG, "Could not watch the Wi-Fi connection", e)
        }
        awaitClose {
            if (isRegistered) {
                try {
                    manager?.unregisterNetworkCallback(callback)
                } catch (_: Exception) {}
            }
        }
    }.distinctUntilChanged().conflate()

    /**
     * SSID of the connected network, or null if it can't be read. Android only tells apps with the
     * location permission, which FYT++ doesn't ask for; the shell is asked instead. Blocking.
     */
    @Suppress("DEPRECATION")
    fun readSsid(context: Context): String? {
        val reported = try {
            (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.connectionInfo?.ssid
        } catch (_: Exception) {
            null
        }
        // Real names come quoted; "<unknown ssid>" and hex strings don't.
        if (reported != null && reported.length > 2 && reported.startsWith('"') && reported.endsWith('"')) {
            return reported.substring(1, reported.length - 1)
        }
        val result = SUExecutor.execute("cmd wifi status")
        return if (result.isSuccess) WifiShellOutput.parseConnectedSsid(result.stdout) else null
    }
}
