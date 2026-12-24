package de.marcely.fytplusplus.ui.features.keepalive

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.Notice
import de.marcely.fytplusplus.ui.components.OptionRow
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.Privilege
import de.marcely.fytplusplus.util.SleepCleanupExemption
import de.marcely.fytplusplus.util.SleepProtection
import de.marcely.fytplusplus.util.str

object KeepAliveFeature : Feature {
    override val id = "keep_alive"
    override val title: String get() = str(R.string.keep_alive_keep_alive_during_sleep)
    override val description: String get() = str(R.string.keep_alive_keeps_fyt_plus_plus_working)
    override val icon: ImageVector = Icons.Rounded.Shield
    override val category = FeatureCategory.DEVELOPER
    override val requires = Privilege.ROOT

    // The exemption can change outside the app (firmware, DUDU settings, another tool).
    @Composable
    override fun KeepFresh() {
        val viewModel: KeepAliveViewModel = viewModel()
        LifecycleResumeEffect(Unit) {
            viewModel.refresh()
            onPauseOrDispose { }
        }
    }

    // Shows the firmware's actual state. Unknown or unsupported states are never shown as "on".
    @Composable
    override fun state(): FeatureState {
        val viewModel: KeepAliveViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val status = uiState.status ?: return FeatureState(stringResource(R.string.keep_alive_reading_firmware_state))
        if (status.isAvailable == false) return FeatureState(stringResource(R.string.keep_alive_not_needed_this_firmware))
        val isExempt = status.isExempt ?: return FeatureState(stringResource(R.string.keep_alive_state_unknown), StatusTone.WARNING)
        return if (isExempt) {
            FeatureState(stringResource(R.string.common_on), StatusTone.ACTIVE)
        } else {
            FeatureState(stringResource(R.string.keep_alive_entry_missing), StatusTone.WARNING)
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: KeepAliveViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()

        // Works without root, unlike the exemption entry below.
        SettingsCard {
            Column(modifier = Modifier.selectableGroup()) {
                SleepProtection.entries.forEach { protection ->
                    OptionRow(
                        title = protection.title,
                        description = protection.description,
                        tag = stringResource(R.string.keep_alive_default).takeIf { protection == SleepProtection.DEFAULT },
                        isSelected = uiState.protection == protection,
                        isEnabled = protection == SleepProtection.KEYBOARD || uiState.isAccessActive,
                        onClick = { viewModel.setProtection(protection) }
                    )
                }
            }
            if (uiState.protection == SleepProtection.LISTENER && uiState.activeProtection == SleepProtection.KEYBOARD) {
                Notice(stringResource(R.string.keep_alive_notification_access_missing), stringResource(R.string.keep_alive_keyboard_service_protects_fyt_plus))
            }
        }
        SettingsCard {
            Note(statusText(uiState))
            if (uiState.status?.isExempt == false && uiState.status?.isAvailable != false) {
                Notice(stringResource(R.string.keep_alive_entry_missing), stringResource(R.string.keep_alive_fyt_plus_plus_adds_by))
            }
        }
        HelpSection(
            stringResource(R.string.keep_alive_when_car_switched_off_firmware, SleepCleanupExemption.PROP_EXEMPT_LIST)
        )
    }

    private fun statusText(uiState: KeepAliveUiState): String {
        val status = uiState.status ?: return str(R.string.keep_alive_reading_firmware_state)
        if (status.isAvailable == false) {
            return str(R.string.keep_alive_this_firmware_has_no_sleep)
        }
        if (status.isExempt == null) {
            return if (uiState.isAccessActive) {
                str(R.string.keep_alive_current_state_could_not_be, SleepCleanupExemption.PROP_EXEMPT_LIST)
            } else {
                str(R.string.keep_alive_current_state_unknown_grant_access)
            }
        }
        val cleanup = when (status.isCleanupEnabled) {
            true -> str(R.string.common_on_3)
            false -> str(R.string.common_off_2)
            null -> str(R.string.common_unknown)
        }
        val exempt = if (status.isExempt) str(R.string.keep_alive_yes) else str(R.string.keep_alive_no)
        return str(R.string.keep_alive_firmware_sleep_cleanup_fyt_plus, cleanup, exempt)
    }
}
