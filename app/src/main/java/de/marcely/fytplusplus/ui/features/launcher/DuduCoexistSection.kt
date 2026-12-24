package de.marcely.fytplusplus.ui.features.launcher

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.LogSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.Notice
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.components.SwitchRow
import de.marcely.fytplusplus.ui.features.RootNotice

/** Keeping DUDU as the system HOME with the chosen launcher on top; part of the launcher details. */
@Composable
internal fun DuduCoexistCard(
    uiState: DuduCoexistUiState,
    isRoot: Boolean,
    onEnabledChanged: (Boolean) -> Unit
) {
    SettingsCard {
        SwitchRow(
            title = stringResource(R.string.dudu_coexist_keep_dudu_usable_experimental),
            description = stringResource(R.string.dudu_coexist_dudu_stays_system_home_your),
            isChecked = uiState.isActive,
            onCheckedChange = onEnabledChanged,
            isEnabled = isRoot && !uiState.isLoading
        )
        if (uiState.isLoading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        Note(
            uiState.overlayTarget?.substringBefore('/')?.let { stringResource(R.string.dudu_coexist_shown_top, it) } ?: stringResource(R.string.dudu_coexist_choose_launcher_show_above_first)
        )
        if (!isRoot) RootNotice()
        uiState.message?.let { Notice(stringResource(R.string.common_didnt_work), it, tone = StatusTone.ERROR) }
    }
}

@Composable
internal fun DuduCoexistHelp() {
    HelpSection(
        title = stringResource(R.string.dudu_coexist_about_dudu_coexistence),
        text = stringResource(R.string.dudu_coexist_when_another_launcher_replaces_dudu)
    )
}

@Composable
internal fun DuduCoexistLog(log: String?, onRefresh: () -> Unit) {
    LogSection(
        log = log,
        emptyText = stringResource(R.string.dudu_coexist_no_activity_yet_turn_keep),
        onRefresh = onRefresh
    )
}
