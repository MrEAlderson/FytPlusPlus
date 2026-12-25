package de.marcely.fytplusplus.ui.features.easyroot

import android.app.Application
import android.util.Log
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.ui.features.easyroot.EasyRoot.RootState
import de.marcely.fytplusplus.util.AppScope
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
    /** Why the unit must not be restarted now: the boot partition is damaged or still being written. */
    val rebootProblem: String? = null,
    val backupPath: String? = null,
    val isConfirmingRestore: Boolean = false,
    val restoreMessage: String? = null,
    val protectionMessage: String? = null
) {
    val isBusy: Boolean get() = isLoadingStatus || isChecking || step != null

    /**
     * After a restore: [problem] is why it failed, null if it didn't. A root that was flashed before still
     * waits for its reboot if nothing was written, so [needsReboot] stays.
     */
    internal fun afterRestore(problem: String?, rebootProblem: String?): EasyRootUiState =
        if (problem == null) {
            copy(
                needsReboot = true, rebootProblem = null, errorMessage = null,
                successMessage = null, // It was about the root that is gone now.
                restoreMessage = str(R.string.easy_root_stock_boot_restored_reboot_finish)
            )
        } else {
            copy(rebootProblem = rebootProblem, restoreMessage = problem.takeIf { it != rebootProblem })
        }
}

/**
 * The state and the running operation belong to the process, not to the page: an operation goes on after the
 * page or its activity is gone, and a page opened later shows it instead of allowing a second one.
 */
class EasyRootViewModel(application: Application) : AndroidViewModel(application) {
    val uiState: StateFlow<EasyRootUiState> = _uiState.asStateFlow()

    /** Re-reads the root state and any existing backup whenever the page comes to the front. */
    fun refresh() {
        if (_uiState.value.step != null || _uiState.value.isLoadingStatus) return
        _uiState.update { it.copy(isLoadingStatus = true) }
        AppScope.scope.launch {
            try {
                val status = EasyRoot.detectStatus()
                val protection = EasyRoot.bootloopProtection(status.state)
                val backup = EasyRoot.findBackup()
                val flash = EasyRoot.lastFlash()
                _uiState.update {
                    it.copy(
                        status = status.state,
                        bootloopProtection = protection,
                        magiskVersion = status.magiskVersion,
                        isLoadingStatus = false,
                        // Without a connection nothing is known, so a warning stays.
                        rebootProblem = if (status.state == RootState.UNKNOWN) it.rebootProblem else EasyRoot.rebootProblem(flash),
                        backupPath = backup
                    )
                }
                if (flash != null) resume(flash)
            } finally {
                _uiState.update { it.copy(isLoadingStatus = false) }
            }
        }
    }

    /** Picks up a boot image an earlier process of the app began to write, or its outcome. */
    private fun resume(flash: BootImages.Flash) {
        if (flash.state == BootImages.FlashState.RUNNING) {
            val isRoot = flash.kind == BootImages.FlashKind.ROOT
            operate(str(if (isRoot) R.string.easy_root_writing_patched_boot_image else R.string.easy_root_restoring_stock_boot_image)) {
                val last = EasyRoot.awaitFlash() ?: flash
                outcome(last)
            }
            return
        }
        // Nothing is different on the unit then.
        if (flash.state == BootImages.FlashState.REFUSED || flash.state == BootImages.FlashState.REVERTED) return
        val change = outcome(flash)
        // Not if something else was started in the meantime, or it is known already.
        _uiState.update { if (it.step != null || it.needsReboot) it else it.change() }
    }

    private fun outcome(flash: BootImages.Flash): EasyRootUiState.() -> EasyRootUiState {
        val problem = EasyRoot.flashProblem(flash)
        val rebootProblem = EasyRoot.rebootProblem(flash)
        val hasApp = EasyRoot.isMagiskAppInstalled()
        return change {
            when {
                flash.kind == BootImages.FlashKind.RESTORE -> afterRestore(problem, rebootProblem)
                problem != null -> copy(rebootProblem = rebootProblem, errorMessage = problem.takeIf { it != rebootProblem })
                else -> copy(needsReboot = true, rebootProblem = null, successMessage = flashedMessage(hasApp))
            }
        }
    }

    private fun flashedMessage(hasMagiskApp: Boolean) = str(R.string.easy_root_magisk_flashed_reboot_finish) +
        if (hasMagiskApp) "" else str(R.string.easy_root_install_magisk_app_by_hand)

    fun checkRootability() {
        if (_uiState.value.isBusy) return
        _uiState.update { it.copy(isChecking = true, errorMessage = null) }
        AppScope.scope.launch {
            try {
                val result = EasyRoot.checkRootability()
                val status = EasyRoot.detectStatus()
                val protection = EasyRoot.bootloopProtection(status.state)
                _uiState.update {
                    it.copy(
                        rootability = result,
                        status = status.state,
                        bootloopProtection = protection,
                        magiskVersion = status.magiskVersion
                    )
                }
            } finally {
                _uiState.update { it.copy(isChecking = false) }
            }
        }
    }

    fun askInstall() = _uiState.update {
        if (it.isBusy || it.rebootProblem != null || it.rootability?.canRoot != true) it else it.copy(isConfirming = true, errorMessage = null, successMessage = null)
    }

    fun dismissInstall() = _uiState.update { it.copy(isConfirming = false) }

    fun install() {
        if (_uiState.value.rootability?.canRoot != true) return
        operate(
            str(R.string.easy_root_starting),
            prepare = { copy(isConfirming = false, log = emptyList(), errorMessage = null, successMessage = null, needsReboot = false) },
            failed = { copy(errorMessage = it) }
        ) {
            val result = EasyRoot.install(getApplication(), onStep = ::setStep, log = ::addLog)
            val backup = EasyRoot.findBackup()
            val out = result.getOrNull()
            if (out != null) {
                change {
                    copy(
                        needsReboot = true, rebootProblem = null, backupPath = out.backupPath,
                        successMessage = flashedMessage(out.magiskAppInstalled)
                    )
                }
            } else {
                val rebootProblem = EasyRoot.rebootProblem(EasyRoot.lastFlash())
                val problem = result.message(R.string.easy_root_didnt_work_2)
                change { copy(backupPath = backup, rebootProblem = rebootProblem, errorMessage = problem.takeIf { it != rebootProblem }) }
            }
        }
    }

    fun reboot() {
        operate(str(R.string.easy_root_rebooting)) {
            val refused = EasyRoot.reboot()
            if (refused != null) return@operate change { copy(rebootProblem = refused) }
            // The unit is going down, and this with it. Still here: it didn't.
            Thread.sleep(REBOOT_WAIT_MS)
            val problem = str(R.string.easy_root_reboot_failed)
            change { if (status == RootState.ROOTED) copy(protectionMessage = problem) else copy(errorMessage = problem) }
        }
    }

    fun askRestore() = _uiState.update { if (it.isBusy) it else it.copy(isConfirmingRestore = true, restoreMessage = null) }
    fun dismissRestore() = _uiState.update { it.copy(isConfirmingRestore = false) }

    fun restore() {
        operate(
            str(R.string.easy_root_restoring),
            prepare = { copy(isConfirmingRestore = false, log = emptyList(), restoreMessage = null) },
            failed = { copy(restoreMessage = it) }
        ) {
            val result = EasyRoot.restore(getApplication(), onStep = ::setStep, log = ::addLog)
            val problem = if (result.isSuccess) null else result.message(R.string.easy_root_restore_failed_2)
            val rebootProblem = if (problem == null) null else EasyRoot.rebootProblem(EasyRoot.lastFlash())
            change { afterRestore(problem, rebootProblem) }
        }
    }

    /** Installs the module that keeps the in-app updater from bootlooping the unit. */
    fun enableBootloopProtection() = changeProtection(R.string.easy_root_bootloop_enabling, null) {
        EasyRoot.installBootloopProtection(getApplication(), onStep = ::setStep, log = ::addLog)
    }

    /** Removes that module. */
    fun disableBootloopProtection() = changeProtection(R.string.easy_root_bootloop_disabling, R.string.easy_root_bootloop_turned_off) {
        EasyRoot.removeBootloopProtection(onStep = ::setStep, log = ::addLog)
    }

    private fun changeProtection(@StringRes step: Int, @StringRes done: Int?, work: () -> Result<Unit>) {
        operate(
            str(step),
            prepare = { copy(log = emptyList(), protectionMessage = null) },
            failed = { copy(protectionMessage = it) }
        ) {
            val result = work()
            val protection = EasyRoot.bootloopProtection(_uiState.value.status)
            val message = if (result.isSuccess) done?.let { str(it) } else result.message(R.string.easy_root_didnt_work_2)
            change { copy(bootloopProtection = protection, protectionMessage = message) }
        }
    }

    private fun Result<*>.message(@StringRes fallback: Int): String = exceptionOrNull()?.message ?: str(fallback)

    internal companion object {
        private const val TAG = "EasyRoot"
        private const val REBOOT_WAIT_MS = 20_000L

        private val _uiState = MutableStateFlow(EasyRootUiState())

        /**
         * Runs [work] unless another operation is running. What it returns is applied to the state together
         * with the end of the operation; [failed] is for what nobody expected. The end always comes: as long
         * as [EasyRootUiState.step] is set, the whole page is locked, the restore included.
         */
        fun operate(
            step: String,
            prepare: EasyRootUiState.() -> EasyRootUiState = { this },
            failed: EasyRootUiState.(String) -> EasyRootUiState = { copy(errorMessage = it) },
            work: () -> (EasyRootUiState.() -> EasyRootUiState)
        ) {
            while (true) {
                val state = _uiState.value
                if (state.step != null) return
                if (_uiState.compareAndSet(state, state.prepare().copy(step = step))) break
            }
            AppScope.scope.launch {
                var change = change { this }
                try {
                    change = work()
                } catch (e: Throwable) {
                    // Errors too, such as running out of memory. Their messages are nothing for the user.
                    Log.e(TAG, "Operation failed", e)
                    val message = (e as? Exception)?.message ?: str(R.string.easy_root_didnt_work_2)
                    change = change { failed(message) }
                } finally {
                    // In one update: a second one could end an operation started in between.
                    _uiState.update { it.change().copy(step = null) }
                }
            }
        }

        /** What an operation does to the state when it is over. */
        private fun change(change: EasyRootUiState.() -> EasyRootUiState) = change

        fun setStep(step: String) = _uiState.update { it.copy(step = step) }
        fun addLog(line: String) = _uiState.update { it.copy(log = (it.log + line).takeLast(80)) }
    }
}
