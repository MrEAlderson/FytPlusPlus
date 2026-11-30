package de.marcely.fytplusplus.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.ui.access.AccessScreen
import de.marcely.fytplusplus.ui.access.AccessViewModel
import de.marcely.fytplusplus.ui.autostart.AutoStartScreen
import de.marcely.fytplusplus.ui.events.EventsScreen
import de.marcely.fytplusplus.ui.launcher.DefaultLauncherScreen
import de.marcely.fytplusplus.ui.launcher.LauncherApp
import de.marcely.fytplusplus.ui.launcher.LauncherViewModel
import de.marcely.fytplusplus.ui.misc.MiscScreen
import de.marcely.fytplusplus.ui.misc.MiscViewModel
import kotlinx.coroutines.launch

/**
 * Main application container screen hosting privilege-gated navigation and screen views.
 *
 * @param modifier Optional modifier.
 * @param onTabClicked Custom logic hook callback triggered whenever any navigation tab is clicked.
 * @param onDefaultLauncherTabSelected Custom logic hook callback triggered when Default Launcher tab is selected.
 * @param onLauncherSelected Custom logic hook callback triggered when a launcher item is clicked.
 * @param accessViewModel AccessViewModel instance.
 * @param launcherViewModel LauncherViewModel instance; null = created lazily on the Launcher tab.
 * @param miscViewModel MiscViewModel instance.
 */
@Composable
fun MainScreen(
    modifier: Modifier = Modifier,
    onTabClicked: (AppTab) -> Unit = {},
    onDefaultLauncherTabSelected: () -> Unit = {},
    onLauncherSelected: (LauncherApp) -> Unit = {},
    accessViewModel: AccessViewModel = viewModel(),
    // Null = created when the Launcher tab is first shown. Creating it here eagerly listed every
    // home app and loaded their icons on each app open, while the Access tab is what's visible.
    launcherViewModel: LauncherViewModel? = null,
    miscViewModel: MiscViewModel = viewModel(),
) {
    val accessUiState by accessViewModel.uiState.collectAsStateWithLifecycle()
    val isAccessActive = accessUiState.isAccessActive
    val isInitialCheckDone = accessUiState.isInitialCheckDone

    var selectedTabName by rememberSaveable { mutableStateOf(START_TAB.name) }
    val selectedTab = remember(selectedTabName) {
        try { AppTab.valueOf(selectedTabName) } catch (_: Exception) { START_TAB }
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    // Back from any other tab returns to the start tab instead of closing the app. Only enabled
    // off the start tab, so there Back falls through to the system (and its predictive-back
    // "go home" animation). Open dialogs are separate windows and handle Back themselves first.
    val backDestination = selectedTab.backDestination()
    BackHandler(enabled = backDestination != null) {
        backDestination?.let { selectedTabName = it.name }
    }

    // Safety check: if access is revoked while viewing a gated tab, revert to ACCESS tab.
    // Skipped until the startup check finished, so a restored gated tab is not bounced back
    // (with an "Access lost" message) just because access hasn't been verified yet.
    LaunchedEffect(isAccessActive, isInitialCheckDone) {
        if (isInitialCheckDone && !isAccessActive && selectedTab.requiresAccess) {
            selectedTabName = AppTab.ACCESS.name
            snackbarHostState.showSnackbar(
                message = "Access lost. Switched to Access tab.",
            )
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        bottomBar = {
            AppNavigationBar(
                selectedTab = selectedTab,
                isAccessActive = isAccessActive,
                onTabSelected = { tab ->
                    if (tab.requiresAccess && !isAccessActive) {
                        coroutineScope.launch {
                            snackbarHostState.showSnackbar(
                                message = "Requires active Access mode (Root, Shizuku, or ADB)",
                            )
                        }
                    } else {
                        selectedTabName = tab.name
                    }
                },
            ) { tab ->
                // Invoke custom hooks
                onTabClicked(tab)
                if (tab == AppTab.DEFAULT_LAUNCHER) {
                    onDefaultLauncherTabSelected()
                }
            }
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Crossfade(
                targetState = selectedTab,
                label = "MainScreenTabCrossfade",
            ) { tab ->
                when (tab) {
                    AppTab.ACCESS -> {
                        AccessScreen(viewModel = accessViewModel)
                    }
                    AppTab.DEFAULT_LAUNCHER -> {
                        DefaultLauncherScreen(
                            // Activity-scoped like before: the same instance on every visit.
                            viewModel = launcherViewModel ?: viewModel(),
                        )
                    }
                    AppTab.AUTO_START -> {
                        AutoStartScreen()
                    }
                    AppTab.EVENTS -> {
                        EventsScreen()
                    }
                    AppTab.MISC -> {
                        MiscScreen(viewModel = miscViewModel)
                    }
                }
            }
        }
    }
}
