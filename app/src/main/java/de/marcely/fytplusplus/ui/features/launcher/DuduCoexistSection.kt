package de.marcely.fytplusplus.ui.features.launcher

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.LogSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.components.SwitchRow

/** Keeping DUDU as the system HOME with the chosen launcher on top; part of the launcher details. */
@Composable
internal fun DuduCoexistSection(
    uiState: DuduCoexistUiState,
    isRoot: Boolean,
    onEnabledChanged: (Boolean) -> Unit,
    onRefreshLog: () -> Unit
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
            "Overlaid launcher: " + (uiState.overlayTarget?.substringBefore('/') ?: "none chosen, pick one above")
        )
        if (!isRoot) Note("Needs root (Settings > Access).", tone = StatusTone.WARNING)
        uiState.message?.let { Note(it, tone = StatusTone.WARNING) }
    }
    HelpSection(
        title = "About DUDU coexistence",
        text = "Instead of demoting the DUDU launcher (which leaves its settings all-white and system info blank), " +
            "this keeps DUDU as the system HOME so it stays healthy, and overlays your chosen launcher on top, " +
            "bringing it back to the front whenever the HOME key lands on DUDU.\n\n" +
            "• Requires Root (sets the HOME property and launches your launcher from the background).\n" +
            "• Pick the launcher to use above first; this overlays that choice.\n" +
            "• The HOME-press redirect is checked about once a second, so DUDU's launcher may flash " +
            "briefly before your launcher returns to the front.\n" +
            "• DUDU's own Settings and system-info screens stay reachable (only its home screen is bounced).\n" +
            "• Reversible: only the HOME assignment is changed; \"Reset Default Launcher\" above restores it.\n" +
            "• Survives sleep and reboot (re-armed when the app starts)."
    )
    if (isRoot) {
        LogSection(
            log = uiState.log,
            emptyText = "No activity yet. Turn this on to keep DUDU as HOME and overlay your launcher; what the daemon does shows up here.",
            onRefresh = onRefreshLog
        )
    }
}
