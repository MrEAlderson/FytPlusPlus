package de.marcely.fytplusplus.ui.autostart

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AutoStartUiState(
    val items: List<AutoStartItem> = emptyList(),
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val availableComponents: List<ComponentInfo> = emptyList(),
    val isAddDialogVisible: Boolean = false,
    val isPeriodicEnabled: Boolean = false,
    val periodicIntervalSeconds: Int = 30,
    val isBroadcastBootOnAccEnabled: Boolean = false,
    val isBroadcastBootOnAccConfiguredAppsOnly: Boolean = false,
    val isHiddenDisplayLaunchEnabled: Boolean = false,
    val lastAccOnTimestamp: Long = 0L,
    val lastAccOnBootCompletedSuccess: Boolean? = null,
    val lastAccOnStatusMessage: String? = null,
    val isLoadingApps: Boolean = false,
    val isForceKillRunning: Boolean = false,
    val forceKillResult: ForceKillExecutionResult? = null,
    val isForceKillDialogVisible: Boolean = false
)

class AutoStartViewModel(application: Application) : AndroidViewModel(application) {
    private val preferenceManager = PreferenceManager.getInstance(application)
    private val repository: AutoStartRepository = PackageManagerAutoStartRepository(application)

    private val _uiState = MutableStateFlow(AutoStartUiState())
    val uiState: StateFlow<AutoStartUiState> = _uiState.asStateFlow()

    init {
        loadItems()
        refreshAccOnStatus()
    }

    fun refreshAccOnStatus() {
        val periodicEnabled = preferenceManager.isAutoStartPeriodicEnabled
        val interval = preferenceManager.autoStartPeriodicIntervalSeconds
        val broadcastBootOnAcc = preferenceManager.isBroadcastBootOnAccEnabled
        val configuredOnly = preferenceManager.isBroadcastBootOnAccConfiguredAppsOnly
        val lastTimestamp = preferenceManager.lastAccOnTimestamp
        val lastSuccess = preferenceManager.lastAccOnBootCompletedSuccess
        val lastMessage = preferenceManager.lastAccOnStatusMessage

        _uiState.update {
            it.copy(
                isPeriodicEnabled = periodicEnabled,
                periodicIntervalSeconds = interval,
                isBroadcastBootOnAccEnabled = broadcastBootOnAcc,
                isBroadcastBootOnAccConfiguredAppsOnly = configuredOnly,
                isHiddenDisplayLaunchEnabled = preferenceManager.isAutoStartHiddenDisplayEnabled,
                lastAccOnTimestamp = lastTimestamp,
                lastAccOnBootCompletedSuccess = lastSuccess,
                lastAccOnStatusMessage = lastMessage
            )
        }
    }

    private fun loadItems() {
        val jsonStr = preferenceManager.autoStartItemsJson
        val items = parseItemsFromJson(jsonStr)
        _uiState.update { it.copy(items = items) }
    }

    fun showAddDialog() {
        _uiState.update { it.copy(isAddDialogVisible = true, isLoadingApps = true, availableComponents = emptyList()) }
        viewModelScope.launch(Dispatchers.IO) {
            val apps = repository.getInstalledApps()
            _uiState.update { it.copy(installedApps = apps, isLoadingApps = false) }
        }
    }

    fun dismissAddDialog() {
        // Don't keep the full installed-app list alive after the dialog closes.
        _uiState.update { it.copy(isAddDialogVisible = false, installedApps = emptyList(), availableComponents = emptyList()) }
    }

    fun forceKillConfiguredApps() {
        _uiState.update { it.copy(isForceKillRunning = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val result = AutoStartExecutor.forceKillConfiguredApps(getApplication(), _uiState.value.items)
            _uiState.update {
                it.copy(
                    isForceKillRunning = false,
                    forceKillResult = result,
                    isForceKillDialogVisible = true
                )
            }
        }
    }

    fun dismissForceKillDialog() {
        _uiState.update { it.copy(isForceKillDialogVisible = false) }
    }

    fun loadComponentsForApp(packageName: String, type: AutoStartType) {
        viewModelScope.launch(Dispatchers.IO) {
            val comps = repository.getComponentsForPackage(packageName, type)
            _uiState.update { it.copy(availableComponents = comps) }
        }
    }

    fun addItem(item: AutoStartItem) {
        val currentList = _uiState.value.items.toMutableList()
        currentList.add(item)
        saveItems(currentList)
        _uiState.update {
            it.copy(items = currentList, isAddDialogVisible = false, installedApps = emptyList(), availableComponents = emptyList())
        }
        onConfigChanged()
    }

    fun removeItem(item: AutoStartItem) {
        val currentList = _uiState.value.items.toMutableList()
        currentList.removeIf { it.id == item.id }
        saveItems(currentList)
        _uiState.update { it.copy(items = currentList) }
        onConfigChanged()
    }

    fun toggleItemWifi(item: AutoStartItem, requireWifi: Boolean) {
        val currentList = _uiState.value.items.map {
            if (it.id == item.id) it.copy(requireWifi = requireWifi) else it
        }
        saveItems(currentList)
        _uiState.update { it.copy(items = currentList) }
        onConfigChanged()
    }

    fun setBroadcastBootOnAccEnabled(enabled: Boolean) {
        preferenceManager.isBroadcastBootOnAccEnabled = enabled
        refreshAccOnStatus()
        onConfigChanged()
    }

    fun setBroadcastBootOnAccConfiguredAppsOnly(enabled: Boolean) {
        preferenceManager.isBroadcastBootOnAccConfiguredAppsOnly = enabled
        refreshAccOnStatus()
        onConfigChanged()
    }

    /** Only changes how the next launches happen, so nothing is started right away. */
    fun setHiddenDisplayLaunchEnabled(enabled: Boolean) {
        preferenceManager.isAutoStartHiddenDisplayEnabled = enabled
        _uiState.update { it.copy(isHiddenDisplayLaunchEnabled = enabled) }
    }

    fun setPeriodicEnabled(enabled: Boolean) {
        preferenceManager.isAutoStartPeriodicEnabled = enabled
        _uiState.update { it.copy(isPeriodicEnabled = enabled) }
        val interval = _uiState.value.periodicIntervalSeconds.coerceAtLeast(1)
        AutoStartReceiver.schedulePeriodicCheck(getApplication(), interval, enabled)
        
        // Trigger immediate execution if enabled
        if (enabled) {
            triggerImmediateExecution()
        }
    }

    fun setPeriodicInterval(seconds: Int) {
        val validSeconds = seconds.coerceAtLeast(1)
        preferenceManager.autoStartPeriodicIntervalSeconds = validSeconds
        _uiState.update { it.copy(periodicIntervalSeconds = validSeconds) }
        
        // Update periodic check schedule process immediately
        if (_uiState.value.isPeriodicEnabled) {
            // The car is on (the user is here); the gap measured with the old interval means nothing now.
            MissedAccOnDetector.onCarOn(preferenceManager)
            AutoStartReceiver.schedulePeriodicCheck(getApplication(), validSeconds, true)
        }
    }

    private fun triggerImmediateExecution() {
        viewModelScope.launch(Dispatchers.IO) {
            val jsonStr = preferenceManager.autoStartItemsJson
            val items = parseItemsFromJson(jsonStr)
            if (items.isNotEmpty()) {
                // Serialized with boot/ACC/periodic runs to avoid double launches.
                AutoStartCoordinator.runFromUser(getApplication(), items)
            }
        }
    }

    private fun onConfigChanged() {
        if (_uiState.value.isPeriodicEnabled) {
            val interval = _uiState.value.periodicIntervalSeconds.coerceAtLeast(1)
            // Rescheduling pushes the next check back; repeated edits must not look like a missed ACC ON.
            MissedAccOnDetector.onCarOn(preferenceManager)
            AutoStartReceiver.schedulePeriodicCheck(getApplication(), interval, true)
        }
        // Always attempt to trigger immediate execution when config changes
        triggerImmediateExecution()
    }

    private fun saveItems(items: List<AutoStartItem>) {
        AutoStartStore.serialize(items)?.let { preferenceManager.autoStartItemsJson = it }
    }

    private fun parseItemsFromJson(jsonStr: String): List<AutoStartItem> = AutoStartStore.parse(jsonStr)
}
