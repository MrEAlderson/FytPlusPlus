package de.marcely.fytplusplus.ui.features.easyroot

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.ui.features.easyroot.EasyRoot.RootState
import de.marcely.fytplusplus.util.str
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
    val bootloopProtection: EasyRoot.BootloopProtection = EasyRoot.BootloopProtection.UNKNOWN,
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
    val restoreMessage: String? = null,
    /** A just-enabled protection module is waiting for the reboot that starts its watcher. */
    val protectionNeedsReboot: Boolean = false,
    val protectionMessage: String? = null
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
            val protection = withContext(Dispatchers.IO) { EasyRoot.bootloopProtection(status.state) }
            val backup = withContext(Dispatchers.IO) { EasyRoot.findBackup() }
            _uiState.update {
                it.copy(
                    status = status.state,
                    bootloopProtection = protection,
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
            val protection = withContext(Dispatchers.IO) { EasyRoot.bootloopProtection(status.state) }
            _uiState.update {
                it.copy(
                    isChecking = false,
                    rootability = result,
                    status = status.state,
                    bootloopProtection = protection,
                    magiskVersion = status.magiskVersion
                )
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
            it.copy(isConfirming = false, step = str(R.string.easy_root_starting), log = emptyList(), errorMessage = null, successMessage = null, needsReboot = false)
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
                            successMessage = str(R.string.easy_root_magisk_flashed_reboot_finish) +
                                if (out.magiskAppInstalled) "" else str(R.string.easy_root_install_magisk_app_by_hand)
                        )
                    },
                    onFailure = { e -> s.copy(step = null, backupPath = backup, errorMessage = e.message ?: str(R.string.easy_root_didnt_work_2)) }
                )
            }
        }
    }

    fun reboot() {
        if (_uiState.value.step != null) return
        _uiState.update { it.copy(step = str(R.string.easy_root_rebooting)) }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { EasyRoot.reboot() }
            // The unit is going down; nothing more to update.
        }
    }

    fun askRestore() = _uiState.update { if (it.isBusy) it else it.copy(isConfirmingRestore = true, restoreMessage = null) }
    fun dismissRestore() = _uiState.update { it.copy(isConfirmingRestore = false) }

    fun restore() {
        if (_uiState.value.step != null) return
        _uiState.update { it.copy(isConfirmingRestore = false, step = str(R.string.easy_root_restoring), log = emptyList(), restoreMessage = null) }
        job = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { EasyRoot.restore(onStep = { s -> setStep(s) }, log = ::addLog) }
            _uiState.update { s ->
                result.fold(
                    onSuccess = { s.copy(step = null, needsReboot = true, restoreMessage = str(R.string.easy_root_stock_boot_restored_reboot_finish)) },
                    onFailure = { e -> s.copy(step = null, restoreMessage = e.message ?: str(R.string.easy_root_restore_failed_2)) }
                )
            }
        }
    }

    /** Installs the OTA-survival module so the in-app updater can't bootloop the unit. */
    fun enableBootloopProtection() {
        if (_uiState.value.isBusy) return
        _uiState.update {
            it.copy(step = str(R.string.easy_root_bootloop_enabling), log = emptyList(), protectionMessage = null, protectionNeedsReboot = false)
        }
        job = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                EasyRoot.installBootloopProtection(getApplication(), onStep = { s -> setStep(s) }, log = ::addLog)
            }
            val protection = withContext(Dispatchers.IO) { EasyRoot.bootloopProtection(_uiState.value.status) }
            _uiState.update { s ->
                result.fold(
                    onSuccess = { s.copy(step = null, bootloopProtection = protection, protectionNeedsReboot = true, protectionMessage = str(R.string.easy_root_bootloop_reboot_to_start)) },
                    onFailure = { e -> s.copy(step = null, bootloopProtection = protection, protectionMessage = e.message ?: str(R.string.easy_root_bootloop_failed, "")) }
                )
            }
        }
    }

    /** Removes the OTA-survival module. */
    fun disableBootloopProtection() {
        if (_uiState.value.isBusy) return
        _uiState.update { it.copy(step = str(R.string.easy_root_bootloop_disabling), log = emptyList(), protectionMessage = null, protectionNeedsReboot = false) }
        job = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                EasyRoot.removeBootloopProtection(onStep = { s -> setStep(s) }, log = ::addLog)
            }
            val protection = withContext(Dispatchers.IO) { EasyRoot.bootloopProtection(_uiState.value.status) }
            _uiState.update { s ->
                result.fold(
                    onSuccess = { s.copy(step = null, bootloopProtection = protection, protectionMessage = str(R.string.easy_root_bootloop_turned_off)) },
                    onFailure = { e -> s.copy(step = null, bootloopProtection = protection, protectionMessage = e.message ?: str(R.string.easy_root_bootloop_failed, "")) }
                )
            }
        }
    }

    private fun setStep(step: String) = _uiState.update { it.copy(step = step) }
    private fun addLog(line: String) = _uiState.update { it.copy(log = (it.log + line).takeLast(80)) }
}
