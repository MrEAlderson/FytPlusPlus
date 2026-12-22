package de.marcely.fytplusplus.ui.features.battery

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.battery.BatteryDay
import de.marcely.fytplusplus.battery.BatteryMonitor
import de.marcely.fytplusplus.battery.BatteryState
import de.marcely.fytplusplus.battery.CarBattery
import de.marcely.fytplusplus.battery.LowBatteryOverlay
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.AccListenerService
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId

data class LowBatteryUiState(
    val isEnabled: Boolean = false,
    /** Tenths of a volt. */
    val limit: Int = CarBattery.DEFAULT_LIMIT,
    val isOnlyWhenRunning: Boolean = false,
    val isHistoryEnabled: Boolean = true,
    /** Whether the warning may be shown above other apps. */
    val isOverlayAllowed: Boolean = true,
    /** The last 7 days, oldest first; empty until read. */
    val week: List<BatteryDay> = emptyList()
)

class LowBatteryViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = PreferenceManager.getInstance(application)

    private val _uiState = MutableStateFlow(
        LowBatteryUiState(
            prefs.isLowBatteryWarningEnabled, prefs.lowBatteryLimit, prefs.isLowBatteryOnlyWhenRunning,
            prefs.isBatteryHistoryEnabled, LowBatteryOverlay.isAllowed(application)
        )
    )
    val uiState: StateFlow<LowBatteryUiState> = _uiState.asStateFlow()

    val battery: StateFlow<BatteryState> = BatteryMonitor.state

    /** The list of features shows none of the history, so it is only read for the page. */
    private var isPageOpen = false

    init {
        viewModelScope.launch { BatteryMonitor.revision.collect { if (isPageOpen) readHistory() } }
    }

    fun setEnabled(enabled: Boolean) {
        prefs.isLowBatteryWarningEnabled = enabled
        _uiState.update { it.copy(isEnabled = enabled) }
        BatteryMonitor.update(getApplication())
        AccListenerService.sync(getApplication())
        if (enabled) allowOverlay(onRefused = {})
    }

    fun setLimit(tenths: Int) {
        prefs.lowBatteryLimit = tenths
        _uiState.update { it.copy(limit = prefs.lowBatteryLimit) }
    }

    fun setOnlyWhenRunning(enabled: Boolean) {
        prefs.isLowBatteryOnlyWhenRunning = enabled
        _uiState.update { it.copy(isOnlyWhenRunning = enabled) }
    }

    fun setHistoryEnabled(enabled: Boolean) {
        prefs.isBatteryHistoryEnabled = enabled
        _uiState.update { it.copy(isHistoryEnabled = enabled) }
    }

    /** The current voltage is shown while the page is in front, switched on or not. */
    fun setPageOpen(isOpen: Boolean) {
        isPageOpen = isOpen
        BatteryMonitor.setPageOpen(getApplication(), isOpen)
        if (!isOpen) return
        // Both can have changed meanwhile, and the days move on.
        _uiState.update { it.copy(isOverlayAllowed = LowBatteryOverlay.isAllowed(getApplication())) }
        viewModelScope.launch { readHistory() }
    }

    fun showTest() {
        LowBatteryOverlay.show(getApplication(), battery.value.tenths ?: prefs.lowBatteryLimit)
    }

    /**
     * Allows the warning to be shown above other apps, which the shell can do by itself.
     *
     * @param onRefused it couldn't, so the user has to
     */
    fun allowOverlay(onRefused: () -> Unit) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            if (!LowBatteryOverlay.isAllowed(app) && SUExecutor.isAccessActive.value) {
                withContext(Dispatchers.IO) {
                    SUExecutor.execute("appops set ${app.packageName} SYSTEM_ALERT_WINDOW allow")
                }
            }
            val isAllowed = LowBatteryOverlay.isAllowed(app)
            _uiState.update { it.copy(isOverlayAllowed = isAllowed) }
            if (!isAllowed) onRefused()
        }
    }

    private suspend fun readHistory() {
        val week = withContext(Dispatchers.IO) {
            BatteryDay.week(
                BatteryMonitor.readHistory(getApplication()), System.currentTimeMillis(), ZoneId.systemDefault()
            )
        }
        _uiState.update { it.copy(week = week) }
    }
}
