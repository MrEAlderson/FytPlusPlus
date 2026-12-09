package de.marcely.fytplusplus.ui.features.keepalive

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.OptionRow
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.FeatureToggle
import de.marcely.fytplusplus.ui.features.Privilege
import de.marcely.fytplusplus.util.SleepCleanupExemption
import de.marcely.fytplusplus.util.SleepProtection

object KeepAliveFeature : Feature {
    override val id = "keep_alive"
    override val title = "Keep alive during sleep"
    override val description = "Keeps FYT++ working after the car was switched off."
    override val icon: ImageVector = Icons.Rounded.Bedtime
    override val category = FeatureCategory.SYSTEM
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

    // The switch shows the firmware's actual state. Unknown or unsupported states are never shown as "on".
    @Composable
    override fun state(): FeatureState {
        val viewModel: KeepAliveViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val status = uiState.status ?: return FeatureState("Reading firmware state...")
        if (status.isAvailable == false) return FeatureState("Not needed on this firmware")
        val isExempt = status.isExempt ?: return FeatureState("State unknown", StatusTone.WARNING)
        val toggle = FeatureToggle(isExempt, viewModel::setEnabled, uiState.isLoading)
        return when {
            isExempt -> FeatureState("On", StatusTone.ACTIVE, toggle)
            uiState.isRequested -> FeatureState("Entry is missing", StatusTone.WARNING, toggle)
            else -> FeatureState("Off", toggle = toggle)
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: KeepAliveViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()

        // Works without root, unlike the switch above.
        SettingsCard {
            Column(modifier = Modifier.selectableGroup()) {
                SleepProtection.entries.forEach { protection ->
                    OptionRow(
                        title = protection.title,
                        description = protection.description,
                        isSelected = uiState.protection == protection,
                        isEnabled = protection == SleepProtection.KEYBOARD || uiState.isAccessActive,
                        onClick = { viewModel.setProtection(protection) }
                    )
                }
            }
        }
        SettingsCard {
            Note(statusText(uiState))
            if (uiState.isRequested && uiState.status?.isExempt == false) {
                Note(
                    "You enabled this, but the entry is currently missing. FYT++ re-adds it on the next app start, boot or ACC ON while Root access is active.",
                    tone = StatusTone.WARNING
                )
            }
            uiState.message?.let { Note(it, tone = StatusTone.WARNING) }
        }
        HelpSection(
            "When the car is switched off, the firmware force-stops running apps; a stopped FYT++ misses ACC ON. " +
                "The choice above is how FYT++ gets through that.\n\n" +
                "The switch adds FYT++ to the firmware's sleep cleanup exemption list " +
                "(${SleepCleanupExemption.PROP_EXEMPT_LIST}) and requires root. On the DUDU7 firmware that was " +
                "checked, the force-stop does not look at this list."
        )
    }

    private fun statusText(uiState: KeepAliveUiState): String {
        val status = uiState.status ?: return "Reading firmware state..."
        if (status.isAvailable == false) {
            return "This firmware has no sleep cleanup list, so this setting is not needed."
        }
        if (status.isExempt == null) {
            return if (uiState.isAccessActive) {
                "Current state could not be read (unexpected format of ${SleepCleanupExemption.PROP_EXEMPT_LIST})."
            } else {
                "Current state unknown: grant access in Settings > Access to read it."
            }
        }
        val cleanup = when (status.isCleanupEnabled) {
            true -> "on"
            false -> "off"
            null -> "unknown"
        }
        val exempt = if (status.isExempt) "yes" else "no"
        return "Firmware sleep cleanup: $cleanup | FYT++ exempt: $exempt"
    }
}
