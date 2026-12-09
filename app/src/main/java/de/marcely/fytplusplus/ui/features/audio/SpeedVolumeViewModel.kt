package de.marcely.fytplusplus.ui.features.audio

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.ui.audio.SpeedCurve
import de.marcely.fytplusplus.ui.audio.SpeedVolume
import de.marcely.fytplusplus.util.AccListenerService
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SpeedVolumeUiState(
    val isEnabled: Boolean = false,
    val curve: SpeedCurve = SpeedCurve()
)

class SpeedVolumeViewModel(application: Application) : AndroidViewModel(application) {
    private val preferenceManager = PreferenceManager.getInstance(application)

    private val _uiState = MutableStateFlow(
        SpeedVolumeUiState(preferenceManager.isSpeedVolumeEnabled, preferenceManager.speedCurve)
    )
    val uiState: StateFlow<SpeedVolumeUiState> = _uiState.asStateFlow()

    val live = SpeedVolume.state

    fun setEnabled(enabled: Boolean) {
        preferenceManager.isSpeedVolumeEnabled = enabled
        _uiState.update { it.copy(isEnabled = enabled) }
        AccListenerService.sync(getApplication())
        apply()
    }

    fun setCurve(curve: SpeedCurve) {
        preferenceManager.speedCurve = curve
        _uiState.update { it.copy(curve = preferenceManager.speedCurve) }
        apply()
    }

    private fun apply() {
        viewModelScope.launch(Dispatchers.IO) { SpeedVolume.apply(getApplication()) }
    }
}
