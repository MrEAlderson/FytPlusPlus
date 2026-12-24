package de.marcely.fytplusplus.ui.features.canbox

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.SystemProperties
import de.marcely.fytplusplus.canboxupdate.CanboxUpdateRetryHook
import de.marcely.fytplusplus.shell.AccessMode
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.ui.components.HeadUnitNotice
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.LocalSettingsUsable
import de.marcely.fytplusplus.ui.components.Notice
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.components.SwitchRow
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.Privilege
import de.marcely.fytplusplus.ui.features.rememberHasHeadUnit
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Switch for [CanboxUpdateRetryHook]. The hook lives in com.syu.ms, so the setting is a system property
 * ([CanboxUpdateRetryHook.PROP_ENABLED]) that only root can write.
 */
object CanboxUpdateFeature : Feature {
    override val id = "canbox_update_retry"
    override val title: String get() = str(R.string.canbox_update_canbox_update_retry_experimental)
    override val description: String get() =
        str(R.string.canbox_update_when_canbox_update_keeps_failing)
    override val icon: ImageVector = Icons.Rounded.SystemUpdate
    override val category = FeatureCategory.DEVELOPER
    override val requires = Privilege.ROOT

    private fun read(): Boolean = SystemProperties.get(CanboxUpdateRetryHook.PROP_ENABLED) == "1"

    @Composable
    override fun state(): FeatureState {
        var isOn by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { isOn = withContext(Dispatchers.IO) { read() } }
        val hasHeadUnit = rememberHasHeadUnit()
        return if (isOn) FeatureState(stringResource(R.string.common_on), StatusTone.ACTIVE, isSupported = hasHeadUnit)
        else FeatureState(stringResource(R.string.common_off), isSupported = hasHeadUnit)
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        var isOn by remember { mutableStateOf(false) }
        var isBusy by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf<String?>(null) }
        val scope = rememberCoroutineScope()
        LaunchedEffect(Unit) { isOn = withContext(Dispatchers.IO) { read() } }

        val hasHeadUnit = rememberHasHeadUnit()
        if (!hasHeadUnit) HeadUnitNotice()
        // Once on, it can always be switched off.
        CompositionLocalProvider(LocalSettingsUsable provides (hasHeadUnit || isOn)) {
            SettingsCard {
                SwitchRow(
                    title = stringResource(R.string.canbox_update_keep_asking_canbox),
                    description = stringResource(R.string.canbox_update_no_repeated_resets_during_canbox),
                    isChecked = isOn,
                    isEnabled = isUnlocked && !isBusy,
                    onCheckedChange = { wanted ->
                        isBusy = true
                        message = null
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                val write = SUExecutor.execute(
                                    "setprop ${CanboxUpdateRetryHook.PROP_ENABLED} ${if (wanted) "1" else "0"}",
                                    asRootUser = true
                                )
                                write to read()
                            }
                            isOn = result.second
                            message = when {
                                !result.first.isSuccess -> str(R.string.common_couldnt_change, result.first.stderr.ifBlank { str(R.string.common_exit_code, result.first.exitCode) })
                                result.second != wanted -> str(R.string.common_unit_didnt_keep_change)
                                else -> null
                            }
                            isBusy = false
                        }
                    }
                )
                message?.let { Notice(stringResource(R.string.common_didnt_work), it, tone = StatusTone.ERROR) }
            }
        }
        HelpSection(
            stringResource(R.string.canbox_update_firmwares_canbus_update_screen_resets)
        )
    }
}
