package de.marcely.fytplusplus.ui.features

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.canbus.SyuLink
import de.marcely.fytplusplus.ui.components.Notice
import de.marcely.fytplusplus.ui.components.NoticeAction
import de.marcely.fytplusplus.ui.components.NoticeCard

/** Says that a feature stays locked until [privilege] is there, and leads to where it is set up. */
@Composable
fun AccessNotice(privilege: Privilege, onOpenAccess: () -> Unit) {
    NoticeCard(
        title = if (privilege == Privilege.ROOT) stringResource(R.string.common_needs_root_access) else stringResource(R.string.common_needs_access),
        text = if (privilege == Privilege.ROOT) stringResource(R.string.access_notice_set_up_root_once_use)
        else stringResource(R.string.access_notice_set_up_root_shizuku_or),
        icon = Icons.Rounded.Lock
    ) { NoticeAction(stringResource(R.string.common_set_up), onOpenAccess) }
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
    Notice(title = stringResource(R.string.common_needs_root_access), text = stringResource(R.string.access_notice_set_up_settings_access), icon = Icons.Rounded.Lock)
}
