package de.marcely.fytplusplus.ui.features.launcher

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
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
            title = "Keep DUDU usable (experimental)",
            description = "DUDU stays the system home, your launcher is shown on top of it.",
            isChecked = uiState.isActive,
            onCheckedChange = onEnabledChanged,
            isEnabled = isRoot && !uiState.isLoading
        )
        if (uiState.isLoading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        Note(
            uiState.overlayTarget?.substringBefore('/')?.let { "Shown on top: $it" } ?: "Choose the launcher to show above first."
        )
        if (!isRoot) RootNotice()
        uiState.message?.let { Notice("That didn't work", it, tone = StatusTone.ERROR) }
    }
}

@Composable
internal fun DuduCoexistHelp() {
    HelpSection(
        title = "About DUDU coexistence",
        text = "When another launcher replaces DUDU, DUDU's settings turn white and its system info stays blank. " +
            "This keeps DUDU as the system home, so that keeps working, and shows your launcher on top.\n\n" +
            "• Choose your launcher above first.\n" +
            "• DUDU may flash briefly when you press HOME, before your launcher is back.\n" +
            "• DUDU's own settings and system info stay reachable.\n" +
            "• Needs root. Survives sleep and reboot.\n" +
            "• \"Reset default launcher\" above undoes it."
    )
}

@Composable
internal fun DuduCoexistLog(log: String?, onRefresh: () -> Unit) {
    LogSection(
        log = log,
        emptyText = "No activity yet. Turn on \"Keep DUDU usable\" to keep DUDU as HOME and overlay your launcher; what the daemon does shows up here.",
        onRefresh = onRefresh
    )
}
