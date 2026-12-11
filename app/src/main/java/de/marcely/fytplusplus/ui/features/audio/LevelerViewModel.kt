package de.marcely.fytplusplus.ui.features.audio

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.ui.audio.AudioDefaults
import de.marcely.fytplusplus.ui.audio.AudioDsp
import de.marcely.fytplusplus.ui.audio.EngineState
import de.marcely.fytplusplus.ui.audio.EngineWork
import de.marcely.fytplusplus.ui.audio.LevelerAmount
import de.marcely.fytplusplus.ui.audio.LevelerMethod
import de.marcely.fytplusplus.ui.audio.SystemEffect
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
    val method: LevelerMethod = LevelerMethod.SIMPLE,
    /** The setting of the simple method. */
    val amount: LevelerAmount = LevelerAmount.MEDIUM,
    // The settings of the look-ahead method.
    val evening: Int = 60,
    val targetDb: Int = 14,
    val maxBoostDb: Int = 8,
    val reactionSec: Int = 3,
    /** The methods that need root cannot be chosen. */
    val isRootMissing: Boolean = false,
    /** How far the system effect got, and whether it is in the audio service. */
    val engine: EngineState = EngineState.Off,
    val isLoaded: Boolean = false,
    /** Set while audio is being restarted for it: the controls wait. */
    val work: EngineWork? = null,
    /** Why the simple method could not attach. */
    val message: String? = null
) {
    /** The shown method's settings are the default ones, so there is nothing to reset. */
    val isDefault: Boolean
        get() = when (method) {
            LevelerMethod.SIMPLE -> amount == AudioDefaults.LEVELER_AMOUNT
            LevelerMethod.LOOK_AHEAD -> evening == AudioDefaults.LEVELER_EVENING &&
                targetDb == AudioDefaults.LEVELER_TARGET_DB && maxBoostDb == AudioDefaults.LEVELER_MAX_BOOST_DB &&
                reactionSec == AudioDefaults.LEVELER_REACTION_SEC
        }
}

class LevelerViewModel(application: Application) : AndroidViewModel(application) {
    private val preferenceManager = PreferenceManager.getInstance(application)

    private val _uiState = MutableStateFlow(readPreferences(LevelerUiState()))
    val uiState: StateFlow<LevelerUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            // The engine goes back to the simple method when it cannot run.
            SystemEffect.state.collect { engine ->
                _uiState.update { it.copy(engine = engine, method = preferenceManager.levelerMethod) }
            }
        }
        viewModelScope.launch {
            SystemEffect.isLoaded.collect { loaded -> _uiState.update { it.copy(isLoaded = loaded) } }
        }
        viewModelScope.launch {
            // Either screen can unload the effect, which changes the method here too.
            SystemEffect.work.collect { work ->
                _uiState.update { it.copy(work = work, method = preferenceManager.levelerMethod) }
            }
        }
    }

    private fun readPreferences(state: LevelerUiState) = state.copy(
        isEnabled = preferenceManager.isLevelerEnabled,
        method = preferenceManager.levelerMethod,
        amount = LevelerAmount.of(preferenceManager.levelerStrength),
        evening = preferenceManager.levelerEvening,
        targetDb = preferenceManager.levelerTargetDb,
        maxBoostDb = preferenceManager.levelerMaxBoostDb,
        reactionSec = preferenceManager.levelerReactionSec,
        message = AudioDsp.lastError
    )

    fun refresh() {
        SystemEffect.sync(getApplication())
        _uiState.update { it.copy(message = AudioDsp.lastError) }
        viewModelScope.launch(Dispatchers.IO) {
            val missing = SUExecutor.rootImpl.isMissing()
            _uiState.update { it.copy(isRootMissing = missing) }
        }
    }

    private val isBusy: Boolean get() = SystemEffect.work.value != null

    fun setEnabled(enabled: Boolean) {
        if (isBusy) return
        preferenceManager.isLevelerEnabled = enabled
        _uiState.update { it.copy(isEnabled = enabled) }
        AccListenerService.sync(getApplication())
        apply()
    }

    fun setMethod(method: LevelerMethod) {
        if (isBusy) return
        preferenceManager.levelerMethod = method
        _uiState.update { it.copy(method = method) }
        SystemEffect.sync(getApplication(), byUser = true)
        // The limiter stage steps in or aside.
        viewModelScope.launch(Dispatchers.IO) { AudioDsp.apply(getApplication(), syncEngine = false) }
    }

    /** Takes the system effect out of the audio service. */
    fun unload() {
        if (isBusy) return
        SystemEffect.uninstall(getApplication())
    }

    fun setAmount(amount: LevelerAmount) = tune { levelerStrength = amount.strength }

    fun setEvening(value: Int) = tune { levelerEvening = value }

    /** @param value dB below full scale, as a negative number */
    fun setTarget(value: Int) = tune { levelerTargetDb = -value }

    fun setMaxBoost(value: Int) = tune { levelerMaxBoostDb = value }

    fun setReaction(value: Int) = tune { levelerReactionSec = value }

    /** Puts the current method's settings back to what works well. */
    fun reset() = tune {
        when (levelerMethod) {
            LevelerMethod.SIMPLE -> levelerStrength = AudioDefaults.LEVELER_AMOUNT.strength
            LevelerMethod.LOOK_AHEAD -> {
                levelerEvening = AudioDefaults.LEVELER_EVENING
                levelerTargetDb = AudioDefaults.LEVELER_TARGET_DB
                levelerMaxBoostDb = AudioDefaults.LEVELER_MAX_BOOST_DB
                levelerReactionSec = AudioDefaults.LEVELER_REACTION_SEC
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
        apply()
    }

    private fun apply() {
        viewModelScope.launch(Dispatchers.IO) {
            AudioDsp.apply(getApplication())
            _uiState.update { it.copy(message = AudioDsp.lastError) }
        }
    }
}
