package de.marcely.fytplusplus.ui.features.assistant

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.assistant.ButtonRoute
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.FeatureToggle

object AssistantFeature : Feature {
    override val id = "assistant_button"
    override val title = "Assistant button fix"
    override val description =
        "For when the assistant button always asks which app to use, or doesn't open your assistant properly."
    override val icon: ImageVector = Icons.Rounded.Mic
    override val category = FeatureCategory.DISPLAY_AND_BUTTONS

    // Apps, the default assistant and the button's route can change outside FYT++.
    @Composable
    override fun KeepFresh() {
        val viewModel: AssistantButtonViewModel = viewModel()
        LifecycleResumeEffect(Unit) {
            viewModel.refresh()
            onPauseOrDispose { }
        }
    }

    @Composable
    override fun state(): FeatureState {
        val viewModel: AssistantButtonViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val toggle = FeatureToggle(uiState.isEnabled, viewModel::setEnabled)
        if (!uiState.isEnabled) return FeatureState("Off", toggle = toggle)
        val selected = uiState.selected ?: return FeatureState("Choose an assistant", StatusTone.WARNING, toggle)
        return if (uiState.route == ButtonRoute.FYT) {
            FeatureState("On, ${selected.label}", StatusTone.ACTIVE, toggle)
        } else {
            FeatureState("Setup not finished", StatusTone.WARNING, toggle)
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: AssistantButtonViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        AssistantDetails(
            uiState = uiState,
            onAppSelected = viewModel::select,
            onScreenFlashHiddenChanged = viewModel::setScreenFlashHidden
        )
    }
}
