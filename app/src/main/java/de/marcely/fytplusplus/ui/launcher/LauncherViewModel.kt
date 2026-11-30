package de.marcely.fytplusplus.ui.launcher

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.SystemProperties
import de.marcely.fytplusplus.events.EventApp
import de.marcely.fytplusplus.events.EventCategory
import de.marcely.fytplusplus.events.EventLevel
import de.marcely.fytplusplus.events.EventLog
import de.marcely.fytplusplus.shell.CommandResult
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LauncherUiState(
    val launchers: List<LauncherApp> = emptyList(),
    val currentDefault: LauncherApp? = null,
    val isLoading: Boolean = false,
    val isAccessActive: Boolean = false,
    val actionMessage: String? = null,
    val lastCommandResult: CommandResult? = null,
    val isSettingDefault: Boolean = false,
    val isDefaultLauncherPropSet: Boolean = false
)

class LauncherViewModel(
    application: Application,
    private val repository: LauncherRepository = PackageManagerLauncherRepository(application),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : AndroidViewModel(application) {

    constructor(application: Application) : this(
        application = application,
        repository = PackageManagerLauncherRepository(application),
        ioDispatcher = Dispatchers.IO
    )

    private val _uiState = MutableStateFlow(LauncherUiState())
    val uiState: StateFlow<LauncherUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            SUExecutor.isAccessActive.collect { active ->
                _uiState.update { it.copy(isAccessActive = active) }
            }
        }
        refreshLaunchers()
    }

    fun refreshLaunchers() {
        _uiState.update { it.copy(isLoading = true) }
        viewModelScope.launch(ioDispatcher) {
            val list = repository.getInstalledLaunchers()
            val currentDefault = list.firstOrNull { it.isDefault }
            val launcherProp = SystemProperties.get("persist.lsec.launcher")
            val isPropSet = !launcherProp.isNullOrBlank()
            _uiState.update {
                it.copy(
                    launchers = list,
                    currentDefault = currentDefault,
                    isLoading = false,
                    isDefaultLauncherPropSet = isPropSet
                )
            }
        }
    }

    fun selectLauncher(launcher: LauncherApp) {
        try {
            PreferenceManager.getInstance(getApplication()).preferredLauncherComponent = launcher.componentNameString
        } catch (_: Exception) {}

        _uiState.update { it.copy(isSettingDefault = true) }

        viewModelScope.launch(ioDispatcher) {
            val pkg = launcher.packageName
            // persist.* props can only be set by root/system (SELinux denies the shell uid used by
            // Shizuku/ADB). Without it, the FYT firmware may revert the launcher after sleep.
            val propResult = SUExecutor.execute("setprop persist.lsec.launcher $pkg")

            val component = "${launcher.packageName}/${launcher.activityName}"
            val cmd1 = "cmd package set-home-activity $component"
            var result = SUExecutor.execute(cmd1)

            if (!result.isSuccess) {
                val cmd2 = "pm set-home-activity $component"
                result = SUExecutor.execute(cmd2)
            }

            val isSuccess = result.isSuccess
            val baseMessage = if (isSuccess) {
                "Successfully set default launcher to ${launcher.label}."
            } else {
                "Command finished with exit code ${result.exitCode}."
            }
            val message = if (propResult.isSuccess) {
                baseMessage
            } else {
                "$baseMessage FYT launcher property could not be set (needs root), so the choice may not survive sleep/reboot."
            }

            EventLog.add(
                EventCategory.SYSTEM,
                if (isSuccess && propResult.isSuccess) EventLevel.SUCCESS else EventLevel.WARNING,
                if (isSuccess) "Default launcher changed" else "Default launcher not changed",
                message,
                listOf(EventApp(pkg, launcher.label))
            )
            _uiState.update {
                it.copy(
                    isSettingDefault = false,
                    actionMessage = message,
                    lastCommandResult = result
                )
            }

            refreshLaunchers()
        }
    }

    fun resetDefaultLauncher() {
        _uiState.update { it.copy(isSettingDefault = true) }

        viewModelScope.launch(ioDispatcher) {
            SUExecutor.execute("setprop persist.lsec.launcher \"\"")

            SUExecutor.execute("cmd package set-home-activity \"\"")
            SUExecutor.execute("cmd package clear-home-activity")

            try {
                PreferenceManager.getInstance(getApplication()).preferredLauncherComponent = null
            } catch (_: Exception) {}

            _uiState.update {
                it.copy(
                    isSettingDefault = false,
                    actionMessage = "Reset default launcher configuration.",
                    lastCommandResult = CommandResult(0, "")
                )
            }

            refreshLaunchers()
        }
    }

    fun clearActionMessage() {
        _uiState.update { it.copy(actionMessage = null) }
    }

    class Factory(private val application: Application) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return LauncherViewModel(application) as T
        }
    }
}
