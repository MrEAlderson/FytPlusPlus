package de.marcely.fytplusplus.ui.features.diagnostics

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.diagnostics.CallDiagnosticsDumper
import de.marcely.fytplusplus.diagnostics.CallSample
import de.marcely.fytplusplus.diagnostics.DiagnosticsResult
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

data class CallDiagnosticsUiState(
    val durationSeconds: Int = 60,
    val isRecording: Boolean = false,
    /** True from the stop request until the file is finished. */
    val isFinishing: Boolean = false,
    val elapsedSeconds: Int = 0,
    val marks: Int = 0,
    val samples: List<CallSample> = emptyList(),
    val lastResult: DiagnosticsResult? = null
)

class CallDiagnosticsViewModel : ViewModel() {
    private val _uiState = MutableStateFlow(CallDiagnosticsUiState())
    val uiState: StateFlow<CallDiagnosticsUiState> = _uiState.asStateFlow()

    private var job: Job? = null
    private val markRequested = AtomicBoolean(false)

    fun setDuration(seconds: Int) {
        if (_uiState.value.isRecording || _uiState.value.isFinishing) return
        _uiState.update { it.copy(durationSeconds = seconds) }
    }

    fun start() {
        if (_uiState.value.isRecording || _uiState.value.isFinishing) return
        val duration = _uiState.value.durationSeconds
        _uiState.update {
            it.copy(isRecording = true, elapsedSeconds = 0, marks = 0, samples = emptyList(), lastResult = null)
        }
        markRequested.set(false)
        job = viewModelScope.launch {
            val path = CallDiagnosticsDumper.newPath()
            val since = CallDiagnosticsDumper.begin(path)
            if (since == null) {
                _uiState.update {
                    it.copy(
                        isRecording = false,
                        lastResult = DiagnosticsResult(
                            success = false,
                            error = str(R.string.call_diagnostics_nothing_could_be_written_shell)
                        )
                    )
                }
                return@launch
            }
            val samples = mutableListOf<CallSample>()
            try {
                val startedAt = SystemClock.elapsedRealtime()
                var nextSampleAt = 0
                while (true) {
                    val elapsed = ((SystemClock.elapsedRealtime() - startedAt) / 1000).toInt()
                    if (elapsed > duration) break
                    val isMark = markRequested.getAndSet(false)
                    if (isMark || elapsed >= nextSampleAt) {
                        val sample = CallDiagnosticsDumper.sample(path, elapsed, isMark)
                        samples += sample
                        nextSampleAt = elapsed + SAMPLE_INTERVAL_SECONDS
                        _uiState.update {
                            it.copy(
                                elapsedSeconds = elapsed,
                                samples = samples.toList(),
                                marks = samples.count { s -> s.isMarked }
                            )
                        }
                        if (isMark) CallDiagnosticsDumper.snapshot(path, "mark at t+${elapsed}s", everything = false)
                    } else {
                        _uiState.update { it.copy(elapsedSeconds = elapsed) }
                    }
                    delay(500)
                }
            } finally {
                // Also when stopped early or when the screen is left: the file is useful as far as it got.
                withContext(NonCancellable) {
                    _uiState.update { it.copy(isRecording = false, isFinishing = true) }
                    val result = CallDiagnosticsDumper.finish(path, since, samples)
                    _uiState.update { it.copy(isFinishing = false, lastResult = result) }
                }
            }
        }
    }

    /** Keeps the sample that follows and adds a full look at the mixer, for when it sounds wrong. */
    fun mark() {
        if (_uiState.value.isRecording) markRequested.set(true)
    }

    fun stop() {
        job?.cancel()
    }

    private companion object {
        const val SAMPLE_INTERVAL_SECONDS = 3
    }
}
