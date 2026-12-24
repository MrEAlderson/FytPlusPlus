package de.marcely.fytplusplus.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.util.str

/**
 * Defines the navigation tabs available in the application.
 *
 * @param title The user-facing tab label.
 * @param icon Unselected icon.
 * @param selectedIcon Selected icon.
 * @param requiresAccess Whether this tab requires an active privileged access mode (Root, Shizuku, ADB).
 */
enum class AppTab(
    @param:StringRes private val titleRes: Int,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
    val requiresAccess: Boolean,
) {
    FEATURES(
        titleRes = R.string.common_features,
        icon = Icons.Outlined.Widgets,
        selectedIcon = Icons.Filled.Widgets,
        requiresAccess = false,
    ),
    AUTO_START(
        titleRes = R.string.common_auto_start,
        icon = Icons.Outlined.PlayArrow,
        selectedIcon = Icons.Filled.PlayArrow,
        requiresAccess = true,
    ),
    EVENTS(
        titleRes = R.string.common_events,
        icon = Icons.Outlined.History,
        selectedIcon = Icons.Filled.History,
        requiresAccess = false,
    ),
    SETTINGS(
        titleRes = R.string.common_settings,
        icon = Icons.Outlined.Settings,
        selectedIcon = Icons.Filled.Settings,
        requiresAccess = false,
    );

    val title: String get() = str(titleRes)
}

/** The tab the app opens on. Back from any other tab returns here; Back here leaves the app. */
val START_TAB = AppTab.FEATURES

/**
 * Where the system Back button leads from this tab: the start tab, or `null` when this already
 * is the start tab and Back should go to the system (leave the app).
 *
 * Back deliberately doesn't replay the tab history: with a navigation bar that's hard to predict,
 * and one press always reaches the start tab.
 */
fun AppTab.backDestination(): AppTab? = if (this == START_TAB) null else START_TAB
