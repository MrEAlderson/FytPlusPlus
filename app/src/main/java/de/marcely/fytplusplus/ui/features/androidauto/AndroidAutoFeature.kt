package de.marcely.fytplusplus.ui.features.androidauto

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.R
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
import de.marcely.fytplusplus.util.str

object AndroidAutoFeature : Feature {
    override val id = "android_auto_reject"
    override val title: String get() = str(R.string.android_auto_android_auto_popup_fix)
    override val description: String get() =
        str(R.string.android_auto_stops_phones_stuck_connecting_android)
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
            uiState.message != null -> FeatureState(stringResource(R.string.common_problem_see_details), StatusTone.ERROR, toggle)
            !uiState.isActive -> FeatureState(stringResource(R.string.common_off), toggle = toggle)
            uiState.isCaptureMode -> FeatureState(stringResource(R.string.android_auto_capture_only), StatusTone.ACTIVE, toggle)
            else -> FeatureState(stringResource(R.string.common_on), StatusTone.ACTIVE, toggle)
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: AndroidAutoViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()

        uiState.message?.let { NoticeCard(stringResource(R.string.common_didnt_work), it, tone = StatusTone.ERROR) }
        if (isUnlocked) {
            SettingsCard {
                SwitchRow(
                    title = stringResource(R.string.android_auto_capture_only_dont_respond),
                    description = stringResource(R.string.android_auto_diagnosis_only_logs_what_phone),
                    isChecked = uiState.isCaptureMode,
                    onCheckedChange = viewModel::setCaptureMode,
                    isEnabled = !uiState.isLoading
                )
            }
        }
        HelpSection(
            stringResource(R.string.android_auto_bluetooth_module_advertises_wireless_android)
        )
        HelpSection(
            title = stringResource(R.string.android_auto_limitations),
            text = stringResource(R.string.android_auto_carlink_frozen_while_this_so)
        )
        if (isUnlocked) {
            LogSection(
                log = uiState.log,
                emptyText = stringResource(R.string.android_auto_no_activity_yet_turn_this),
                onRefresh = viewModel::refresh
            )
        }
    }
}
