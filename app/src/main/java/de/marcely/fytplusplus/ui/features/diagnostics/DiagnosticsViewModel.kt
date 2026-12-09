package de.marcely.fytplusplus.ui.features.diagnostics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.diagnostics.DiagnosticsDumper
import de.marcely.fytplusplus.diagnostics.DiagnosticsResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DiagnosticsUiState(
    val isRunning: Boolean = false,
    val lastResult: DiagnosticsResult? = null
)

class DiagnosticsViewModel : ViewModel() {
    private val _uiState = MutableStateFlow(DiagnosticsUiState())
    val uiState: StateFlow<DiagnosticsUiState> = _uiState.asStateFlow()

    fun export() {
        if (_uiState.value.isRunning) return
        _uiState.update { it.copy(isRunning = true) }
        viewModelScope.launch {
            val result = DiagnosticsDumper.export()
            _uiState.update { it.copy(isRunning = false, lastResult = result) }
        }
    }
}
