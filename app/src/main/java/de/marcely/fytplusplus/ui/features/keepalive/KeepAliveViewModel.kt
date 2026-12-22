package de.marcely.fytplusplus.ui.features.keepalive

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.SleepCleanupExemption
import de.marcely.fytplusplus.util.SleepProtection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class KeepAliveUiState(
    val isAccessActive: Boolean = false,
    /** Actual firmware state, read back from persist.lsec.* (never the app's own setting). */
    val status: SleepCleanupExemption.Status? = null,
    val protection: SleepProtection = SleepProtection.DEFAULT,
    /** What really protects FYT++ right now, null until known. */
    val activeProtection: SleepProtection? = null
)

class KeepAliveViewModel(application: Application) : AndroidViewModel(application) {
    private val preferenceManager = PreferenceManager.getInstance(application)

    private val _uiState = MutableStateFlow(
        KeepAliveUiState(protection = preferenceManager.sleepProtection)
    )
    val uiState: StateFlow<KeepAliveUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            SUExecutor.isAccessActive.collect { active ->
                _uiState.update { it.copy(isAccessActive = active) }
                // Readable via the shell only with access; re-read whenever access changes.
                refresh()
            }
        }
    }

    /** Adds the exemption if it is missing and re-reads the real state (also called on resume). */
    fun refresh() {
        val application = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            SleepCleanupExemption.ensureExempt(application)
            // Access came too late for the attempt at the start of the app.
            SleepProtection.ensure(application, hasAccess = SUExecutor.isAccessActive.value)
            val status = SleepCleanupExemption.readStatus(application.packageName)
            _uiState.update { it.copy(status = status, activeProtection = SleepProtection.active(application)) }
        }
    }

    fun setProtection(protection: SleepProtection) {
        preferenceManager.sleepProtection = protection
        _uiState.update { it.copy(protection = protection) }
        viewModelScope.launch(Dispatchers.IO) {
            SleepProtection.applyChosen(getApplication())
            _uiState.update { it.copy(activeProtection = SleepProtection.active(getApplication())) }
        }
    }
}
