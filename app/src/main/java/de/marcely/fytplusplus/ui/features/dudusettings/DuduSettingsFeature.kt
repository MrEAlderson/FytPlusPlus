package de.marcely.fytplusplus.ui.features.dudusettings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SettingsApplications
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.ui.components.ActionButton
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.Privilege

object DuduSettingsFeature : Feature {
    override val id = "dudu_settings"
    override val title = "DUDU settings app"
    override val description =
        "An app of its own that opens DUDU's settings, for when another launcher is used."
    override val icon: ImageVector = Icons.Rounded.SettingsApplications
    override val category = FeatureCategory.SCREEN
    override val requires = Privilege.SHELL

    @Composable
    override fun KeepFresh() {
        val viewModel: DuduSettingsViewModel = viewModel()
        LifecycleResumeEffect(Unit) {
            viewModel.refresh()
            onPauseOrDispose { }
        }
    }

    @Composable
    override fun state(): FeatureState {
        val viewModel: DuduSettingsViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        return when {
            uiState.isBusy -> FeatureState("Working...")
            uiState.message != null -> FeatureState("Failed, see details", StatusTone.WARNING)
            uiState.isInstalled -> FeatureState("Installed", StatusTone.ACTIVE)
            else -> FeatureState("Not installed")
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: DuduSettingsViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()

        SettingsCard {
            if (uiState.isInstalled) {
                ActionButton(text = "Open", onClick = viewModel::open, isRunning = false)
                if (uiState.isOutdated) {
                    ActionButton(
                        text = "Update",
                        onClick = viewModel::install,
                        isRunning = uiState.isBusy,
                        isEnabled = isUnlocked
                    )
                }
                ActionButton(
                    text = "Uninstall",
                    onClick = viewModel::uninstall,
                    isRunning = uiState.isBusy,
                    isEnabled = isUnlocked
                )
            } else {
                ActionButton(
                    text = "Install",
                    onClick = viewModel::install,
                    isRunning = uiState.isBusy,
                    isEnabled = isUnlocked
                )
            }
            uiState.message?.let { Note(it, tone = StatusTone.WARNING) }
        }
        HelpSection(
            "Installs \"DUDU Settings\", which shows up among your apps and can be put on your launcher's " +
                "home screen. It opens DUDU's settings directly (FYT's on a unit without DUDU).\n\n" +
                "If DUDU's settings look all white or lack the system info, turn on \"Keep DUDU usable\" " +
                "under Default launcher."
        )
    }
}
