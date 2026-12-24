package de.marcely.fytplusplus.ui.features.launcher

import android.content.ComponentName
import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.Privilege
import de.marcely.fytplusplus.ui.launcher.DefaultLauncherContent
import de.marcely.fytplusplus.ui.launcher.LauncherViewModel
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.str

object LauncherFeature : Feature {
    override val id = "default_launcher"
    override val title: String get() = str(R.string.launcher_default_launcher)
    override val description: String get() = str(R.string.launcher_choose_which_home_app_head)
    override val icon: ImageVector = Icons.Rounded.Home
    override val category = FeatureCategory.SYSTEM
    override val requires = Privilege.SHELL

    @Composable
    override fun KeepFresh() {
        val duduViewModel: DuduCoexistViewModel = viewModel()
        val duduSettingsViewModel: DuduSettingsViewModel = viewModel()
        LifecycleResumeEffect(Unit) {
            duduViewModel.refresh()
            duduSettingsViewModel.refresh()
            onPauseOrDispose { }
        }
    }

    @Composable
    override fun state(): FeatureState {
        val context = LocalContext.current
        // Not through LauncherViewModel: creating it lists every home app and loads their icons.
        val changes by LauncherViewModel.changes.collectAsStateWithLifecycle()
        val label = remember(changes) { chosenLauncherLabel(context) }
        return FeatureState(label ?: stringResource(R.string.launcher_firmware_default))
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val duduViewModel: DuduCoexistViewModel = viewModel()
        val duduUiState by duduViewModel.uiState.collectAsStateWithLifecycle()
        val duduSettingsViewModel: DuduSettingsViewModel = viewModel()
        val duduSettingsUiState by duduSettingsViewModel.uiState.collectAsStateWithLifecycle()
        val activeMode by SUExecutor.activeMode.collectAsStateWithLifecycle()
        // Unlike the choice of the launcher, coexistence needs root.
        val isRoot = duduUiState.isAccessActive && Privilege.ROOT.isMetBy(activeMode)

        if (isUnlocked) {
            LauncherChoice(onChanged = duduViewModel::refresh)
            DuduCoexistCard(
                uiState = duduUiState,
                isRoot = isRoot,
                onEnabledChanged = duduViewModel::setEnabled
            )
        }
        // Also while locked: opening the installed app needs no access.
        DuduSettingsCard(
            uiState = duduSettingsUiState,
            isUnlocked = isUnlocked,
            onInstall = duduSettingsViewModel::install,
            onUninstall = duduSettingsViewModel::uninstall,
            onOpen = duduSettingsViewModel::open
        )

        if (isUnlocked) DuduCoexistHelp()
        DuduSettingsHelp()
        if (isUnlocked && isRoot) DuduCoexistLog(log = duduUiState.log, onRefresh = duduViewModel::refresh)
    }

    /** @param onChanged the default may be another one now; DUDU coexistence overlays the one chosen here */
    @Composable
    private fun LauncherChoice(onChanged: () -> Unit) {
        val viewModel: LauncherViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        LaunchedEffect(uiState.currentDefault, uiState.isSettingDefault) { onChanged() }

        DefaultLauncherContent(
            uiState = uiState,
            onSelectLauncher = viewModel::selectLauncher,
            onResetDefault = viewModel::resetDefaultLauncher,
            onClearActionMessage = viewModel::clearActionMessage
        )
    }

    private fun chosenLauncherLabel(context: Context): String? {
        val component = PreferenceManager.getInstance(context).preferredLauncherComponent
            ?.let(ComponentName::unflattenFromString) ?: return null
        return try {
            val packageManager = context.packageManager
            packageManager.getApplicationInfo(component.packageName, 0).loadLabel(packageManager).toString()
        } catch (_: Exception) {
            component.packageName
        }
    }
}
