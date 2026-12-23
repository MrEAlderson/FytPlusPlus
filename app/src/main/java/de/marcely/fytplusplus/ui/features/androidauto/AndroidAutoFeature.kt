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
import de.marcely.fytplusplus.ui.components.NoticeCard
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
        "Stops the phone's stuck \"Connecting to Android Auto\" notification."
    override val icon: ImageVector = Icons.Rounded.NotificationsOff
    override val category = FeatureCategory.STABILITY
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
            uiState.message != null -> FeatureState("Problem, see details", StatusTone.ERROR, toggle)
            !uiState.isActive -> FeatureState("Off", toggle = toggle)
            uiState.isCaptureMode -> FeatureState("On, capture only", StatusTone.ACTIVE, toggle)
            else -> FeatureState("On", StatusTone.ACTIVE, toggle)
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: AndroidAutoViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()

        uiState.message?.let { NoticeCard("That didn't work", it, tone = StatusTone.ERROR) }
        if (isUnlocked) {
            SettingsCard {
                SwitchRow(
                    title = "Capture only (don't respond)",
                    description = "For diagnosis: only logs what the phone sends.",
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
            text = "• CarLink is frozen while this is on, so wired Android Auto doesn't work either. Turning it off " +
                "fully restores CarLink.\n" +
                "• The phone may still retry briefly.\n" +
                "• Needs root, to open a Bluetooth device and freeze CarLink.\n" +
                "• Survives sleep and reboot. Nothing is written to the firmware."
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
