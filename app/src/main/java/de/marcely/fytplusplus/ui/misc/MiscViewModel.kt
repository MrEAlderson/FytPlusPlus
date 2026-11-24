package de.marcely.fytplusplus.ui.misc

import android.app.Application
import android.content.pm.PackageManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.ui.theme.AppThemeMode
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.SleepCleanupExemption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

data class MiscUiState(
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val isWifiWithBluetoothEnabled: Boolean = false,
    val wifiWithBluetoothSsid: String = "",
    val isCarLinkInstalled: Boolean = false,
    val isCarLinkDisabled: Boolean = false,
    val isCarLinkLoading: Boolean = false,
    val isExtraDimFixEnabled: Boolean = false,
    val isExtraDimFixLoading: Boolean = false,
    val isAccessActive: Boolean = false,
    val actionMessage: String? = null,
    /** Actual firmware state, read back from persist.lsec.* (never the app's own setting). */
    val keepAliveStatus: SleepCleanupExemption.Status? = null,
    /** What the user opted into; shown only to explain a mismatch with [keepAliveStatus]. */
    val isKeepAliveRequested: Boolean = false,
    val isKeepAliveLoading: Boolean = false,
    val keepAliveMessage: String? = null,
    /** Progress or outcome of the latest Wi-Fi fast-connect attempt ("14:02 · Connected ..."). */
    val wifiFastConnectStatus: String? = null,
    val isWifiFastConnectRunning: Boolean = false,
    val isExtraDimResyncEnabled: Boolean = false,
    /** Progress or outcome of the latest Extra Dim re-apply ("14:02 · Extra Dim re-applied ..."). */
    val extraDimResyncStatus: String? = null,
    val isExtraDimResyncRunning: Boolean = false
)

class MiscViewModel(application: Application) : AndroidViewModel(application) {
    private val preferenceManager = PreferenceManager.getInstance(application)
    private val packageManager = application.packageManager

    private val _uiState = MutableStateFlow(
        MiscUiState(
            themeMode = preferenceManager.appThemeMode,
            isWifiWithBluetoothEnabled = preferenceManager.isWifiWithBluetoothEnabled,
            wifiWithBluetoothSsid = preferenceManager.wifiWithBluetoothSsid,
            isKeepAliveRequested = preferenceManager.isKeepAliveDuringSleepRequested,
            wifiFastConnectStatus = formatStatus(
                preferenceManager.wifiFastConnectLastStatus,
                preferenceManager.wifiFastConnectLastAt
            ),
            isExtraDimResyncEnabled = preferenceManager.isExtraDimResyncEnabled,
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
                // CarLink state comes from PackageManager and needs no shell access.
                refreshCarLinkStatus()
                // The Extra Dim value is read via shell; without access it would just fail.
                if (active) {
                    refreshExtraDimFixStatus()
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
        _uiState.update { it.copy(isWifiWithBluetoothEnabled = enabled) }
    }

    fun setWifiWithBluetoothSsid(ssid: String) {
        preferenceManager.wifiWithBluetoothSsid = ssid
        _uiState.update { it.copy(wifiWithBluetoothSsid = ssid) }
    }

    /** Runs the same search a Bluetooth event would (switches Wi-Fi on if needed). */
    fun connectWifiNow() {
        if (_uiState.value.wifiWithBluetoothSsid.isBlank()) return
        WifiFastConnect.start(getApplication(), WifiFastConnect.Trigger.MANUAL)
    }

    fun setExtraDimResyncEnabled(enabled: Boolean) {
        preferenceManager.isExtraDimResyncEnabled = enabled
        // Nothing recorded yet for the next wake-up: start from "unknown" rather than a stale value.
        if (!enabled) preferenceManager.extraDimStateAtSleep = ExtraDimResync.SLEEP_STATE_NONE
        _uiState.update { it.copy(isExtraDimResyncEnabled = enabled) }
    }

    /** Pushes the current Extra Dim state to the display right away (works with the option off too). */
    fun resyncExtraDimNow() {
        ExtraDimResync.start(getApplication(), ExtraDimResync.Trigger.MANUAL)
    }

    private fun formatStatus(message: String?, atMillis: Long): String? {
        if (message.isNullOrBlank()) return null
        if (atMillis <= 0L) return message
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(atMillis))
        return "$time · $message"
    }

    fun refreshCarLinkStatus() {
        viewModelScope.launch(Dispatchers.IO) {
            val isInstalled = try {
                packageManager.getPackageInfo("com.syu.carlink", 0)
                true
            } catch (_: Exception) {
                false
            }

            val isDisabled = if (isInstalled) {
                try {
                    val setting = packageManager.getApplicationEnabledSetting("com.syu.carlink")
                    setting == PackageManager.COMPONENT_ENABLED_STATE_DISABLED ||
                        setting == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER ||
                        setting == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED
                } catch (_: Exception) {
                    false
                }
            } else {
                false
            }

            _uiState.update {
                it.copy(
                    isCarLinkInstalled = isInstalled,
                    isCarLinkDisabled = isDisabled
                )
            }
        }
    }

    fun setCarLinkDisabled(disabled: Boolean) {
        if (!_uiState.value.isCarLinkInstalled) return

        if (!_uiState.value.isAccessActive) {
            _uiState.update {
                it.copy(actionMessage = "Active shell access (Root, Shizuku, or ADB) is required to modify CarLink.")
            }
            return
        }

        _uiState.update { it.copy(isCarLinkLoading = true, actionMessage = null) }

        viewModelScope.launch(Dispatchers.IO) {
            val cmd = if (disabled) {
                "pm disable-user com.syu.carlink"
            } else {
                "pm enable com.syu.carlink"
            }

            val result = SUExecutor.execute(cmd)
            if (disabled && !result.isSuccess) {
                SUExecutor.execute("pm disable com.syu.carlink")
            }

            val isInstalled = try {
                packageManager.getPackageInfo("com.syu.carlink", 0)
                true
            } catch (_: Exception) {
                false
            }

            val isDisabled = if (isInstalled) {
                try {
                    val setting = packageManager.getApplicationEnabledSetting("com.syu.carlink")
                    setting == PackageManager.COMPONENT_ENABLED_STATE_DISABLED ||
                        setting == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER ||
                        setting == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED
                } catch (_: Exception) {
                    disabled
                }
            } else {
                false
            }

            _uiState.update {
                it.copy(
                    isCarLinkInstalled = isInstalled,
                    isCarLinkDisabled = isDisabled,
                    isCarLinkLoading = false
                )
            }
        }
    }

    fun clearActionMessage() {
        _uiState.update { it.copy(actionMessage = null) }
    }

    fun refreshExtraDimFixStatus() {
        viewModelScope.launch(Dispatchers.IO) {
            val result = SUExecutor.execute("settings get secure reduce_bright_colors_persist_across_reboots")
            val value = result.stdout.trim()
            val isEnabled = value == "0"
            _uiState.update { it.copy(isExtraDimFixEnabled = isEnabled) }
        }
    }

    fun setExtraDimFixEnabled(enabled: Boolean) {
        if (!_uiState.value.isAccessActive) {
            _uiState.update {
                it.copy(actionMessage = "Active shell access (Root, Shizuku, or ADB) is required to modify Extra Dim settings.")
            }
            return
        }

        _uiState.update { it.copy(isExtraDimFixLoading = true, actionMessage = null) }

        viewModelScope.launch(Dispatchers.IO) {
            val settingValue = if (enabled) "0" else "1"
            val write = SUExecutor.execute("settings put secure reduce_bright_colors_persist_across_reboots $settingValue")
            // Show what the system really has now, not what was requested.
            val readBack = SUExecutor.execute("settings get secure reduce_bright_colors_persist_across_reboots")
            val isEnabledNow = if (readBack.isSuccess) readBack.stdout.trim() == "0" else (enabled && write.isSuccess)

            _uiState.update {
                it.copy(
                    isExtraDimFixEnabled = isEnabledNow,
                    isExtraDimFixLoading = false,
                    actionMessage = if (isEnabledNow == enabled) it.actionMessage
                    else "Could not change the Extra Dim setting (exit code ${write.exitCode})."
                )
            }
        }
    }
}
