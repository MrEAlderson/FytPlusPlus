package de.marcely.fytplusplus.ui.features.wifi

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.ui.features.formatTimedStatus
import de.marcely.fytplusplus.util.AccListenerService
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class WifiBluetoothUiState(
    val isEnabled: Boolean = false,
    val ssids: List<String> = emptyList(),
    /** A Wi-Fi network is connected right now (its name may still be unknown). */
    val isNetworkConnected: Boolean = false,
    /** Name of the connected Wi-Fi network; null if disconnected or it can't be read. */
    val connectedSsid: String? = null,
    val isAccessActive: Boolean = false,
    /** Progress or outcome of the latest fast-connect attempt ("14:02 · Connected ..."). */
    val connectStatus: String? = null,
    val isConnecting: Boolean = false
) {
    /** The connected network, if it can be added to the list. */
    val addableSsid: String?
        get() = connectedSsid?.trim()?.takeIf { it.isNotEmpty() && it !in ssids }
}

class WifiBluetoothViewModel(application: Application) : AndroidViewModel(application) {
    private val preferenceManager = PreferenceManager.getInstance(application)

    private val _uiState = MutableStateFlow(
        WifiBluetoothUiState(
            isEnabled = preferenceManager.isWifiWithBluetoothEnabled,
            ssids = preferenceManager.wifiWithBluetoothSsids,
            connectStatus = formatTimedStatus(
                preferenceManager.wifiFastConnectLastStatus,
                preferenceManager.wifiFastConnectLastAt
            )
        )
    )
    val uiState: StateFlow<WifiBluetoothUiState> = _uiState.asStateFlow()

    private var wifiWatch: Job? = null

    init {
        viewModelScope.launch {
            WifiFastConnect.status.collect { status ->
                if (status == null) return@collect
                _uiState.update {
                    it.copy(
                        connectStatus = formatTimedStatus(status.message, status.atMillis),
                        isConnecting = status.isRunning
                    )
                }
            }
        }
        viewModelScope.launch {
            SUExecutor.isAccessActive.collect { active -> _uiState.update { it.copy(isAccessActive = active) } }
        }
    }

    fun setEnabled(enabled: Boolean) {
        preferenceManager.isWifiWithBluetoothEnabled = enabled
        AccListenerService.sync(getApplication())
        _uiState.update { it.copy(isEnabled = enabled) }
    }

    fun addSsid(ssid: String) = saveSsids(preferenceManager.wifiWithBluetoothSsids + ssid)

    fun removeSsid(ssid: String) = saveSsids(preferenceManager.wifiWithBluetoothSsids - ssid)

    private fun saveSsids(ssids: List<String>) {
        preferenceManager.wifiWithBluetoothSsids = ssids
        _uiState.update { it.copy(ssids = preferenceManager.wifiWithBluetoothSsids) }
    }

    /**
     * Follows Wi-Fi connects and disconnects, for the "add current network" button.
     * Only while the details are visible: reading the name may run a shell command.
     */
    fun startWifiWatch() {
        if (wifiWatch?.isActive == true) return
        wifiWatch = viewModelScope.launch {
            // Access granted later can make a name readable that wasn't before.
            combine(ConnectedWifi.networks(getApplication()), SUExecutor.isAccessActive) { networks, _ -> networks }
                .collectLatest { networks ->
                    if (networks.isEmpty()) {
                        _uiState.update { it.copy(isNetworkConnected = false, connectedSsid = null) }
                        return@collectLatest
                    }
                    val ssid = withContext(Dispatchers.IO) { ConnectedWifi.readSsid(getApplication()) }
                    _uiState.update { it.copy(isNetworkConnected = true, connectedSsid = ssid) }
                }
        }
    }

    fun stopWifiWatch() {
        wifiWatch?.cancel()
        wifiWatch = null
    }

    /** Runs the same search a Bluetooth event would (switches Wi-Fi on if needed). */
    fun connectNow() {
        if (_uiState.value.ssids.isEmpty()) return
        WifiFastConnect.start(getApplication(), WifiFastConnect.Trigger.MANUAL)
    }
}
