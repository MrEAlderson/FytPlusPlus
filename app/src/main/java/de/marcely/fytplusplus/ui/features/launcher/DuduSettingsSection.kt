package de.marcely.fytplusplus.ui.features.launcher

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import de.marcely.fytplusplus.R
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
        Text(text = stringResource(R.string.dudu_settings_dudu_settings_app), style = MaterialTheme.typography.titleSmall)
        Note(stringResource(R.string.dudu_settings_opens_dudus_settings_from_any))
        if (uiState.isInstalled) {
            ActionButton(text = stringResource(R.string.common_open), onClick = onOpen, isRunning = false)
            if (uiState.isOutdated) {
                ActionButton(
                    text = stringResource(R.string.dudu_settings_update),
                    onClick = onInstall,
                    isRunning = uiState.isBusy,
                    isEnabled = isUnlocked
                )
            }
            ActionButton(
                text = stringResource(R.string.dudu_settings_uninstall),
                onClick = onUninstall,
                isRunning = uiState.isBusy,
                isEnabled = isUnlocked
            )
        } else {
            ActionButton(
                text = stringResource(R.string.common_install),
                onClick = onInstall,
                isRunning = uiState.isBusy,
                isEnabled = isUnlocked
            )
        }
        uiState.message?.let { Notice(stringResource(R.string.common_didnt_work), it, tone = StatusTone.ERROR) }
    }
}

@Composable
internal fun DuduSettingsHelp() {
    HelpSection(
        title = stringResource(R.string.dudu_settings_about_dudu_settings_app),
        text = stringResource(R.string.dudu_settings_installs_dudu_settings_which_shows)
    )
}
