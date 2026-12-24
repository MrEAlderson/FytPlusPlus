package de.marcely.fytplusplus.ui.features.wifi.lab

import android.app.Application
import android.content.ContentValues
import android.os.Build
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.shell.shellQuote
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class WifiLabUiState(
    val hotspots: List<String> = emptyList(),
    val selectedSsid: String? = null,
    val scanRuns: Int = 5,
    val tryIw: Boolean = false,
    val connectRuns: Int = 1,
    /** Asked once before the connect benchmark, because it switches Wi-Fi off. */
    val isConfirmingConnect: Boolean = false,
    val runningStep: String? = null,
    val log: List<String> = emptyList(),
    val data: WifiLabData = WifiLabData(),
    val message: String? = null,
    val exportedPath: String? = null,
    val exportError: String? = null
) {
    val isRunning: Boolean get() = runningStep != null
}

class WifiLabViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(WifiLabUiState())
    val uiState: StateFlow<WifiLabUiState> = _uiState.asStateFlow()

    private var job: Job? = null

    init {
        refreshHotspots()
    }

    fun refreshHotspots() {
        val ssids = PreferenceManager.getInstance(getApplication()).wifiWithBluetoothSsids
        _uiState.update { s ->
            s.copy(hotspots = ssids, selectedSsid = s.selectedSsid?.takeIf { it in ssids } ?: ssids.firstOrNull())
        }
    }

    fun selectSsid(ssid: String) = _uiState.update { if (it.isRunning) it else it.copy(selectedSsid = ssid) }
    fun setScanRuns(runs: Int) = _uiState.update { if (it.isRunning) it else it.copy(scanRuns = runs) }
    fun setTryIw(enabled: Boolean) = _uiState.update { if (it.isRunning) it else it.copy(tryIw = enabled) }
    fun setConnectRuns(runs: Int) = _uiState.update { if (it.isRunning) it else it.copy(connectRuns = runs) }
    fun askConnect() = _uiState.update { it.copy(isConfirmingConnect = true) }
    fun dismissConnect() = _uiState.update { it.copy(isConfirmingConnect = false) }

    fun clear() = _uiState.update {
        if (it.isRunning) it else it.copy(data = WifiLabData(), log = emptyList(), message = null, exportedPath = null, exportError = null)
    }

    fun cancel() {
        job?.cancel()
    }

    fun runChecks() = launchStep(str(R.string.common_checking_unit), needsHotspot = false) { app ->
        val text = WifiLab.probeCapabilities(::log)
        _uiState.update { it.copy(data = it.data.copy(capabilities = text)) }
        log("Checks done. iw ${if (WifiLab.hasIw(text)) "is available" else "is not available"}.")
    }

    fun runScans() = launchStep(str(R.string.wifi_lab_measuring_scans), needsHotspot = false) { app ->
        val state = _uiState.value
        val iw = state.tryIw && WifiLab.hasIw(state.data.capabilities)
        if (state.tryIw && !iw) log("Run the checks first (or iw isn't on this unit): channel scan skipped.")
        _uiState.update { it.copy(data = it.data.copy(targetSsid = state.selectedSsid)) }
        WifiLab.measureScans(
            context = app,
            ssid = state.selectedSsid,
            runs = state.scanRuns,
            tryIw = iw,
            log = ::log,
            onScan = { t -> _uiState.update { it.copy(data = it.data.copy(scanTrials = it.data.scanTrials + t)) } },
            onChannel = { t -> _uiState.update { it.copy(data = it.data.copy(channelTrials = it.data.channelTrials + t)) } }
        )
    }

    fun runConnect() {
        _uiState.update { it.copy(isConfirmingConnect = false) }
        launchStep(str(R.string.wifi_lab_measuring_connects), needsHotspot = true) { app ->
            val state = _uiState.value
            _uiState.update { it.copy(data = it.data.copy(targetSsid = state.selectedSsid)) }
            WifiLab.measureConnect(
                context = app,
                runsPerMode = state.connectRuns,
                log = ::log,
                onTrial = { t -> _uiState.update { it.copy(data = it.data.copy(connectTrials = it.data.connectTrials + t)) } }
            )
        }
    }

    private fun launchStep(name: String, needsHotspot: Boolean, block: suspend (Application) -> Unit) {
        val state = _uiState.value
        if (state.isRunning) return
        val app: Application = getApplication()
        when (val pre = WifiLab.check(app, needsHotspot, state.selectedSsid)) {
            is WifiLab.Precondition.Blocked -> {
                _uiState.update { it.copy(message = pre.reason) }
                return
            }
            WifiLab.Precondition.Ok -> Unit
        }
        // The saved file no longer matches the results once they change.
        _uiState.update {
            it.copy(runningStep = name, message = null, log = emptyList(), exportedPath = null, exportError = null)
        }
        job = viewModelScope.launch {
            try {
                WifiLab.exclusive { block(app) }
                _uiState.update { it.copy(message = str(R.string.wifi_lab_done, name)) }
            } catch (e: CancellationException) {
                _uiState.update { it.copy(message = str(R.string.wifi_lab_stopped, name)) }
                throw e
            } catch (e: Throwable) {
                log("Failed: ${e.message ?: e.javaClass.simpleName}")
                _uiState.update { it.copy(message = str(R.string.wifi_lab_failed, name, e.message ?: e.javaClass.simpleName)) }
            } finally {
                _uiState.update { it.copy(runningStep = null) }
            }
        }
    }

    private fun log(line: String) = _uiState.update { it.copy(log = (it.log + line).takeLast(60)) }

    /** Saves the report to Downloads. */
    fun export() {
        val state = _uiState.value
        if (state.data.isEmpty) {
            _uiState.update { it.copy(exportError = str(R.string.wifi_lab_nothing_measured_yet), exportedPath = null) }
            return
        }
        val text = WifiLabReport.build(state.data)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { save(text) }
            _uiState.update {
                if (result.isSuccess) it.copy(exportedPath = result.getOrNull(), exportError = null)
                else it.copy(exportedPath = null, exportError = result.exceptionOrNull()?.message ?: str(R.string.wifi_lab_could_not_save))
            }
        }
    }

    private fun save(text: String): Result<String> {
        val app: Application = getApplication()
        val name = "fytplusplus-wifilab-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}.txt"
        // First choice: the system's own Downloads API; needs no permission and no shell.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(MediaStore.Downloads.RELATIVE_PATH, "Download")
                }
                val uri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    app.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } ?: error("no stream")
                    return Result.success("Download/$name")
                }
            } catch (_: Exception) {
                // Fall through to the shell.
            }
        }
        return try {
            val cache = File(app.cacheDir, name).apply { writeText(text) }
            val target = "/sdcard/Download/$name"
            val result = SUExecutor.execute("mkdir -p /sdcard/Download; cp ${shellQuote(cache.absolutePath)} ${shellQuote(target)}")
            cache.delete()
            if (result.isSuccess) Result.success("Download/$name") else Result.failure(Exception(result.stderr.ifBlank { str(R.string.wifi_lab_copy_failed) }.take(160)))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
