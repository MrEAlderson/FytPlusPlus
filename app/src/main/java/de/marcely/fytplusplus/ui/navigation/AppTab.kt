package de.marcely.fytplusplus.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Defines the navigation tabs available in the application.
 *
 * @param title The user-facing tab label.
 * @param icon Unselected icon.
 * @param selectedIcon Selected icon.
 * @param requiresAccess Whether this tab requires an active privileged access mode (Root, Shizuku, ADB).
 */
enum class AppTab(
    val title: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
    val requiresAccess: Boolean,
) {
    ACCESS(
        title = "Access",
        icon = Icons.Outlined.Security,
        selectedIcon = Icons.Filled.Security,
        requiresAccess = false,
    ),
    DEFAULT_LAUNCHER(
        title = "Launcher",
        icon = Icons.Outlined.Home,
        selectedIcon = Icons.Filled.Home,
        requiresAccess = true,
    ),
    AUTO_START(
        title = "Auto start",
        icon = Icons.Outlined.PlayArrow,
        selectedIcon = Icons.Filled.PlayArrow,
        requiresAccess = true,
    ),
    EVENTS(
        title = "Events",
        icon = Icons.Outlined.History,
        selectedIcon = Icons.Filled.History,
        requiresAccess = false,
    ),
    MISC(
        title = "Misc",
        icon = Icons.Outlined.Settings,
        selectedIcon = Icons.Filled.Settings,
        requiresAccess = false,
    )
}

/** The tab the app opens on. Back from any other tab returns here; Back here leaves the app. */
val START_TAB = AppTab.ACCESS

/**
 * Where the system Back button leads from this tab: the start tab, or `null` when this already
 * is the start tab and Back should go to the system (leave the app).
 *
 * Back deliberately doesn't replay the tab history: with a bottom bar that's hard to predict,
 * and one press always reaches the start tab.
 */
fun AppTab.backDestination(): AppTab? = if (this == START_TAB) null else START_TAB
