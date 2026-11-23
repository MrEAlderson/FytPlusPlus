package de.marcely.fytplusplus.ui.navigation

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import de.marcely.fytplusplus.ui.theme.FytPlusPlusTheme

/**
 * Bottom navigation bar with privilege-gated tabs.
 *
 * All tabs requiring access remain inactive/dimmed with a lock badge until an active
 * access mode (Root, Shizuku, ADB) is established ([isAccessActive] == true).
 *
 * @param selectedTab Currently active tab.
 * @param isAccessActive Whether root, shizuku, or adb access is active.
 * @param onTabSelected Callback when a tab navigation action is attempted.
 * @param modifier Optional modifier.
 * @param onTabClickedHook Explicit callback/hook function triggered on every tab click for custom logic insertion.
 */
@Composable
fun AppNavigationBar(
    selectedTab: AppTab,
    isAccessActive: Boolean,
    onTabSelected: (AppTab) -> Unit,
    modifier: Modifier = Modifier,
    onTabClickedHook: (AppTab) -> Unit = {},
) {
    NavigationBar(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        AppTab.entries.forEach { tab ->
            val isSelected = tab == selectedTab
            val isLocked = tab.requiresAccess && !isAccessActive

            NavigationBarItem(
                selected = isSelected,
                onClick = {
                    onTabClickedHook(tab)
                    onTabSelected(tab)
                },
                icon = {
                    BadgedBox(
                        badge = {
                            if (isLocked) {
                                Badge(
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Lock,
                                        contentDescription = "Access Required",
                                        modifier = Modifier.size(10.dp),
                                    )
                                }
                            }
                        },
                    ) {
                        Icon(
                            imageVector = if (isSelected) tab.selectedIcon else tab.icon,
                            contentDescription = tab.title,
                            modifier = if (isLocked) Modifier.alpha(0.4f) else Modifier,
                        )
                    }
                },
                label = {
                    Text(
                        text = tab.title,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        modifier = if (isLocked) Modifier.alpha(0.4f) else Modifier,
                    )
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                    unselectedIconColor = if (isLocked) {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    unselectedTextColor = if (isLocked) {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                ),
            )
        }
    }
}

@Preview
@Composable
fun AppNavigationBarUnlockedPreview() {
    FytPlusPlusTheme {
        AppNavigationBar(
            selectedTab = AppTab.DEFAULT_LAUNCHER,
            isAccessActive = true,
            onTabSelected = {},
        )
    }
}

@Preview
@Composable
fun AppNavigationBarLockedPreview() {
    FytPlusPlusTheme {
        AppNavigationBar(
            selectedTab = AppTab.ACCESS,
            isAccessActive = false,
            onTabSelected = {},
        )
    }
}
