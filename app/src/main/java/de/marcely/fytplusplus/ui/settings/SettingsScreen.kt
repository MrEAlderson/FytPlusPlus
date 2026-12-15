package de.marcely.fytplusplus.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.ui.access.AccessContent
import de.marcely.fytplusplus.ui.access.AccessViewModel
import de.marcely.fytplusplus.ui.access.CommandVerificationCard
import de.marcely.fytplusplus.ui.canbus.CanbusLoggerCard
import de.marcely.fytplusplus.ui.components.DetailHeader
import de.marcely.fytplusplus.ui.components.ListDetailLayout
import de.marcely.fytplusplus.ui.components.OptionRow
import de.marcely.fytplusplus.ui.components.SettingRow
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.features.DEVELOPER_FEATURES
import de.marcely.fytplusplus.ui.theme.AppThemeMode
import de.marcely.fytplusplus.ui.update.UpdateCard
import de.marcely.fytplusplus.update.UpdateViewModel

/** The pages of the Settings screen, in display order. */
enum class SettingsSection(val title: String, val description: String, val icon: ImageVector) {
    ACCESS("Access", "How FYT++ runs shell commands on the head unit.", Icons.Rounded.Security),
    APPEARANCE("Appearance", "The look of this app.", Icons.Rounded.Palette),
    UPDATES("Updates", "Newer versions of FYT++.", Icons.Rounded.SystemUpdate),
    DEVELOPER("Developer", "Tools for finding out what the unit does.", Icons.Rounded.Code)
}

/**
 * Access, appearance, updates and developer tools.
 *
 * @param selectedId name of the open [SettingsSection]; hoisted so that other screens can lead here
 */
@Composable
fun SettingsScreen(
    selectedId: String?,
    onSelectedIdChange: (String?) -> Unit,
    modifier: Modifier = Modifier,
    accessViewModel: AccessViewModel = viewModel()
) {
    val accessState by accessViewModel.uiState.collectAsStateWithLifecycle()
    val settingsViewModel: SettingsViewModel = viewModel()
    val themeMode by settingsViewModel.themeMode.collectAsStateWithLifecycle()
    // Activity-scoped: the same instance that shows the update dialog.
    val updateViewModel: UpdateViewModel = viewModel()
    val updateState by updateViewModel.uiState.collectAsStateWithLifecycle()

    ListDetailLayout(
        title = "Settings",
        items = SettingsSection.entries,
        idOf = SettingsSection::name,
        selectedId = selectedId,
        onSelectedIdChange = onSelectedIdChange,
        modifier = modifier,
        list = { highlightedId ->
            SettingsSection.entries.forEach { section ->
                val status = when (section) {
                    SettingsSection.ACCESS ->
                        accessState.activeMode?.takeIf { accessState.isAccessActive }?.name ?: "Not set up"
                    SettingsSection.APPEARANCE -> themeMode.displayName
                    SettingsSection.UPDATES -> updateState.release?.let { "Version ${it.version} available" }
                        ?: "Installed version: ${updateState.currentVersion}"
                    SettingsSection.DEVELOPER -> "Command test, logger, diagnostics, canbox extras"
                }
                val tone = when {
                    section == SettingsSection.ACCESS && !accessState.isAccessActive -> StatusTone.WARNING
                    section == SettingsSection.UPDATES && updateState.release != null -> StatusTone.ACTIVE
                    else -> StatusTone.NEUTRAL
                }
                SettingRow(
                    icon = section.icon,
                    title = section.title,
                    status = status,
                    statusTone = tone,
                    isSelected = section.name == highlightedId,
                    onClick = { onSelectedIdChange(section.name) }
                ) {
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null)
                }
            }
        }
    ) { section ->
        DetailHeader(icon = section.icon, title = section.title, description = section.description)
        when (section) {
            SettingsSection.ACCESS -> AccessContent(
                uiState = accessState,
                onSelectMode = accessViewModel::selectAccessMode,
                onUpdateAdbHost = accessViewModel::updateAdbHost,
                onUpdateAdbPort = accessViewModel::updateAdbPort,
                onConnectAdb = accessViewModel::connectAdb,
                onRequestShizuku = accessViewModel::requestShizukuPermission,
                onTestRoot = accessViewModel::testRootPermission,
                onRefreshStatuses = accessViewModel::refreshStatuses
            )
            SettingsSection.APPEARANCE -> ThemeOptions(themeMode, settingsViewModel::setThemeMode)
            SettingsSection.UPDATES -> UpdateCard(
                uiState = updateState,
                onCheckOnOpenChanged = updateViewModel::setCheckOnOpenEnabled,
                onCheckNow = updateViewModel::checkNow,
                onShowUpdate = updateViewModel::showDialog
            )
            SettingsSection.DEVELOPER -> {
                val activeMode = accessState.activeMode?.takeIf { accessState.isAccessActive }
                val openAccess = { onSelectedIdChange(SettingsSection.ACCESS.name) }
                // Dropped with the page, so that Developer opens on its list again.
                var openToolId by rememberSaveable { mutableStateOf<String?>(null) }
                val openTool = DEVELOPER_FEATURES.firstOrNull { it.id == openToolId && it.isSubpage }
                DEVELOPER_FEATURES.forEach { key(it.id) { it.KeepFresh() } }
                if (openTool != null) {
                    DeveloperToolPage(openTool, activeMode, onBack = { openToolId = null }, onOpenAccess = openAccess)
                } else {
                    CommandVerificationCard(
                        uiState = accessState,
                        onUpdateTestCommand = accessViewModel::updateTestCommandInput,
                        onRunTestCommand = accessViewModel::runTestCommand
                    )
                    CanbusLoggerCard()
                    DeveloperTools(activeMode, openAccess, onOpenPage = { openToolId = it.id })
                }
            }
        }
    }
}

@Composable
private fun ThemeOptions(selected: AppThemeMode, onSelect: (AppThemeMode) -> Unit) {
    SettingsCard {
        Column(modifier = Modifier.selectableGroup()) {
            AppThemeMode.entries.forEach { mode ->
                OptionRow(
                    title = mode.displayName,
                    icon = when (mode) {
                        AppThemeMode.SYSTEM -> Icons.Rounded.BrightnessAuto
                        AppThemeMode.LIGHT -> Icons.Rounded.LightMode
                        AppThemeMode.DARK -> Icons.Rounded.DarkMode
                    },
                    isSelected = mode == selected,
                    onClick = { onSelect(mode) }
                )
            }
        }
    }
}
