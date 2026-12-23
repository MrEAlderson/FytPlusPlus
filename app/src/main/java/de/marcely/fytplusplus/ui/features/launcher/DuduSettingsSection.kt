package de.marcely.fytplusplus.ui.features.launcher

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import de.marcely.fytplusplus.ui.components.ActionButton
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.Notice
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone

/** Installing the app that opens DUDU's settings from any launcher; part of the launcher details. */
@Composable
internal fun DuduSettingsCard(
    uiState: DuduSettingsUiState,
    isUnlocked: Boolean,
    onInstall: () -> Unit,
    onUninstall: () -> Unit,
    onOpen: () -> Unit
) {
    SettingsCard {
        Text(text = "DUDU settings app", style = MaterialTheme.typography.titleSmall)
        Note("Opens DUDU's settings from any launcher.")
        if (uiState.isInstalled) {
            ActionButton(text = "Open", onClick = onOpen, isRunning = false)
            if (uiState.isOutdated) {
                ActionButton(
                    text = "Update",
                    onClick = onInstall,
                    isRunning = uiState.isBusy,
                    isEnabled = isUnlocked
                )
            }
            ActionButton(
                text = "Uninstall",
                onClick = onUninstall,
                isRunning = uiState.isBusy,
                isEnabled = isUnlocked
            )
        } else {
            ActionButton(
                text = "Install",
                onClick = onInstall,
                isRunning = uiState.isBusy,
                isEnabled = isUnlocked
            )
        }
        uiState.message?.let { Notice("That didn't work", it, tone = StatusTone.ERROR) }
    }
}

@Composable
internal fun DuduSettingsHelp() {
    HelpSection(
        title = "About the DUDU settings app",
        text = "Installs \"DUDU Settings\", which shows up among your apps and can be put on your launcher's " +
            "home screen. It opens DUDU's settings directly (FYT's on a unit without DUDU).\n\n" +
            "If DUDU's settings look all white or lack the system info, turn on \"Keep DUDU usable\" above."
    )
}
