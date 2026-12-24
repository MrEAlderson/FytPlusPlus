package de.marcely.fytplusplus.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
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
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.ui.access.AccessViewModel
import de.marcely.fytplusplus.ui.autostart.AutoStartScreen
import de.marcely.fytplusplus.ui.events.EventsScreen
import de.marcely.fytplusplus.ui.features.FeaturesScreen
import de.marcely.fytplusplus.ui.settings.SettingsScreen
import de.marcely.fytplusplus.ui.settings.SettingsSection
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.launch

/**
 * Main application container screen hosting privilege-gated navigation and screen views.
 *
 * @param modifier Optional modifier.
 * @param accessViewModel AccessViewModel instance.
 */
@Composable
fun MainScreen(
    modifier: Modifier = Modifier,
    accessViewModel: AccessViewModel = viewModel(),
) {
    val accessUiState by accessViewModel.uiState.collectAsStateWithLifecycle()
    val isAccessActive = accessUiState.isAccessActive
    val isInitialCheckDone = accessUiState.isInitialCheckDone

    var selectedTabName by rememberSaveable { mutableStateOf(START_TAB.name) }
    val selectedTab = remember(selectedTabName) {
        try { AppTab.valueOf(selectedTabName) } catch (_: Exception) { START_TAB }
    }
    var settingsSection by rememberSaveable { mutableStateOf<String?>(null) }
    val openAccessSettings = {
        settingsSection = SettingsSection.ACCESS.name
        selectedTabName = AppTab.SETTINGS.name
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

    // Safety check: if access is revoked while viewing a gated tab, lead to the access settings.
    // Skipped until the startup check finished, so a restored gated tab is not bounced back
    // (with an "Access lost" message) just because access hasn't been verified yet.
    LaunchedEffect(isAccessActive, isInitialCheckDone) {
        if (isInitialCheckDone && !isAccessActive && selectedTab.requiresAccess) {
            openAccessSettings()
            snackbarHostState.showSnackbar(
                message = str(R.string.main_access_was_lost_set_up),
            )
        }
    }

    Row(modifier = modifier.fillMaxSize()) {
        AppNavigationRail(
            selectedTab = selectedTab,
            isAccessActive = isAccessActive,
            onTabSelected = { tab ->
                if (tab.requiresAccess && !isAccessActive) {
                    coroutineScope.launch {
                        snackbarHostState.showSnackbar(
                            message = str(R.string.main_set_up_access_settings_first),
                        )
                    }
                } else {
                    selectedTabName = tab.name
                }
            },
        )
        Scaffold(
            // The rail already keeps clear of whatever is at the start edge.
            modifier = Modifier
                .weight(1f)
                .consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Start)),
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    // So that a screen's own Scaffold doesn't pad for the system bars again.
                    .consumeWindowInsets(innerPadding),
            ) {
                Crossfade(
                    targetState = selectedTab,
                    label = "MainScreenTabCrossfade",
                ) { tab ->
                    when (tab) {
                        AppTab.FEATURES -> {
                            FeaturesScreen(
                                activeMode = accessUiState.activeMode.takeIf { isAccessActive },
                                isInitialCheckDone = isInitialCheckDone,
                                onOpenAccess = openAccessSettings,
                            )
                        }
                        AppTab.AUTO_START -> {
                            AutoStartScreen()
                        }
                        AppTab.EVENTS -> {
                            EventsScreen()
                        }
                        AppTab.SETTINGS -> {
                            SettingsScreen(
                                selectedId = settingsSection,
                                onSelectedIdChange = { settingsSection = it },
                                accessViewModel = accessViewModel,
                            )
                        }
                    }
                }
            }
        }
    }
}
