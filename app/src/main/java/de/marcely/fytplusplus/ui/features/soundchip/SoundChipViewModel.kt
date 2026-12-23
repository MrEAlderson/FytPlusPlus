package de.marcely.fytplusplus.ui.features.soundchip

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.events.AppEvent
import de.marcely.fytplusplus.events.EventCategory
import de.marcely.fytplusplus.events.EventLog
import de.marcely.fytplusplus.shell.AccessMode
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.soundchip.SoundChip
import de.marcely.fytplusplus.soundchip.SoundChipMonitor
import de.marcely.fytplusplus.soundchip.SoundChipState
import de.marcely.fytplusplus.util.AccListenerService
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SoundChipViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = PreferenceManager.getInstance(application)

    private val _isEnabled = MutableStateFlow(prefs.isSoundChipMonitorEnabled)
    val isEnabled: StateFlow<Boolean> = _isEnabled.asStateFlow()

    val chip: StateFlow<SoundChipState> = SoundChipMonitor.state

    private val _isAbsent = MutableStateFlow(false)

    /** The unit has another chip. [chip] only tells while the page is open or the feature is on. */
    val isAbsent: StateFlow<Boolean> = combine(chip, _isAbsent) { chip, isAbsent ->
        chip.phase == SoundChipState.Phase.UNSUPPORTED || chip.phase == SoundChipState.Phase.CHECKING && isAbsent
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    init {
        viewModelScope.launch(Dispatchers.IO) {
            SUExecutor.activeMode.combine(SUExecutor.isAccessActive) { mode, isActive ->
                isActive && mode == AccessMode.ROOT
            }.first { it }
            if (SoundChip(application).isPresent()) return@launch
            // No is also the answer if root was lost meanwhile.
            SUExecutor.refreshActiveStatus()
            _isAbsent.value = SUExecutor.isAccessActive.value
        }
    }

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
