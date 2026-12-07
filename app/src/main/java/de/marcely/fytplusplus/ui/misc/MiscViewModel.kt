package de.marcely.fytplusplus.ui.misc

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.ui.theme.AppThemeMode
import de.marcely.fytplusplus.util.AccListenerService
import de.marcely.fytplusplus.util.AppScope
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.SleepCleanupExemption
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
import java.text.DateFormat
import java.util.Date

/** The Extra Dim fix; exactly one is active. */
enum class ExtraDimMode(val title: String) {
    OFF("Off"),
    BASIC("Basic"),
    ADVANCED("Advanced");

    companion object {
        /** @param persistSetting output of `settings get secure reduce_bright_colors_persist_across_reboots` */
        fun of(isResyncEnabled: Boolean, persistSetting: String): ExtraDimMode = when {
            isResyncEnabled -> ADVANCED
            persistSetting.trim() == "0" -> BASIC
            else -> OFF
        }
    }
}

data class MiscUiState(
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val isWifiWithBluetoothEnabled: Boolean = false,
    val wifiWithBluetoothSsids: List<String> = emptyList(),
    /** A Wi-Fi network is connected right now (its name may still be unknown). */
    val isWifiNetworkConnected: Boolean = false,
    /** Name of the connected Wi-Fi network; null if disconnected or it can't be read. */
    val connectedWifiSsid: String? = null,
    val extraDimMode: ExtraDimMode = ExtraDimMode.OFF,
    val isExtraDimModeLoading: Boolean = false,
    val extraDimMessage: String? = null,
    val isAccessActive: Boolean = false,
    /** Actual firmware state, read back from persist.lsec.* (never the app's own setting). */
    val keepAliveStatus: SleepCleanupExemption.Status? = null,
    /** What the user opted into; shown only to explain a mismatch with [keepAliveStatus]. */
    val isKeepAliveRequested: Boolean = false,
    val isKeepAliveLoading: Boolean = false,
    val keepAliveMessage: String? = null,
    /** Progress or outcome of the latest Wi-Fi fast-connect attempt ("14:02 · Connected ..."). */
    val wifiFastConnectStatus: String? = null,
    val isWifiFastConnectRunning: Boolean = false,
    /** Progress or outcome of the latest Extra Dim re-apply ("14:02 · Extra Dim re-applied ..."). */
    val extraDimResyncStatus: String? = null,
    val isExtraDimResyncRunning: Boolean = false
) {
    /** The connected network, if it can be added to the list. */
    val addableWifiSsid: String?
        get() = connectedWifiSsid?.trim()?.takeIf { it.isNotEmpty() && it !in wifiWithBluetoothSsids }
}

class MiscViewModel(application: Application) : AndroidViewModel(application) {
    private val preferenceManager = PreferenceManager.getInstance(application)

    private val _uiState = MutableStateFlow(
        MiscUiState(
            themeMode = preferenceManager.appThemeMode,
            isWifiWithBluetoothEnabled = preferenceManager.isWifiWithBluetoothEnabled,
            wifiWithBluetoothSsids = preferenceManager.wifiWithBluetoothSsids,
            isKeepAliveRequested = preferenceManager.isKeepAliveDuringSleepRequested,
            wifiFastConnectStatus = formatStatus(
                preferenceManager.wifiFastConnectLastStatus,
                preferenceManager.wifiFastConnectLastAt
            ),
            extraDimMode = if (preferenceManager.isExtraDimResyncEnabled) ExtraDimMode.ADVANCED else ExtraDimMode.OFF,
            extraDimResyncStatus = formatStatus(
                preferenceManager.extraDimResyncLastStatus,
                preferenceManager.extraDimResyncLastAt
            )
        )
    )
    val uiState: StateFlow<MiscUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            WifiFastConnect.status.collect { status ->
                if (status == null) return@collect
                _uiState.update {
                    it.copy(
                        wifiFastConnectStatus = formatStatus(status.message, status.atMillis),
                        isWifiFastConnectRunning = status.isRunning
                    )
                }
            }
        }

        viewModelScope.launch {
            ExtraDimResync.status.collect { status ->
                if (status == null) return@collect
                _uiState.update {
                    it.copy(
                        extraDimResyncStatus = formatStatus(status.message, status.atMillis),
                        isExtraDimResyncRunning = status.isRunning
                    )
                }
            }
        }

        // The StateFlow emits its current value immediately, so this one collector covers startup too.
        // Previously the same checks also ran unconditionally right after, i.e. 2-3x on start.
        viewModelScope.launch {
            SUExecutor.isAccessActive.collect { active ->
                _uiState.update { it.copy(isAccessActive = active) }
                // The Extra Dim value is read via shell; without access it would just fail.
                if (active) {
                    refreshExtraDimMode()
                }
                // Readable via the shell only with access; re-read whenever access changes.
                refreshKeepAliveStatus()
            }
        }
    }

    /** Re-reads the real exemption state (also called when the Misc tab resumes). */
    fun refreshKeepAliveStatus() {
        val packageName = getApplication<Application>().packageName
        viewModelScope.launch(Dispatchers.IO) {
            val status = SleepCleanupExemption.readStatus(packageName)
            _uiState.update { it.copy(keepAliveStatus = status) }
        }
    }

    fun setKeepAliveDuringSleep(enabled: Boolean) {
        if (_uiState.value.isKeepAliveLoading) return
        if (!_uiState.value.isAccessActive) {
            _uiState.update { it.copy(keepAliveMessage = "Active Root access is required to change the sleep cleanup exemption.") }
            return
        }
        val packageName = getApplication<Application>().packageName
        _uiState.update { it.copy(isKeepAliveLoading = true, keepAliveMessage = null) }
        viewModelScope.launch(Dispatchers.IO) {
            // Store the intent first so a missing entry is re-applied on the next boot/ACC ON
            // even if this attempt fails (e.g. root granted later).
            preferenceManager.isKeepAliveDuringSleepRequested = enabled
            val result = SleepCleanupExemption.setExempt(packageName, enabled)
            _uiState.update {
                it.copy(
                    keepAliveStatus = result.status,
                    isKeepAliveRequested = enabled,
                    isKeepAliveLoading = false,
                    keepAliveMessage = (result as? SleepCleanupExemption.ChangeResult.Failure)?.message
                )
            }
        }
    }

    fun setThemeMode(mode: AppThemeMode) {
        preferenceManager.appThemeMode = mode
        _uiState.update { it.copy(themeMode = mode) }
    }

    fun setWifiWithBluetoothEnabled(enabled: Boolean) {
        preferenceManager.isWifiWithBluetoothEnabled = enabled
        AccListenerService.sync(getApplication())
        _uiState.update { it.copy(isWifiWithBluetoothEnabled = enabled) }
    }

    fun addWifiWithBluetoothSsid(ssid: String) {
        saveWifiWithBluetoothSsids(preferenceManager.wifiWithBluetoothSsids + ssid)
    }

    fun removeWifiWithBluetoothSsid(ssid: String) {
        saveWifiWithBluetoothSsids(preferenceManager.wifiWithBluetoothSsids - ssid)
    }

    private fun saveWifiWithBluetoothSsids(ssids: List<String>) {
        preferenceManager.wifiWithBluetoothSsids = ssids
        _uiState.update { it.copy(wifiWithBluetoothSsids = preferenceManager.wifiWithBluetoothSsids) }
    }

    private var wifiWatch: Job? = null

    /**
     * Follows Wi-Fi connects and disconnects, for the "add current network" button.
     * Only while the Misc tab is visible: reading the name may run a shell command.
     */
    fun startWifiWatch() {
        if (wifiWatch?.isActive == true) return
        wifiWatch = viewModelScope.launch {
            // Access granted later can make a name readable that wasn't before.
            combine(ConnectedWifi.networks(getApplication()), SUExecutor.isAccessActive) { networks, _ -> networks }
                .collectLatest { networks ->
                    if (networks.isEmpty()) {
                        _uiState.update { it.copy(isWifiNetworkConnected = false, connectedWifiSsid = null) }
                        return@collectLatest
                    }
                    val ssid = withContext(Dispatchers.IO) { ConnectedWifi.readSsid(getApplication()) }
                    _uiState.update { it.copy(isWifiNetworkConnected = true, connectedWifiSsid = ssid) }
                }
        }
    }

    fun stopWifiWatch() {
        wifiWatch?.cancel()
        wifiWatch = null
    }

    /** Runs the same search a Bluetooth event would (switches Wi-Fi on if needed). */
    fun connectWifiNow() {
        if (_uiState.value.wifiWithBluetoothSsids.isEmpty()) return
        WifiFastConnect.start(getApplication(), WifiFastConnect.Trigger.MANUAL)
    }

    /** Pushes the current Extra Dim state to the display right away (works in every mode). */
    fun resyncExtraDimNow() {
        ExtraDimResync.start(getApplication(), ExtraDimResync.Trigger.MANUAL)
    }

    private fun formatStatus(message: String?, atMillis: Long): String? {
        if (message.isNullOrBlank()) return null
        if (atMillis <= 0L) return message
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(atMillis))
        return "$time · $message"
    }

    /** "Advanced" is FYT++'s own setting; "Basic" is the system setting, which needs the shell to read. */
    fun refreshExtraDimMode() {
        viewModelScope.launch(Dispatchers.IO) {
            val mode = readExtraDimMode()
            _uiState.update { if (it.isExtraDimModeLoading) it else it.copy(extraDimMode = mode) }
        }
    }

    private fun readExtraDimMode(): ExtraDimMode = ExtraDimMode.of(
        isResyncEnabled = preferenceManager.isExtraDimResyncEnabled,
        persistSetting = SUExecutor.execute("settings get secure $KEY_EXTRA_DIM_PERSIST").stdout
    )

    fun setExtraDimMode(mode: ExtraDimMode) {
        if (_uiState.value.isExtraDimModeLoading || _uiState.value.extraDimMode == mode) return
        if (!_uiState.value.isAccessActive) {
            _uiState.update {
                it.copy(extraDimMessage = "Active shell access (Root, Shizuku, or ADB) is required to change this.")
            }
            return
        }

        _uiState.update { it.copy(isExtraDimModeLoading = true, extraDimMessage = null) }

        viewModelScope.launch(Dispatchers.IO) {
            // Advanced includes Basic.
            val persist = if (mode == ExtraDimMode.OFF) "1" else "0"
            val write = SUExecutor.execute("settings put secure $KEY_EXTRA_DIM_PERSIST $persist")
            // Show what the system really has now, not what was requested.
            val readBack = SUExecutor.execute("settings get secure $KEY_EXTRA_DIM_PERSIST")
            val isWritten = if (readBack.isSuccess) readBack.stdout.trim() == persist else write.isSuccess
            if (isWritten) {
                preferenceManager.isExtraDimResyncEnabled = mode == ExtraDimMode.ADVANCED
                // Nothing recorded yet for the next wake-up: start from "unknown" rather than a stale value.
                if (mode != ExtraDimMode.ADVANCED) preferenceManager.extraDimStateAtSleep = ExtraDimResync.SLEEP_STATE_NONE
                AccListenerService.sync(getApplication())
            }
            val modeNow = readExtraDimMode()
            _uiState.update {
                it.copy(
                    extraDimMode = modeNow,
                    isExtraDimModeLoading = false,
                    extraDimMessage = if (isWritten) null
                    else "Could not change the Extra Dim setting (exit code ${write.exitCode})."
                )
            }
        }
    }

    private companion object {
        const val KEY_EXTRA_DIM_PERSIST = "reduce_bright_colors_persist_across_reboots"
    }
}
