package de.marcely.fytplusplus.ui.features.privacy

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.privacy.AgnssMode
import de.marcely.fytplusplus.privacy.DeviceStatus
import de.marcely.fytplusplus.privacy.FileServerMode
import de.marcely.fytplusplus.privacy.OwnProviderInfo
import de.marcely.fytplusplus.privacy.PrivacyController
import de.marcely.fytplusplus.privacy.PrivacySettings
import de.marcely.fytplusplus.privacy.ProbeMode
import de.marcely.fytplusplus.privacy.gnss.StationCatalog
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.AppScope
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class PrivacyUiState(
    val isAccessActive: Boolean = false,
    val agnssMode: AgnssMode = AgnssMode.STOCK,
    /** The chosen country (ISO3 or [StationCatalog.WORLDWIDE]); null = automatic. */
    val country: String? = null,
    val autoCountry: StationCatalog.Country? = null,
    val probeMode: ProbeMode = ProbeMode.STOCK,
    val fileServerMode: FileServerMode = FileServerMode.STOCK,
    /** Null until read, or without root. */
    val device: DeviceStatus? = null,
    val own: OwnProviderInfo? = null,
    val isApplying: Boolean = false,
    val applyProblem: String? = null,
    val nowMillis: Long = System.currentTimeMillis()
)

class PrivacyViewModel(application: Application) : AndroidViewModel(application) {
    private val settings = PrivacySettings(application)
    private val readLock = Mutex()

    private val _uiState = MutableStateFlow(
        PrivacyUiState(
            agnssMode = settings.agnssMode,
            country = settings.agnssCountry,
            probeMode = settings.probeMode,
            fileServerMode = settings.fileServerMode,
            isApplying = PrivacyController.applyState.value.running > 0
        )
    )
    val uiState: StateFlow<PrivacyUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            SUExecutor.isAccessActive.collect { active ->
                _uiState.update { it.copy(isAccessActive = active) }
                refresh()
            }
        }
        // Changes are applied here, but also at app start and by the watchdog.
        viewModelScope.launch {
            PrivacyController.applyState.collect { state ->
                if (state.running > 0) _uiState.update { it.copy(isApplying = true) } else refresh()
            }
        }
        // Requests and downloads happen in the background: show them as they happen.
        viewModelScope.launch {
            PrivacyController.revision.collect { refreshOwn() }
        }
        viewModelScope.launch(Dispatchers.IO) {
            val auto = PrivacyController.autoCountry(application)
            _uiState.update { it.copy(autoCountry = auto) }
        }
    }

    /** Re-reads everything, the device included (root; called on resume and every few seconds). */
    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            readLock.withLock {
                val before = PrivacyController.applyState.value
                val device = PrivacyController.readDeviceStatus()
                val now = System.currentTimeMillis()
                val own = PrivacyController.ownInfo(getApplication(), now)
                // Published together: a new device status with old provider info looks broken. If
                // something was applied meanwhile this is outdated, and another read follows.
                _uiState.update {
                    val isSettled = before.running == 0 && PrivacyController.applyState.value == before
                    if (isSettled) it.copy(device = device, own = own, nowMillis = now, isApplying = false) else it
                }
            }
        }
    }

    private fun refreshOwn() {
        val application = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val own = PrivacyController.ownInfo(application, now)
            _uiState.update { it.copy(own = own, nowMillis = now) }
        }
    }

    fun setAgnssMode(mode: AgnssMode) {
        if (mode == _uiState.value.agnssMode) return
        settings.agnssMode = mode
        applyAll { it.copy(agnssMode = mode) }
    }

    fun setCountry(iso3: String?) {
        if (iso3 == _uiState.value.country) return
        settings.agnssCountry = iso3
        _uiState.update { it.copy(country = iso3) }
        if (settings.agnssMode == AgnssMode.OWN) PrivacyController.resetData()
        refreshOwn()
    }

    fun setProbeMode(mode: ProbeMode) {
        if (mode == _uiState.value.probeMode) return
        settings.probeMode = mode
        applyAll { it.copy(probeMode = mode) }
    }

    fun setFileServerMode(mode: FileServerMode) {
        if (mode == _uiState.value.fileServerMode) return
        settings.fileServerMode = mode
        applyAll { it.copy(fileServerMode = mode) }
    }

    /** Applies again (repairs whatever is missing), gets fresh data and re-reads the status. */
    fun checkNow() {
        if (settings.agnssMode == AgnssMode.OWN) PrivacyController.refreshAsync(force = true)
        applyAll { it }
    }

    /** Shows [change] and applies the settings; the applyState collector then re-reads the status. */
    private fun applyAll(change: (PrivacyUiState) -> PrivacyUiState) {
        val application = getApplication<Application>()
        // Before the change is shown, so no read in between can publish the old status with it.
        PrivacyController.beginApply()
        _uiState.update { change(it).copy(isApplying = true, applyProblem = null) }
        // Not in viewModelScope: leaving the screen must not stop it halfway.
        AppScope.scope.launch(Dispatchers.IO) {
            try {
                val problem = if (SUExecutor.isAccessActive.value) {
                    PrivacyController.apply(application)
                } else {
                    str(R.string.common_needs_root_access)
                }
                _uiState.update { it.copy(applyProblem = problem) }
            } finally {
                PrivacyController.endApply()
            }
        }
    }
}
