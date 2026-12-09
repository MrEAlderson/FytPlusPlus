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
    /** What the user opted into; shown only to explain a mismatch with [status]. */
    val isRequested: Boolean = false,
    val isLoading: Boolean = false,
    val message: String? = null,
    val protection: SleepProtection = SleepProtection.KEYBOARD
)

class KeepAliveViewModel(application: Application) : AndroidViewModel(application) {
    private val preferenceManager = PreferenceManager.getInstance(application)

    private val _uiState = MutableStateFlow(
        KeepAliveUiState(
            isRequested = preferenceManager.isKeepAliveDuringSleepRequested,
            protection = preferenceManager.sleepProtection
        )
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

    /** Re-reads the real exemption state (also called on resume). */
    fun refresh() {
        val packageName = getApplication<Application>().packageName
        viewModelScope.launch(Dispatchers.IO) {
            val status = SleepCleanupExemption.readStatus(packageName)
            _uiState.update { it.copy(status = status) }
        }
    }

    fun setProtection(protection: SleepProtection) {
        preferenceManager.sleepProtection = protection
        _uiState.update { it.copy(protection = protection) }
        viewModelScope.launch(Dispatchers.IO) { protection.apply(getApplication()) }
    }

    fun setEnabled(enabled: Boolean) {
        if (_uiState.value.isLoading) return
        if (!_uiState.value.isAccessActive) {
            _uiState.update { it.copy(message = "Active Root access is required to change the sleep cleanup exemption.") }
            return
        }
        val packageName = getApplication<Application>().packageName
        _uiState.update { it.copy(isLoading = true, message = null) }
        viewModelScope.launch(Dispatchers.IO) {
            // Store the intent first so a missing entry is re-applied on the next boot/ACC ON
            // even if this attempt fails (e.g. root granted later).
            preferenceManager.isKeepAliveDuringSleepRequested = enabled
            val result = SleepCleanupExemption.setExempt(packageName, enabled)
            _uiState.update {
                it.copy(
                    status = result.status,
                    isRequested = enabled,
                    isLoading = false,
                    message = (result as? SleepCleanupExemption.ChangeResult.Failure)?.message
                )
            }
        }
    }
}
