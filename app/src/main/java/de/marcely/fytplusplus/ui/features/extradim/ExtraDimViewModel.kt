package de.marcely.fytplusplus.ui.features.extradim

import android.app.Application
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.ui.features.formatTimedStatus
import de.marcely.fytplusplus.util.AccListenerService
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The Extra Dim fix; exactly one is active. */
enum class ExtraDimMode(@param:StringRes private val titleRes: Int) {
    OFF(R.string.common_off),
    BASIC(R.string.common_basic),
    ADVANCED(R.string.common_advanced);

    val title: String get() = str(titleRes)

    companion object {
        /** @param persistSetting output of `settings get secure reduce_bright_colors_persist_across_reboots` */
        fun of(isResyncEnabled: Boolean, persistSetting: String): ExtraDimMode = when {
            isResyncEnabled -> ADVANCED
            persistSetting.trim() == "0" -> BASIC
            else -> OFF
        }
    }
}

data class ExtraDimUiState(
    val mode: ExtraDimMode = ExtraDimMode.OFF,
    val isLoading: Boolean = false,
    val message: String? = null,
    val isAccessActive: Boolean = false,
    /** Progress or outcome of the latest re-apply ("14:02 · Extra Dim re-applied ..."). */
    val resyncStatus: String? = null,
    val isResyncRunning: Boolean = false,
    /** False only if the device certainly has no Extra Dim. */
    val isSupported: Boolean = true
)

class ExtraDimViewModel(application: Application) : AndroidViewModel(application) {
    private val preferenceManager = PreferenceManager.getInstance(application)

    @Volatile
    private var isAvailable: Boolean? = null

    private val _uiState = MutableStateFlow(
        ExtraDimUiState(
            mode = if (preferenceManager.isExtraDimResyncEnabled) ExtraDimMode.ADVANCED else ExtraDimMode.OFF,
            resyncStatus = formatTimedStatus(
                preferenceManager.extraDimResyncLastStatus,
                preferenceManager.extraDimResyncLastAt
            )
        )
    )
    val uiState: StateFlow<ExtraDimUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            ExtraDimResync.status.collect { status ->
                if (status == null) return@collect
                _uiState.update {
                    it.copy(
                        resyncStatus = formatTimedStatus(status.message, status.atMillis),
                        isResyncRunning = status.isRunning
                    )
                }
            }
        }
        viewModelScope.launch {
            SUExecutor.isAccessActive.collect { active ->
                _uiState.update { it.copy(isAccessActive = active) }
                // The value is read via shell; without access it would just fail.
                if (active) refresh()
            }
        }
    }

    /** "Advanced" is FYT++'s own setting; "Basic" is the system setting, which needs the shell to read. */
    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            val mode = readMode()
            // Doesn't change, so it is asked until there is an answer.
            if (isAvailable == null && SUExecutor.isAccessActive.value) isAvailable = ExtraDimResync.isAvailable()
            _uiState.update {
                (if (it.isLoading) it else it.copy(mode = mode)).copy(isSupported = isAvailable != false)
            }
        }
    }

    private fun readMode(): ExtraDimMode = ExtraDimMode.of(
        isResyncEnabled = preferenceManager.isExtraDimResyncEnabled,
        persistSetting = SUExecutor.execute("settings get secure $KEY_EXTRA_DIM_PERSIST").stdout
    )

    fun setMode(mode: ExtraDimMode) {
        if (_uiState.value.isLoading || _uiState.value.mode == mode) return
        if (!_uiState.value.isAccessActive) {
            _uiState.update {
                it.copy(message = str(R.string.extra_dim_active_shell_access_root_shizuku))
            }
            return
        }

        _uiState.update { it.copy(isLoading = true, message = null) }

        viewModelScope.launch(Dispatchers.IO) {
            // Advanced includes Basic.
            val persist = if (mode == ExtraDimMode.OFF) "1" else "0"
            val write = SUExecutor.execute("settings put secure $KEY_EXTRA_DIM_PERSIST $persist")
            // Show what the system really has now, not what was requested.
            val readBack = SUExecutor.execute("settings get secure $KEY_EXTRA_DIM_PERSIST")
            val isWritten = if (readBack.isSuccess) readBack.stdout.trim() == persist else write.isSuccess
            if (isWritten) {
                preferenceManager.isExtraDimResyncEnabled = mode == ExtraDimMode.ADVANCED
                // Nothing recorded yet for the next wake-up: start from "unknown" rather than a stale value.
                if (mode != ExtraDimMode.ADVANCED) preferenceManager.extraDimStateAtSleep = ExtraDimResync.SLEEP_STATE_NONE
                AccListenerService.sync(getApplication())
            }
            val modeNow = readMode()
            _uiState.update {
                it.copy(
                    mode = modeNow,
                    isLoading = false,
                    message = if (isWritten) null
                    else str(R.string.extra_dim_could_not_change_extra_dim, write.exitCode)
                )
            }
        }
    }

    /** Pushes the current Extra Dim state to the display right away (works in every mode). */
    fun resyncNow() {
        ExtraDimResync.start(getApplication(), ExtraDimResync.Trigger.MANUAL)
    }

    private companion object {
        const val KEY_EXTRA_DIM_PERSIST = "reduce_bright_colors_persist_across_reboots"
    }
}
