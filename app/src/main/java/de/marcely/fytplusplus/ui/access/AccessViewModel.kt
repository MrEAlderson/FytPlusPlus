package de.marcely.fytplusplus.ui.access

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.shell.AccessMode
import de.marcely.fytplusplus.shell.AccessStatus
import de.marcely.fytplusplus.shell.CommandResult
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AccessUiState(
    val activeMode: AccessMode? = null,
    val isAccessActive: Boolean = false,
    val isInitialCheckDone: Boolean = true,
    val modeStatuses: Map<AccessMode, AccessStatus> = mapOf(
        AccessMode.ROOT to AccessStatus.NOT_CONFIGURED,
        AccessMode.SHIZUKU to AccessStatus.NOT_CONFIGURED,
        AccessMode.ADB to AccessStatus.NOT_CONFIGURED
    ),
    val adbHost: String = "127.0.0.1",
    val adbPort: String = "5555",
    val adbConnectionStatusMessage: String? = null,
    val isConnectingAdb: Boolean = false,
    val testCommandInput: String = "getprop ro.fyt.platform",
    val testCommandResult: CommandResult? = null,
    val isExecutingCommand: Boolean = false
)

class AccessViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(AccessUiState())
    val uiState: StateFlow<AccessUiState> = _uiState.asStateFlow()

    init {
        _uiState.update {
            it.copy(
                adbHost = SUExecutor.adbImpl.host,
                adbPort = SUExecutor.adbImpl.port.toString(),
                activeMode = SUExecutor.activeMode.value
            )
        }
        viewModelScope.launch {
            SUExecutor.activeMode.collect { mode ->
                _uiState.update { it.copy(activeMode = mode) }
            }
        }
        viewModelScope.launch {
            SUExecutor.isAccessActive.collect { active ->
                _uiState.update { it.copy(isAccessActive = active) }
            }
        }
        viewModelScope.launch {
            SUExecutor.isInitialCheckDone.collect { done ->
                _uiState.update { it.copy(isInitialCheckDone = done) }
            }
        }
        viewModelScope.launch {
            SUExecutor.modeStatuses.collect { statuses ->
                _uiState.update { it.copy(modeStatuses = statuses) }
            }
        }
        // Same check MainActivity.onResume asks for: shares its in-flight guard and is skipped while
        // the startup check is running, so opening the app probes the access mode once, not 3 times.
        SUExecutor.refreshOnResume()
    }

    fun selectAccessMode(mode: AccessMode) {
        viewModelScope.launch(Dispatchers.IO) {
            SUExecutor.selectMode(mode)
            SUExecutor.checkStatus(mode)
        }
    }

    fun updateAdbHost(host: String) {
        _uiState.update { it.copy(adbHost = host) }
    }

    fun updateAdbPort(port: String) {
        _uiState.update { it.copy(adbPort = port) }
    }

    fun connectAdb() {
        val host = _uiState.value.adbHost.trim().ifEmpty { "127.0.0.1" }
        val port = _uiState.value.adbPort.toIntOrNull() ?: 5555

        _uiState.update { it.copy(isConnectingAdb = true, adbConnectionStatusMessage = str(R.string.common_connecting)) }

        viewModelScope.launch(Dispatchers.IO) {
            SUExecutor.saveAdbEndpoint(host, port)
            val status = SUExecutor.checkStatus(AccessMode.ADB)
            val isSuccess = status == AccessStatus.GRANTED

            _uiState.update {
                it.copy(
                    isConnectingAdb = false,
                    adbConnectionStatusMessage = if (isSuccess) {
                        str(R.string.access_connected_adb_at, host, port)
                    } else {
                        SUExecutor.adbImpl.getLastConnectionError() ?: str(R.string.access_failed_connect_adb_at, host, port)
                    }
                )
            }
            if (isSuccess && _uiState.value.activeMode == null) {
                SUExecutor.selectMode(AccessMode.ADB)
            }
        }
    }

    fun requestShizukuPermission() {
        viewModelScope.launch(Dispatchers.IO) {
            SUExecutor.shizukuImpl.requestPermission()
            val status = SUExecutor.checkStatus(AccessMode.SHIZUKU)
            if (status == AccessStatus.GRANTED && _uiState.value.activeMode == null) {
                SUExecutor.selectMode(AccessMode.SHIZUKU)
            }
        }
    }

    fun testRootPermission() {
        viewModelScope.launch(Dispatchers.IO) {
            val status = SUExecutor.checkStatus(AccessMode.ROOT)
            if (status == AccessStatus.GRANTED && _uiState.value.activeMode == null) {
                SUExecutor.selectMode(AccessMode.ROOT)
            }
        }
    }

    fun updateTestCommandInput(command: String) {
        _uiState.update { it.copy(testCommandInput = command) }
    }

    fun runTestCommand() {
        val command = _uiState.value.testCommandInput.trim()
        if (command.isEmpty()) return

        _uiState.update { it.copy(isExecutingCommand = true) }

        viewModelScope.launch(Dispatchers.IO) {
            // Whatever was typed (logcat, exit, an open quote) stays out of the shell the app works with.
            val result = SUExecutor.execute(command, isolated = true)
            _uiState.update {
                it.copy(
                    isExecutingCommand = false,
                    testCommandResult = result
                )
            }
        }
    }

    fun refreshStatuses() {
        viewModelScope.launch(Dispatchers.IO) {
            val active = _uiState.value.activeMode
            if (active != null) {
                SUExecutor.checkStatus(active)
            }
        }
    }
}
