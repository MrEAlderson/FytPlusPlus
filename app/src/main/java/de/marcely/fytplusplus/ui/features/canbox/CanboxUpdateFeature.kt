package de.marcely.fytplusplus.ui.features.canbox

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import de.marcely.fytplusplus.SystemProperties
import de.marcely.fytplusplus.canboxupdate.CanboxUpdateRetryHook
import de.marcely.fytplusplus.shell.AccessMode
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.components.SwitchRow
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.Privilege
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Switch for [CanboxUpdateRetryHook]. The hook lives in com.syu.ms, so the setting is a system property
 * ([CanboxUpdateRetryHook.PROP_ENABLED]) that only root can write.
 */
object CanboxUpdateFeature : Feature {
    override val id = "canbox_update_retry"
    override val title = "Canbox update retry (experimental)"
    override val description =
        "Makes the firmware's \"CANBUS UPDATE\" screen keep asking the canbox to enter its upgrade mode " +
            "instead of resetting it every few seconds. Needs the Vector module active for com.syu.ms."
    override val icon: ImageVector = Icons.Rounded.SystemUpdate
    override val category = FeatureCategory.DEVELOPER
    override val requires = Privilege.ROOT

    private fun read(): Boolean = SystemProperties.get(CanboxUpdateRetryHook.PROP_ENABLED) == "1"

    @Composable
    override fun state(): FeatureState {
        var isOn by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { isOn = withContext(Dispatchers.IO) { read() } }
        return if (isOn) FeatureState("On", StatusTone.ACTIVE) else FeatureState("Off")
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        var isOn by remember { mutableStateOf(false) }
        var isBusy by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf<String?>(null) }
        val scope = rememberCoroutineScope()
        LaunchedEffect(Unit) { isOn = withContext(Dispatchers.IO) { read() } }

        SettingsCard {
            SwitchRow(
                title = "Keep asking the canbox",
                description = "No repeated resets during a canbox update, and no automatic restart after a failure.",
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
                            !result.first.isSuccess -> "Couldn't change it: ${result.first.stderr.ifBlank { "exit code ${result.first.exitCode}" }}"
                            result.second != wanted -> "The unit didn't keep the change."
                            else -> null
                        }
                        isBusy = false
                    }
                }
            )
            message?.let { Note(it, tone = StatusTone.WARNING) }
        }
        HelpSection(
            "Only for the firmware's \"CANBUS UPDATE\" screen. The change is read live, so it " +
                "applies to the next update attempt; the hook itself needs com.syu.ms in the Vector module's scope " +
                "and a reboot after updating FYT++. Only tested for firmware 26.1113D; on other versions the hook " +
                "stays inactive.\n\nLeave it off unless an update keeps failing."
        )
    }
}
