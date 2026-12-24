package de.marcely.fytplusplus.ui.navigation

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.ui.theme.FytPlusPlusTheme

/**
 * Side navigation rail with privilege-gated tabs. A rail rather than a bottom bar: head units are
 * wide and short.
 *
 * Tabs requiring access remain dimmed with a lock badge until an active access mode (Root,
 * Shizuku, ADB) is established ([isAccessActive] == true). Settings sits at the bottom.
 *
 * @param selectedTab Currently active tab.
 * @param isAccessActive Whether root, shizuku, or adb access is active.
 * @param onTabSelected Callback when a tab navigation action is attempted.
 * @param modifier Optional modifier.
 */
@Composable
fun AppNavigationRail(
    selectedTab: AppTab,
    isAccessActive: Boolean,
    onTabSelected: (AppTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    NavigationRail(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        AppTab.entries.forEach { tab ->
            val isSelected = tab == selectedTab
            val isLocked = tab.requiresAccess && !isAccessActive

            if (tab == AppTab.SETTINGS) {
                Spacer(modifier = Modifier.weight(1f))
            }
            NavigationRailItem(
                selected = isSelected,
                onClick = { onTabSelected(tab) },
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
                                        contentDescription = stringResource(R.string.app_navigation_access_required),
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
                        // The rail is as wide as its longest label, which is long in some languages.
                        modifier = Modifier.padding(horizontal = 6.dp).alpha(if (isLocked) 0.4f else 1f),
                    )
                },
                colors = NavigationRailItemDefaults.colors(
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
fun AppNavigationRailUnlockedPreview() {
    FytPlusPlusTheme {
        AppNavigationRail(
            selectedTab = AppTab.FEATURES,
            isAccessActive = true,
            onTabSelected = {},
        )
    }
}

@Preview
@Composable
fun AppNavigationRailLockedPreview() {
    FytPlusPlusTheme {
        AppNavigationRail(
            selectedTab = AppTab.SETTINGS,
            isAccessActive = false,
            onTabSelected = {},
        )
    }
}
