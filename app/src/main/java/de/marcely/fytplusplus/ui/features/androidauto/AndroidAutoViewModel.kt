package de.marcely.fytplusplus.ui.features.androidauto

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AndroidAutoUiState(
    val isAccessActive: Boolean = false,
    /** Whether the root daemon is actually running now. */
    val isActive: Boolean = false,
    val isLoading: Boolean = false,
    val message: String? = null,
    /** Capture (diagnostic) mode: log the handshake without answering it. */
    val isCaptureMode: Boolean = false,
    /** Last lines of the responder daemon's log (what it saw / answered); null if none yet. */
    val log: String? = null
)

class AndroidAutoViewModel(application: Application) : AndroidViewModel(application) {
    private val preferenceManager = PreferenceManager.getInstance(application)

    private val _uiState = MutableStateFlow(
        AndroidAutoUiState(isCaptureMode = preferenceManager.isAndroidAutoRejectCaptureMode)
    )
    val uiState: StateFlow<AndroidAutoUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            SUExecutor.isAccessActive.collect { active ->
                _uiState.update { it.copy(isAccessActive = active) }
                refresh()
            }
        }
    }

    /** Re-reads whether the daemon is running and its latest log (also on resume). */
    fun refresh() {
        if (!_uiState.value.isAccessActive) {
            _uiState.update { it.copy(isActive = false) }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            // Self-heal: if the user opted in but the daemon died (sleep cleanup, reboot), bring it back.
            if (!_uiState.value.isLoading) {
                AndroidAutoReject.ensureRunning(getApplication())
            }
            val active = AndroidAutoReject.isActive(getApplication())
            val log = AndroidAutoReject.readLog(getApplication())
            _uiState.update { if (it.isLoading) it else it.copy(isActive = active, log = log) }
        }
    }

    fun setEnabled(enabled: Boolean) {
        if (_uiState.value.isLoading) return
        if (!_uiState.value.isAccessActive) {
            _uiState.update { it.copy(message = str(R.string.android_auto_active_root_access_required_android)) }
            return
        }
        _uiState.update { it.copy(isLoading = true, message = null) }
        viewModelScope.launch(Dispatchers.IO) {
            // Store the intent first so a cold start (reboot) re-applies it even if this attempt fails.
            preferenceManager.isAndroidAutoRejectEnabled = enabled
            publish(AndroidAutoReject.apply(getApplication(), enabled))
        }
    }

    /**
     * Switches between respond and capture (log-only) mode. If the daemon is running, it is
     * restarted in the new mode. Stored either way so the next start uses it.
     */
    fun setCaptureMode(capture: Boolean) {
        if (_uiState.value.isLoading || _uiState.value.isCaptureMode == capture) return
        preferenceManager.isAndroidAutoRejectCaptureMode = capture
        _uiState.update { it.copy(isCaptureMode = capture) }
        if (!_uiState.value.isActive) return
        _uiState.update { it.copy(isLoading = true, message = null) }
        viewModelScope.launch(Dispatchers.IO) { publish(AndroidAutoReject.restart(getApplication())) }
    }

    private fun publish(result: AndroidAutoReject.Result) {
        val log = AndroidAutoReject.readLog(getApplication())
        _uiState.update {
            it.copy(
                isActive = (result as? AndroidAutoReject.Result.Ok)?.isActive ?: it.isActive,
                isLoading = false,
                message = (result as? AndroidAutoReject.Result.Failure)?.message,
                log = log
            )
        }
    }
}
