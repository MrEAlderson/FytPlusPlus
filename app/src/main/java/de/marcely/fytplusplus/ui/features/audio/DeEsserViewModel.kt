package de.marcely.fytplusplus.ui.features.audio

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.canbus.SyuSoundConnection
import de.marcely.fytplusplus.ui.audio.AudioDsp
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
    val strength: Int = 45,
    /** Sibilance band edges in Hz (the range the de-esser acts on). */
    val lowHz: Int = 5000,
    val highHz: Int = 12000,
    /** The effect actually attached to the output. */
    val isRunning: Boolean = false,
    val message: String? = null,
    /** Live optical/SPDIF output mode from the MCU (0/1/2), null until read. See [SyuSoundConnection]. */
    val opticalMode: Int? = null
)

class DeEsserViewModel(application: Application) : AndroidViewModel(application) {
    private val preferenceManager = PreferenceManager.getInstance(application)

    private val _uiState = MutableStateFlow(
        DeEsserUiState(
            isEnabled = preferenceManager.isDeEsserEnabled,
            strength = preferenceManager.deEsserStrength,
            lowHz = preferenceManager.deEsserLowHz,
            highHz = preferenceManager.deEsserHighHz,
            isRunning = AudioDsp.isRunning,
            message = AudioDsp.lastError
        )
    )
    val uiState: StateFlow<DeEsserUiState> = _uiState.asStateFlow()

    private val sound = SyuSoundConnection(application)

    init {
        sound.connect()
        viewModelScope.launch {
            sound.opticalMode.collect { mode ->
                _uiState.update { it.copy(opticalMode = mode) }
            }
        }
    }

    override fun onCleared() {
        sound.disconnect()
    }

    /** Re-read whether the effect is really attached (it can be dropped by an audioserver restart). */
    fun refresh() {
        _uiState.update { it.copy(isRunning = AudioDsp.isRunning, message = AudioDsp.lastError) }
    }

    fun setEnabled(enabled: Boolean) {
        preferenceManager.isDeEsserEnabled = enabled
        _uiState.update { it.copy(isEnabled = enabled) }
        AccListenerService.sync(getApplication())
        viewModelScope.launch(Dispatchers.IO) {
            AudioDsp.apply(getApplication())
            refresh()
        }
    }

    fun setStrength(strength: Int) {
        val v = strength.coerceIn(0, 100)
        if (v == _uiState.value.strength) return
        _uiState.update { it.copy(strength = v) }
        preferenceManager.deEsserStrength = v
        viewModelScope.launch(Dispatchers.IO) { AudioDsp.apply(getApplication()) }
    }

    /** Sets the sibilance band edges (Hz). Order and spacing are enforced here and in [AudioDsp]. */
    fun setBand(lowHz: Int, highHz: Int) {
        val lo = lowHz.coerceIn(2000, 13000)
        val hi = highHz.coerceIn(lo + 500, 14000)
        if (lo == _uiState.value.lowHz && hi == _uiState.value.highHz) return
        _uiState.update { it.copy(lowHz = lo, highHz = hi) }
        preferenceManager.deEsserLowHz = lo
        preferenceManager.deEsserHighHz = hi
        viewModelScope.launch(Dispatchers.IO) { AudioDsp.apply(getApplication()) }
    }
}
