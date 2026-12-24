package de.marcely.fytplusplus.ui.features.assistant

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.assistant.ButtonRoute
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.FeatureToggle
import de.marcely.fytplusplus.util.str

object AssistantFeature : Feature {
    override val id = "assistant_button"
    override val title: String get() = str(R.string.assistant_assistant_button_fix)
    override val description: String get() =
        str(R.string.assistant_when_assistant_button_always_asks)
    override val icon: ImageVector = Icons.Rounded.Mic
    override val category = FeatureCategory.STABILITY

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
        if (!uiState.isEnabled) return FeatureState(stringResource(R.string.common_off), toggle = toggle)
        val selected = uiState.selected ?: return FeatureState(stringResource(R.string.assistant_choose_assistant_2), StatusTone.WARNING, toggle)
        return if (uiState.route == ButtonRoute.FYT) {
            FeatureState(stringResource(R.string.assistant_on, selected.label), StatusTone.ACTIVE, toggle)
        } else {
            FeatureState(stringResource(R.string.assistant_setup_not_finished), StatusTone.WARNING, toggle)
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
