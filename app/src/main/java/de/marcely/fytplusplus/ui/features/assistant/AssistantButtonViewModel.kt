package de.marcely.fytplusplus.ui.features.assistant

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.assistant.AssistantApp
import de.marcely.fytplusplus.assistant.AssistantButton
import de.marcely.fytplusplus.assistant.ButtonRoute
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AssistantButtonUiState(
    val isEnabled: Boolean = false,
    /** Null until picked, or if the picked app was uninstalled. */
    val selected: AssistantApp? = null,
    val installed: List<AssistantApp> = emptyList(),
    val route: ButtonRoute = ButtonRoute.SELECTOR,
    /** The selected app could show an overlay, but isn't Android's digital assistant. */
    val needsSystemAssistant: Boolean = false,
    val isScreenFlashHidden: Boolean = true
)

class AssistantButtonViewModel(application: Application) : AndroidViewModel(application) {
    private val preferenceManager = PreferenceManager.getInstance(application)

    private val _uiState = MutableStateFlow(
        AssistantButtonUiState(
            isEnabled = preferenceManager.isAssistantButtonFixEnabled,
            isScreenFlashHidden = preferenceManager.isAssistantScreenFlashHidden
        )
    )
    val uiState: StateFlow<AssistantButtonUiState> = _uiState.asStateFlow()

    init {
        // Access can arrive later than the tab; the button can only be claimed with it.
        viewModelScope.launch {
            SUExecutor.isAccessActive.collect { active -> if (active) refresh() }
        }
    }

    /** Apps, the default assistant and the button's route can all change outside FYT++. Also re-claims the button. */
    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) { readState() }
    }

    fun setEnabled(enabled: Boolean) {
        preferenceManager.isAssistantButtonFixEnabled = enabled
        _uiState.update { it.copy(isEnabled = enabled) }
        viewModelScope.launch(Dispatchers.IO) { apply() }
    }

    fun setScreenFlashHidden(hidden: Boolean) {
        preferenceManager.isAssistantScreenFlashHidden = hidden
        _uiState.update { it.copy(isScreenFlashHidden = hidden) }
        viewModelScope.launch(Dispatchers.IO) { apply() }
    }

    fun select(app: AssistantApp) {
        preferenceManager.assistantPackage = app.packageName
        _uiState.update { it.copy(selected = app) }
        viewModelScope.launch(Dispatchers.IO) { apply() }
    }

    private fun apply() {
        val context = getApplication<Application>()
        val packageName = preferenceManager.assistantPackage
        // Only an overlay needs the system setting; other apps are started directly.
        if (preferenceManager.isAssistantButtonFixEnabled && packageName != null &&
            AssistantButton.hasOverlay(context, packageName) &&
            !AssistantButton.isSystemAssistant(context, packageName)
        ) {
            AssistantButton.setSystemAssistant(packageName)
        }
        readState()
    }

    private fun readState() {
        val context = getApplication<Application>()
        AssistantButton.claimButton(context)
        val installed = AssistantButton.installedAssistants(context)
        val selected = installed.firstOrNull { it.packageName == preferenceManager.assistantPackage }
        _uiState.update {
            it.copy(
                installed = installed,
                selected = selected,
                route = AssistantButton.currentRoute(context),
                needsSystemAssistant = selected != null && selected.hasOverlay &&
                    !AssistantButton.isSystemAssistant(context, selected.packageName)
            )
        }
    }
}
