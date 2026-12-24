package de.marcely.fytplusplus.ui.features.mic

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.SystemProperties
import de.marcely.fytplusplus.mic.MicApp
import de.marcely.fytplusplus.mic.MicAppResolver
import de.marcely.fytplusplus.mic.MicInput
import de.marcely.fytplusplus.mic.MicKind
import de.marcely.fytplusplus.mic.MicMonitor
import de.marcely.fytplusplus.mic.MicRecorder
import de.marcely.fytplusplus.mic.MicTestResult
import de.marcely.fytplusplus.mic.MicTester
import de.marcely.fytplusplus.mic.SyuMicConnection
import de.marcely.fytplusplus.shell.AccessMode
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

data class MicUiState(
    /** The head unit's mic switch can be reached (the MCU service answered). */
    val isSwitchReachable: Boolean = false,
    /** True = external (back) mic, false = internal (front), null = the head unit hasn't said. */
    val isBackMic: Boolean? = null,
    val switchNote: String? = null,
    val inputs: List<MicInput> = emptyList(),
    /** Everyone recording right now, apps identified where possible. */
    val recorders: List<MicRecorder> = emptyList(),
    /** Whether apps can be named (needs shell access). */
    val canNameApps: Boolean = false,

    val usbEnabled: Boolean? = null,
    val isUsbBusy: Boolean = false,
    val usbMessage: String? = null,
    val hasRoot: Boolean = false,

    /** The input the test uses; null = what the system gives apps by default. */
    val testInputId: Int? = null,
    val isTesting: Boolean = false,
    /** The recorded mic that is being played back, as an index into the result. */
    val playingMic: Int? = null,
    /** The last attempt to play a recording back failed. */
    val hasPlaybackFailed: Boolean = false,
    /** How loud each mic is right now, 0..1. Only while testing. */
    val levels: List<Float> = emptyList(),
    val testResult: MicTestResult? = null,
    /** A test found two different mics in one recording of the built-in input. */
    val recordsBothMics: Boolean = false
) {
    val isUsbPresent: Boolean get() = inputs.any { it.kind == MicKind.USB }
}

class MicViewModel(application: Application) : AndroidViewModel(application) {
    private val monitor = MicMonitor(application)
    private val micSwitch = SyuMicConnection(application)

    private val _uiState = MutableStateFlow(MicUiState())
    val uiState: StateFlow<MicUiState> = _uiState.asStateFlow()

    private var testJob: Job? = null
    private var resolveJob: Job? = null
    private var switchCheckJob: Job? = null
    private var rawRecorders: List<MicRecorder> = emptyList()
    private val resolvedApps = ConcurrentHashMap<Int, MicApp>()

    init {
        viewModelScope.launch {
            monitor.inputs.collect { list ->
                _uiState.update { state ->
                    // The input chosen for the test may have been unplugged.
                    state.copy(
                        inputs = list,
                        testInputId = state.testInputId?.takeIf { id -> list.any { it.device.id == id } }
                    )
                }
            }
        }
        viewModelScope.launch {
            monitor.recorders.collect { list ->
                rawRecorders = list
                publishRecorders()
                resolveApps(list)
            }
        }
        viewModelScope.launch { micSwitch.isBackMic.collect { back -> _uiState.update { it.copy(isBackMic = back) } } }
        viewModelScope.launch {
            micSwitch.isConnected.collect { ok -> _uiState.update { it.copy(isSwitchReachable = ok) } }
        }
        viewModelScope.launch {
            SUExecutor.isAccessActive.collect { active ->
                _uiState.update { it.copy(canNameApps = active) }
                refreshUsb()
                resolveApps(rawRecorders)
            }
        }
        viewModelScope.launch {
            SUExecutor.activeMode.collect { mode -> _uiState.update { it.copy(hasRoot = mode == AccessMode.ROOT) } }
        }
    }

    /** Starts following the mic while the screen is visible. */
    fun start() {
        micSwitch.connect()
        monitor.start()
        refreshUsb()
    }

    fun stop() {
        // A test that nobody sees any more must not keep the mic, or go on playing.
        testJob?.cancel()
        _uiState.update { it.copy(isTesting = false, playingMic = null, levels = emptyList()) }
        monitor.stop()
        micSwitch.disconnect()
    }

    override fun onCleared() = stop()

    // ------------------------------------------------------------------ internal / external

    fun selectBackMic(back: Boolean) {
        if (_uiState.value.isBackMic == back) return
        _uiState.update { it.copy(switchNote = null) }
        if (!micSwitch.setBackMic(back)) {
            _uiState.update { it.copy(switchNote = str(R.string.mic_head_unit_cant_be_reached)) }
            return
        }
        // ms answers with the new state; if it never does, tell the user the unit ignored it.
        switchCheckJob?.cancel()
        switchCheckJob = viewModelScope.launch {
            delay(2000)
            if (_uiState.value.isBackMic != back) {
                _uiState.update {
                    it.copy(switchNote = str(R.string.mic_head_unit_didnt_confirm_change))
                }
            }
        }
    }

    // ------------------------------------------------------------------ USB

    fun refreshUsb() {
        viewModelScope.launch(Dispatchers.IO) {
            val value = readUsbProperty()
            _uiState.update { it.copy(usbEnabled = value) }
        }
    }

    private fun readUsbProperty(): Boolean? {
        val direct = SystemProperties.get(PROP_USB_AUDIO)
        if (!direct.isNullOrEmpty()) return direct == "true" || direct == "1"
        if (!SUExecutor.isAccessActive.value) return null
        val result = SUExecutor.execute("getprop $PROP_USB_AUDIO")
        if (!result.isSuccess) return null
        val text = result.stdout.trim()
        // Unset behaves as off on the firmware that has it (and nothing happens on firmware without it).
        return text == "true" || text == "1"
    }

    fun setUsbEnabled(enabled: Boolean) {
        if (_uiState.value.isUsbBusy) return
        _uiState.update { it.copy(isUsbBusy = true, usbMessage = null) }
        viewModelScope.launch(Dispatchers.IO) {
            val write = SUExecutor.execute("setprop $PROP_USB_AUDIO ${if (enabled) "true" else "false"}", asRootUser = true)
            val readBack = if (write.isSuccess) readUsbProperty() else null
            _uiState.update {
                it.copy(
                    isUsbBusy = false,
                    usbEnabled = readBack ?: it.usbEnabled,
                    usbMessage = when {
                        !write.isSuccess -> str(R.string.common_couldnt_change, write.stderr.ifBlank { str(R.string.common_exit_code, write.exitCode) })
                        readBack != enabled -> str(R.string.common_unit_didnt_keep_change)
                        enabled -> str(R.string.mic_unplug_replug_usb_mic_if)
                        else -> str(R.string.mic_off_usb_mics_are_ignored)
                    }
                )
            }
        }
    }

    // ------------------------------------------------------------------ who is recording

    private fun publishRecorders() {
        val withApps = rawRecorders.map { it.copy(app = resolvedApps[it.sessionId]) }
        _uiState.update { it.copy(recorders = withApps) }
    }

    private fun resolveApps(list: List<MicRecorder>) {
        if (list.isEmpty()) {
            resolvedApps.clear()
            return
        }
        resolveJob?.cancel()
        resolveJob = viewModelScope.launch(Dispatchers.IO) {
            val clients = MicAppResolver.readClients() ?: return@launch
            for (recorder in list) {
                val client = clients[recorder.sessionId] ?: continue
                MicAppResolver.appFor(getApplication(), client)?.let { resolvedApps[recorder.sessionId] = it }
            }
            publishRecorders()
        }
    }

    // ------------------------------------------------------------------ testing

    fun selectTestInput(id: Int?) {
        if (_uiState.value.isTesting) return
        _uiState.update { it.copy(testInputId = id, testResult = null) }
    }

    /** The caller makes sure the RECORD_AUDIO permission is granted. */
    fun runTest() {
        if (_uiState.value.isTesting) return
        val state = _uiState.value
        val input = state.inputs.firstOrNull { it.device.id == state.testInputId }
        _uiState.update {
            it.copy(isTesting = true, playingMic = null, hasPlaybackFailed = false, testResult = null, levels = emptyList())
        }
        testJob?.cancel()
        testJob = viewModelScope.launch {
            val result = MicTester.record(input?.device) { levels -> _uiState.update { it.copy(levels = levels) } }
            val isBuiltIn = result.routedTo?.let { MicKind.of(it.type) } == MicKind.BUILT_IN
            _uiState.update {
                it.copy(
                    isTesting = false,
                    levels = emptyList(),
                    testResult = result,
                    recordsBothMics = it.recordsBothMics || (isBuiltIn && result.mics.size > 1)
                )
            }
        }
    }

    /** Plays what the mic at [index] of the last test recorded, or stops if it is playing already. */
    fun togglePlayback(index: Int) {
        val state = _uiState.value
        if (state.isTesting) return
        testJob?.cancel()
        _uiState.update { it.copy(playingMic = null, hasPlaybackFailed = false) }
        if (state.playingMic == index) return
        val pcm = state.testResult?.mics?.getOrNull(index)?.pcm?.takeIf { it.isNotEmpty() } ?: return
        _uiState.update { it.copy(playingMic = index) }
        testJob = viewModelScope.launch {
            val isPlayed = MicTester.play(pcm)
            // Not reached when stopped: whoever cancelled this has set the state already.
            _uiState.update { it.copy(playingMic = null, hasPlaybackFailed = !isPlayed) }
        }
    }

    companion object {
        /** When off, FYT firmware doesn't register USB sound cards at all (patched services.jar). */
        const val PROP_USB_AUDIO = "persist.lsec.usb_audio"
    }
}
