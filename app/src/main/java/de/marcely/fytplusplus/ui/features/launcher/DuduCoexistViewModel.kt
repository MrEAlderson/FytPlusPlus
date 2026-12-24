package de.marcely.fytplusplus.ui.features.launcher

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.ui.launcher.DuduCoexist
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DuduCoexistUiState(
    val isAccessActive: Boolean = false,
    /** Whether the overlay daemon is actually running now. */
    val isActive: Boolean = false,
    val isLoading: Boolean = false,
    val message: String? = null,
    /** The launcher component the daemon overlays; null = none chosen yet. */
    val overlayTarget: String? = null,
    /** Last lines of the daemon's log; null if none yet. */
    val log: String? = null
)

class DuduCoexistViewModel(application: Application) : AndroidViewModel(application) {
    private val preferenceManager = PreferenceManager.getInstance(application)

    private val _uiState = MutableStateFlow(
        DuduCoexistUiState(overlayTarget = DuduCoexist.overlayTarget(application))
    )
    val uiState: StateFlow<DuduCoexistUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            SUExecutor.isAccessActive.collect { active ->
                _uiState.update { it.copy(isAccessActive = active) }
                refresh()
            }
        }
    }

    /** Re-reads whether the daemon is running and its log (also on resume). */
    fun refresh() {
        val target = DuduCoexist.overlayTarget(getApplication())
        _uiState.update { it.copy(overlayTarget = target) }
        if (!_uiState.value.isAccessActive) {
            _uiState.update { it.copy(isActive = false) }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            // Self-heal: if the user opted in but the daemon died (sleep cleanup, reboot), bring it back.
            if (!_uiState.value.isLoading) {
                DuduCoexist.ensureRunning(getApplication())
            }
            val active = DuduCoexist.isActive(getApplication())
            val log = DuduCoexist.readLog(getApplication())
            _uiState.update { if (it.isLoading) it else it.copy(isActive = active, log = log) }
        }
    }

    fun setEnabled(enabled: Boolean) {
        if (_uiState.value.isLoading) return
        if (enabled && !_uiState.value.isAccessActive) {
            _uiState.update { it.copy(message = str(R.string.dudu_coexist_active_root_access_required_dudu)) }
            return
        }
        if (enabled && DuduCoexist.overlayTarget(getApplication()) == null) {
            _uiState.update { it.copy(message = str(R.string.common_pick_launcher_use_first)) }
            return
        }
        _uiState.update { it.copy(isLoading = true, message = null) }
        viewModelScope.launch(Dispatchers.IO) {
            // Store the intent first so a cold start (reboot) re-applies it even if this attempt fails.
            preferenceManager.isDuduCoexistEnabled = enabled
            val result = DuduCoexist.apply(getApplication(), enabled)
            val log = DuduCoexist.readLog(getApplication())
            _uiState.update {
                it.copy(
                    isActive = (result as? DuduCoexist.Result.Ok)?.isActive ?: it.isActive,
                    isLoading = false,
                    message = (result as? DuduCoexist.Result.Failure)?.message,
                    overlayTarget = DuduCoexist.overlayTarget(getApplication()),
                    log = log
                )
            }
        }
    }
}
