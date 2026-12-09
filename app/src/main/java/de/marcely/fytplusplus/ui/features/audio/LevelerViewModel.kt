package de.marcely.fytplusplus.ui.features.audio

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.ui.audio.AudioDsp
import de.marcely.fytplusplus.ui.audio.LevelerAmount
import de.marcely.fytplusplus.util.AccListenerService
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LevelerUiState(
    val isEnabled: Boolean = false,
    val amount: LevelerAmount = LevelerAmount.MEDIUM,
    val isRunning: Boolean = false,
    val message: String? = null
)

class LevelerViewModel(application: Application) : AndroidViewModel(application) {
    private val preferenceManager = PreferenceManager.getInstance(application)

    private val _uiState = MutableStateFlow(
        LevelerUiState(
            isEnabled = preferenceManager.isLevelerEnabled,
            amount = LevelerAmount.of(preferenceManager.levelerStrength),
            isRunning = AudioDsp.isRunning,
            message = AudioDsp.lastError
        )
    )
    val uiState: StateFlow<LevelerUiState> = _uiState.asStateFlow()

    fun refresh() {
        _uiState.update { it.copy(isRunning = AudioDsp.isRunning, message = AudioDsp.lastError) }
    }

    fun setEnabled(enabled: Boolean) {
        preferenceManager.isLevelerEnabled = enabled
        _uiState.update { it.copy(isEnabled = enabled) }
        AccListenerService.sync(getApplication())
        viewModelScope.launch(Dispatchers.IO) {
            AudioDsp.apply(getApplication())
            refresh()
        }
    }

    fun setAmount(amount: LevelerAmount) {
        if (amount == _uiState.value.amount) return
        _uiState.update { it.copy(amount = amount) }
        preferenceManager.levelerStrength = amount.strength
        viewModelScope.launch(Dispatchers.IO) { AudioDsp.apply(getApplication()) }
    }
}
