package de.marcely.fytplusplus.ui.features.soundchip

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.events.AppEvent
import de.marcely.fytplusplus.events.EventCategory
import de.marcely.fytplusplus.events.EventLog
import de.marcely.fytplusplus.soundchip.SoundChipMonitor
import de.marcely.fytplusplus.soundchip.SoundChipState
import de.marcely.fytplusplus.util.AccListenerService
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

class SoundChipViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = PreferenceManager.getInstance(application)

    private val _isEnabled = MutableStateFlow(prefs.isSoundChipMonitorEnabled)
    val isEnabled: StateFlow<Boolean> = _isEnabled.asStateFlow()

    val chip: StateFlow<SoundChipState> = SoundChipMonitor.state

    /** What happened to the chip, newest first. */
    val history: StateFlow<List<AppEvent>> = EventLog.events
        .map { events -> events.filter { it.category == EventCategory.SOUND }.take(MAX_HISTORY) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setEnabled(enabled: Boolean) {
        prefs.isSoundChipMonitorEnabled = enabled
        _isEnabled.value = enabled
        SoundChipMonitor.apply(getApplication())
        AccListenerService.sync(getApplication())
    }

    fun setPageOpen(isOpen: Boolean) = SoundChipMonitor.setPageOpen(getApplication(), isOpen)

    private companion object {
        const val MAX_HISTORY = 5
    }
}
