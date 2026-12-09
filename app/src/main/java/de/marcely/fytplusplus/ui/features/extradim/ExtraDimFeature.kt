package de.marcely.fytplusplus.ui.features.extradim

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BrightnessMedium
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.ui.components.ActionButton
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.OptionRow
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.Privilege

object ExtraDimFeature : Feature {
    override val id = "extra_dim"
    override val title = "Extra Dim fix"
    override val description =
        "For when Extra Dim says on while the screen stays bright, or off while it stays dim."
    override val icon: ImageVector = Icons.Rounded.BrightnessMedium
    override val category = FeatureCategory.DISPLAY_AND_BUTTONS
    override val requires = Privilege.SHELL

    @Composable
    override fun KeepFresh() {
        val viewModel: ExtraDimViewModel = viewModel()
        LifecycleResumeEffect(Unit) {
            viewModel.refresh()
            onPauseOrDispose { }
        }
    }

    @Composable
    override fun state(): FeatureState {
        val viewModel: ExtraDimViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        return when {
            uiState.isLoading -> FeatureState("Applying...")
            uiState.message != null -> FeatureState("Failed, see details", StatusTone.WARNING)
            uiState.mode == ExtraDimMode.OFF -> FeatureState(uiState.mode.title)
            else -> FeatureState(uiState.mode.title, StatusTone.ACTIVE)
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: ExtraDimViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()

        SettingsCard {
            Column(modifier = Modifier.selectableGroup()) {
                ExtraDimMode.entries.forEach { mode ->
                    OptionRow(
                        title = mode.title,
                        description = summary(mode),
                        isSelected = uiState.mode == mode,
                        isEnabled = isUnlocked && !uiState.isLoading,
                        onClick = { viewModel.setMode(mode) }
                    )
                }
            }
            uiState.message?.let { Note(it, tone = StatusTone.WARNING) }
            if (uiState.mode == ExtraDimMode.ADVANCED) {
                ActionButton(
                    text = "Re-apply now",
                    onClick = viewModel::resyncNow,
                    isRunning = uiState.isResyncRunning,
                    status = uiState.resyncStatus
                )
            }
        }
        HelpSection(
            "Off: Android's default. Extra Dim is kept across reboots and nothing is corrected.\n\n" +
                "Basic: Extra Dim is no longer kept on after a reboot. This only changes one system setting and runs " +
                "nothing in the background. It may not be enough: it doesn't help after ACC off/on (sleep), where the " +
                "display itself loses the dimming.\n\n" +
                "Advanced: Basic, plus: after every ACC ON or boot, FYT++ sends the current Extra Dim state to the " +
                "display again (4 s after it comes on, with a change too small to see). Also fixes a mismatch after " +
                "sleep and works with apps that switch Extra Dim by time of day."
        )
    }

    private fun summary(mode: ExtraDimMode): String = when (mode) {
        ExtraDimMode.OFF -> "Android's default, nothing is corrected."
        ExtraDimMode.BASIC -> "Extra Dim is no longer kept on after a reboot."
        ExtraDimMode.ADVANCED -> "Basic, and re-applied after every ACC ON or boot."
    }
}
