package de.marcely.fytplusplus.ui.features.audio

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.canbus.SyuSoundConnection
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.ui.audio.AudioDefaults
import de.marcely.fytplusplus.ui.audio.AudioDsp
import de.marcely.fytplusplus.ui.audio.SystemEffect
import de.marcely.fytplusplus.ui.audio.DeEsserMethod
import de.marcely.fytplusplus.ui.audio.EngineWork
import de.marcely.fytplusplus.ui.audio.EngineState
import de.marcely.fytplusplus.util.AccListenerService
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DeEsserUiState(
    val isEnabled: Boolean = false,
    val method: DeEsserMethod = DeEsserMethod.SIMPLE,
    val strength: Int = 45,
    val maxCutDb: Int = 15,
    val intensity: Int = 40,
    val sharpness: Int = 25,
    val depth: Int = 5,
    val filter: Int = 25,
    /** Sibilance band edges in Hz (the range the de-esser acts on). */
    val lowHz: Int = 5000,
    val highHz: Int = 12000,
    /** The methods that need root cannot be chosen. */
    val isRootMissing: Boolean = false,
    /** How far the root effect got, and whether it is in the audio service. */
    val engine: EngineState = EngineState.Off,
    val isLoaded: Boolean = false,
    /** Set while audio is being restarted for it: the controls wait. */
    val work: EngineWork? = null,
    val onlyRemoved: Boolean = false,
    /** Why the simple compressor could not attach. */
    val message: String? = null,
    /** Live optical/SPDIF output mode from the MCU (0/1/2), null until read. See [SyuSoundConnection]. */
    val opticalMode: Int? = null
) {
    /** The shown method's settings are the default ones, so there is nothing to reset. */
    val isDefault: Boolean
        get() {
            val isRangeDefault = lowHz == AudioDefaults.DEESS_LOW_HZ && highHz == AudioDefaults.DEESS_HIGH_HZ
            return when (method) {
                DeEsserMethod.SIMPLE -> strength == AudioDefaults.DEESS_SIMPLE_STRENGTH && isRangeDefault
                DeEsserMethod.ADAPTIVE -> strength == AudioDefaults.DEESS_ADAPTIVE_STRENGTH &&
                    maxCutDb == AudioDefaults.DEESS_MAX_CUT_DB && isRangeDefault
                DeEsserMethod.DEBESS -> intensity == AudioDefaults.DEBESS_INTENSITY &&
                    sharpness == AudioDefaults.DEBESS_SHARPNESS && depth == AudioDefaults.DEBESS_DEPTH &&
                    filter == AudioDefaults.DEBESS_FILTER
            }
        }
}

class DeEsserViewModel(application: Application) : AndroidViewModel(application) {
    private val preferenceManager = PreferenceManager.getInstance(application)

    private val _uiState = MutableStateFlow(readPreferences(DeEsserUiState()))
    val uiState: StateFlow<DeEsserUiState> = _uiState.asStateFlow()

    private val sound = SyuSoundConnection(application)

    init {
        sound.connect()
        viewModelScope.launch {
            sound.opticalMode.collect { mode ->
                _uiState.update { it.copy(opticalMode = mode) }
            }
        }
        viewModelScope.launch {
            SystemEffect.state.collect { engine ->
                // The engine goes back to the simple method when it cannot run.
                _uiState.update { readPreferences(it).copy(engine = engine) }
            }
        }
        viewModelScope.launch {
            SystemEffect.isLoaded.collect { loaded -> _uiState.update { it.copy(isLoaded = loaded) } }
        }
        viewModelScope.launch {
            // Either screen can unload the effect, which changes the method here too.
            SystemEffect.work.collect { work ->
                _uiState.update { readPreferences(it).copy(work = work) }
            }
        }
        viewModelScope.launch {
            SystemEffect.onlyRemoved.collect { only -> _uiState.update { it.copy(onlyRemoved = only) } }
        }
    }

    override fun onCleared() {
        sound.disconnect()
    }

    private fun readPreferences(state: DeEsserUiState) = state.copy(
        isEnabled = preferenceManager.isDeEsserEnabled,
        method = preferenceManager.deEsserMethod,
        strength = if (preferenceManager.deEsserMethod == DeEsserMethod.ADAPTIVE) {
            preferenceManager.deEsserAdaptiveStrength
        } else {
            preferenceManager.deEsserStrength
        },
        maxCutDb = preferenceManager.deEsserMaxCutDb,
        intensity = preferenceManager.deBessIntensity,
        sharpness = preferenceManager.deBessSharpness,
        depth = preferenceManager.deBessDepth,
        filter = preferenceManager.deBessFilter,
        lowHz = preferenceManager.deEsserLowHz,
        highHz = preferenceManager.deEsserHighHz,
        message = AudioDsp.lastError
    )

    /** Re-read whether the effect is really attached (it can be dropped by an audioserver restart). */
    fun refresh() {
        SystemEffect.sync(getApplication())
        _uiState.update { it.copy(message = AudioDsp.lastError) }
        viewModelScope.launch(Dispatchers.IO) {
            val missing = SUExecutor.rootImpl.isMissing()
            _uiState.update { it.copy(isRootMissing = missing) }
        }
    }

    private val isBusy: Boolean get() = SystemEffect.work.value != null

    fun setOnlyRemoved(value: Boolean) = SystemEffect.setOnlyRemoved(getApplication(), value)

    fun setEnabled(enabled: Boolean) {
        if (isBusy) return
        preferenceManager.isDeEsserEnabled = enabled
        _uiState.update { it.copy(isEnabled = enabled) }
        AccListenerService.sync(getApplication())
        viewModelScope.launch(Dispatchers.IO) {
            AudioDsp.apply(getApplication())
            _uiState.update { it.copy(message = AudioDsp.lastError) }
        }
    }

    fun setMethod(method: DeEsserMethod) {
        if (isBusy) return
        preferenceManager.deEsserMethod = method
        _uiState.update(::readPreferences)
        SystemEffect.sync(getApplication(), byUser = true)
        // The compressor steps in or aside.
        viewModelScope.launch(Dispatchers.IO) { AudioDsp.apply(getApplication(), syncEngine = false) }
    }

    /** Takes the system effect out of the audio service. */
    fun unload() {
        if (isBusy) return
        SystemEffect.uninstall(getApplication())
    }

    fun setStrength(value: Int) = tune {
        if (deEsserMethod == DeEsserMethod.ADAPTIVE) deEsserAdaptiveStrength = value
        else deEsserStrength = value.coerceIn(0, 100)
    }

    fun setMaxCut(value: Int) = tune { deEsserMaxCutDb = value }

    fun setIntensity(value: Int) = tune { deBessIntensity = value }

    fun setSharpness(value: Int) = tune { deBessSharpness = value }

    fun setDepth(value: Int) = tune { deBessDepth = value }

    fun setFilter(value: Int) = tune { deBessFilter = value }

    /** Sets the sibilance band edges (Hz). Order and spacing are enforced here and in [AudioDsp]. */
    fun setBand(lowHz: Int, highHz: Int) = tune {
        val lo = lowHz.coerceIn(2000, 13000)
        deEsserLowHz = lo
        deEsserHighHz = highHz.coerceIn(lo + 500, 14000)
    }

    /** Puts the current method's settings back to what works well. */
    fun reset() = tune {
        when (deEsserMethod) {
            DeEsserMethod.SIMPLE -> {
                deEsserStrength = AudioDefaults.DEESS_SIMPLE_STRENGTH
                deEsserLowHz = AudioDefaults.DEESS_LOW_HZ
                deEsserHighHz = AudioDefaults.DEESS_HIGH_HZ
            }
            DeEsserMethod.ADAPTIVE -> {
                deEsserAdaptiveStrength = AudioDefaults.DEESS_ADAPTIVE_STRENGTH
                deEsserMaxCutDb = AudioDefaults.DEESS_MAX_CUT_DB
                deEsserLowHz = AudioDefaults.DEESS_LOW_HZ
                deEsserHighHz = AudioDefaults.DEESS_HIGH_HZ
            }
            DeEsserMethod.DEBESS -> {
                deBessIntensity = AudioDefaults.DEBESS_INTENSITY
                deBessSharpness = AudioDefaults.DEBESS_SHARPNESS
                deBessDepth = AudioDefaults.DEBESS_DEPTH
                deBessFilter = AudioDefaults.DEBESS_FILTER
            }
        }
    }

    /** Stores a change and applies it live. */
    private fun tune(change: PreferenceManager.() -> Unit) {
        val before = readPreferences(_uiState.value)
        preferenceManager.change()
        val after = readPreferences(_uiState.value)
        // A slider reports far more often than its value changes.
        if (after == before) return
        _uiState.value = after
        viewModelScope.launch(Dispatchers.IO) { AudioDsp.apply(getApplication()) }
    }
}
