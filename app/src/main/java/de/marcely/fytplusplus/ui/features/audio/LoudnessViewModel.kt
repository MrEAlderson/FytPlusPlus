package de.marcely.fytplusplus.ui.features.audio

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.ui.audio.AudioDsp
import de.marcely.fytplusplus.util.AccListenerService
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

data class LoudnessUiState(
    val isEnabled: Boolean = false,
    val strength: Int = 50,
    /** From this volume (percent) on nothing is boosted. */
    val normalVolume: Int = 50,
    /** The current volume (percent), null while unknown. */
    val volume: Int? = null,
    val isRunning: Boolean = false,
    val message: String? = null
)

class LoudnessViewModel(application: Application) : AndroidViewModel(application) {
    private val preferenceManager = PreferenceManager.getInstance(application)

    private val _uiState = MutableStateFlow(
        LoudnessUiState(
            isEnabled = preferenceManager.isLoudnessEnabled,
            strength = preferenceManager.loudnessStrength,
            normalVolume = preferenceManager.loudnessNormalVolume,
            isRunning = AudioDsp.isRunning,
            message = AudioDsp.lastError
        )
    )
    val uiState: StateFlow<LoudnessUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            AudioDsp.volume.collect { volume ->
                _uiState.update { it.copy(volume = volume?.let { v -> (v * 100).roundToInt() }) }
            }
        }
    }

    fun refresh() {
        _uiState.update { it.copy(isRunning = AudioDsp.isRunning, message = AudioDsp.lastError) }
    }

    fun setEnabled(enabled: Boolean) {
        preferenceManager.isLoudnessEnabled = enabled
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
        preferenceManager.loudnessStrength = v
        viewModelScope.launch(Dispatchers.IO) { AudioDsp.apply(getApplication()) }
    }

    /** From this volume (percent) on nothing is boosted. */
    fun setNormalVolume(volume: Int) {
        preferenceManager.loudnessNormalVolume = volume
        val stored = preferenceManager.loudnessNormalVolume
        if (stored == _uiState.value.normalVolume) return
        _uiState.update { it.copy(normalVolume = stored) }
        viewModelScope.launch(Dispatchers.IO) { AudioDsp.apply(getApplication()) }
    }

    /** Makes the volume that is set right now the normal one. */
    fun useCurrentVolume() {
        setNormalVolume(_uiState.value.volume ?: return)
    }
}
