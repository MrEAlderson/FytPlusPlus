package de.marcely.fytplusplus.ui.features.easyroot

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.ui.features.easyroot.EasyRoot.RootState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class EasyRootUiState(
    val status: RootState = RootState.UNKNOWN,
    val magiskVersion: String? = null,
    val isLoadingStatus: Boolean = false,
    val rootability: EasyRoot.Rootability? = null,
    val isChecking: Boolean = false,
    /** The install confirmation is showing. */
    val isConfirming: Boolean = false,
    val step: String? = null,
    val log: List<String> = emptyList(),
    val successMessage: String? = null,
    val errorMessage: String? = null,
    /** A flashed install is waiting for the reboot that finishes it. */
    val needsReboot: Boolean = false,
    val backupPath: String? = null,
    val isConfirmingRestore: Boolean = false,
    val restoreMessage: String? = null
) {
    val isBusy: Boolean get() = isLoadingStatus || isChecking || step != null
}

class EasyRootViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(EasyRootUiState())
    val uiState: StateFlow<EasyRootUiState> = _uiState.asStateFlow()

    private var job: Job? = null

    /** Re-reads the root state and any existing backup whenever the page comes to the front. */
    fun refresh() {
        if (_uiState.value.step != null) return
        _uiState.update { it.copy(isLoadingStatus = true) }
        viewModelScope.launch {
            val status = withContext(Dispatchers.IO) { EasyRoot.detectStatus() }
            val backup = withContext(Dispatchers.IO) { EasyRoot.findBackup() }
            _uiState.update {
                it.copy(
                    status = status.state,
                    magiskVersion = status.magiskVersion,
                    isLoadingStatus = false,
                    backupPath = backup
                )
            }
        }
    }

    fun checkRootability() {
        if (_uiState.value.isBusy) return
        _uiState.update { it.copy(isChecking = true, errorMessage = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { EasyRoot.checkRootability() }
            val status = withContext(Dispatchers.IO) { EasyRoot.detectStatus() }
            _uiState.update {
                it.copy(isChecking = false, rootability = result, status = status.state, magiskVersion = status.magiskVersion)
            }
        }
    }

    fun askInstall() = _uiState.update {
        if (it.isBusy || it.rootability?.canRoot != true) it else it.copy(isConfirming = true, errorMessage = null, successMessage = null)
    }

    fun dismissInstall() = _uiState.update { it.copy(isConfirming = false) }

    fun install() {
        val state = _uiState.value
        if (state.isBusy || state.rootability?.canRoot != true) return
        _uiState.update {
            it.copy(isConfirming = false, step = "Starting", log = emptyList(), errorMessage = null, successMessage = null, needsReboot = false)
        }
        job = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                EasyRoot.install(getApplication(), onStep = { s -> setStep(s) }, log = ::addLog)
            }
            val backup = withContext(Dispatchers.IO) { EasyRoot.findBackup() }
            _uiState.update { s ->
                result.fold(
                    onSuccess = { out ->
                        s.copy(
                            step = null,
                            needsReboot = true,
                            backupPath = out.backupPath,
                            successMessage = "Magisk is flashed. Reboot to finish." +
                                if (out.magiskAppInstalled) "" else " Install the Magisk app by hand afterwards."
                        )
                    },
                    onFailure = { e -> s.copy(step = null, backupPath = backup, errorMessage = e.message ?: "It didn't work.") }
                )
            }
        }
    }

    fun reboot() {
        if (_uiState.value.step != null) return
        _uiState.update { it.copy(step = "Rebooting") }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { EasyRoot.reboot() }
            // The unit is going down; nothing more to update.
        }
    }

    fun askRestore() = _uiState.update { if (it.isBusy) it else it.copy(isConfirmingRestore = true, restoreMessage = null) }
    fun dismissRestore() = _uiState.update { it.copy(isConfirmingRestore = false) }

    fun restore() {
        if (_uiState.value.step != null) return
        _uiState.update { it.copy(isConfirmingRestore = false, step = "Restoring", log = emptyList(), restoreMessage = null) }
        job = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { EasyRoot.restore(onStep = { s -> setStep(s) }, log = ::addLog) }
            _uiState.update { s ->
                result.fold(
                    onSuccess = { s.copy(step = null, needsReboot = true, restoreMessage = "Stock boot restored. Reboot to finish.") },
                    onFailure = { e -> s.copy(step = null, restoreMessage = e.message ?: "Restore failed.") }
                )
            }
        }
    }

    private fun setStep(step: String) = _uiState.update { it.copy(step = step) }
    private fun addLog(line: String) = _uiState.update { it.copy(log = (it.log + line).takeLast(80)) }
}
