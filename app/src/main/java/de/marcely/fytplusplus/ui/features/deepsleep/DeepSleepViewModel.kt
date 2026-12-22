package de.marcely.fytplusplus.ui.features.deepsleep

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.deepsleep.SleepFacts
import de.marcely.fytplusplus.deepsleep.SleepMonitor
import de.marcely.fytplusplus.deepsleep.SleepVerdict
import de.marcely.fytplusplus.shell.SUExecutor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * @param facts null until they were read for the first time
 * @param startedMs how long ago the unit was started, [startSleptMs] of which its processor slept
 */
internal data class DeepSleepUiState(
    val facts: SleepFacts? = null,
    val startedMs: Long = 0,
    val startSleptMs: Long = 0,
    val isBusy: Boolean = false,
    val error: String? = null
) {
    val verdict: SleepVerdict? get() = facts?.let(SleepVerdict::of)
}

class DeepSleepViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(DeepSleepUiState())
    internal val uiState: StateFlow<DeepSleepUiState> = _uiState.asStateFlow()

    /**
     * Reading waits for the shell and can't be interrupted, so it happens one at a time. Whatever asks for it
     * meanwhile gets one more.
     */
    private val requests = Channel<Unit>(Channel.CONFLATED)

    init {
        viewModelScope.launch { for (request in requests) read() }
        viewModelScope.launch {
            combine(SleepMonitor.revision, SUExecutor.isAccessActive) { _, _ -> }.collect { refresh() }
        }
    }

    fun refresh() {
        requests.trySend(Unit)
    }

    private suspend fun read() {
        val facts = withContext(Dispatchers.IO) { SleepMonitor.facts(getApplication()) }
        val elapsed = SystemClock.elapsedRealtime()
        _uiState.update {
            it.copy(facts = facts, startedMs = elapsed, startSleptMs = (elapsed - SystemClock.uptimeMillis()).coerceAtLeast(0))
        }
    }

    fun setOn(isOn: Boolean) {
        if (_uiState.value.isBusy) return
        _uiState.update { it.copy(isBusy = true, error = null) }
        viewModelScope.launch {
            // The monitor announces the change, which reads everything again.
            val error = SleepMonitor.setOn(getApplication(), isOn)
            _uiState.update { it.copy(isBusy = false, error = error) }
        }
    }
}
