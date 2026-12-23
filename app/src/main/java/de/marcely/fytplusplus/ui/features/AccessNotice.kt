package de.marcely.fytplusplus.ui.features

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import de.marcely.fytplusplus.canbus.SyuLink
import de.marcely.fytplusplus.ui.components.Notice
import de.marcely.fytplusplus.ui.components.NoticeAction
import de.marcely.fytplusplus.ui.components.NoticeCard

/** Says that a feature stays locked until [privilege] is there, and leads to where it is set up. */
@Composable
fun AccessNotice(privilege: Privilege, onOpenAccess: () -> Unit) {
    NoticeCard(
        title = if (privilege == Privilege.ROOT) "Needs root access" else "Needs access",
        text = if (privilege == Privilege.ROOT) "Set up root once to use this."
        else "Set up Root, Shizuku or ADB once to use this.",
        icon = Icons.Rounded.Lock
    ) { NoticeAction("Set up", onOpenAccess) }
}

/** False only if this certainly isn't a FYT unit, for [FeatureToggle.isSupported]. */
@Composable
fun rememberHasHeadUnit(): Boolean {
    val context = LocalContext.current
    return remember { SyuLink.isInstalled(context) }
}

/** For a single option that needs root, inside a card whose other options work without. */
@Composable
fun RootNotice() {
    Notice(title = "Needs root access", text = "Set it up in Settings > Access.", icon = Icons.Rounded.Lock)
}
