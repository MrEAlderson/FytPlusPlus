package de.marcely.fytplusplus.ui.features.androidauto

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.LogSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.components.SwitchRow
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.FeatureToggle
import de.marcely.fytplusplus.ui.features.Privilege

object AndroidAutoFeature : Feature {
    override val id = "android_auto_reject"
    override val title = "Android Auto popup fix"
    override val description =
        "Experimental. Stops the phone's stuck \"Connecting to Android Auto\" notification."
    override val icon: ImageVector = Icons.Rounded.NotificationsOff
    override val category = FeatureCategory.CONNECTIVITY
    override val requires = Privilege.ROOT

    @Composable
    override fun KeepFresh() {
        val viewModel: AndroidAutoViewModel = viewModel()
        LifecycleResumeEffect(Unit) {
            viewModel.refresh()
            onPauseOrDispose { }
        }
    }

    @Composable
    override fun state(): FeatureState {
        val viewModel: AndroidAutoViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val toggle = FeatureToggle(uiState.isActive, viewModel::setEnabled, uiState.isLoading)
        return when {
            uiState.message != null -> FeatureState("Failed, see details", StatusTone.WARNING, toggle)
            !uiState.isActive -> FeatureState("Off", toggle = toggle)
            uiState.isCaptureMode -> FeatureState("On, capture only", StatusTone.ACTIVE, toggle)
            else -> FeatureState("On", StatusTone.ACTIVE, toggle)
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: AndroidAutoViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()

        uiState.message?.let { Note(it, tone = StatusTone.WARNING) }
        if (isUnlocked) {
            SettingsCard {
                SwitchRow(
                    title = "Capture only (don't respond)",
                    description = "Diagnostic: only logs the phone's handshake, without sending the \"no\".",
                    isChecked = uiState.isCaptureMode,
                    onCheckedChange = viewModel::setCaptureMode,
                    isEnabled = !uiState.isLoading
                )
            }
        }
        HelpSection(
            "The Bluetooth module advertises wireless Android Auto on its own, so the phone keeps trying to " +
                "connect. This answers the phone's attempt with a \"no\" so it stops, without a reconnection.\n\n" +
                "For capture only, connect your phone once with it on, then read the activity log: it shows " +
                "the exact messages so the rejection can be tuned. CarLink is frozen then too."
        )
        HelpSection(
            title = "Limitations",
            text = "• Requires Root (it opens a Bluetooth device and freezes CarLink).\n" +
                "• While on, CarLink is frozen so only this can answer the module: it is force-stopped, " +
                "disabled and suspended (a plain disable auto-re-enables on this firmware), and re-frozen " +
                "if the firmware starts it again. That also disables wired/USB Android Auto. Turning this " +
                "off fully restores CarLink.\n" +
                "• Experimental: the phone may ignore the \"no\" or retry briefly — it couldn't be verified " +
                "without the device. Nothing is written to firmware, so it is always reversible.\n" +
                "• Survives sleep and reboot (re-armed when the app starts)."
        )
        if (isUnlocked) {
            LogSection(
                log = uiState.log,
                emptyText = "No activity yet. Turn this on with a phone connected; what the module sends and what FYT++ answers shows up here.",
                onRefresh = viewModel::refresh
            )
        }
    }
}
