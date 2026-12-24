package de.marcely.fytplusplus.ui.features.extradim

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.BrightnessMedium
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.ui.components.ActionButton
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.LocalSettingsUsable
import de.marcely.fytplusplus.ui.components.Notice
import de.marcely.fytplusplus.ui.components.NoticeCard
import de.marcely.fytplusplus.ui.components.OptionRow
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.Privilege
import de.marcely.fytplusplus.util.str

object ExtraDimFeature : Feature {
    override val id = "extra_dim"
    override val title: String get() = str(R.string.extra_dim_extra_dim_fix)
    override val description: String get() =
        str(R.string.extra_dim_when_extra_dim_says_while)
    override val icon: ImageVector = Icons.Rounded.BrightnessMedium
    override val category = FeatureCategory.STABILITY
    override val requires = Privilege.SHELL

    @Composable
    override fun KeepFresh() {
        val viewModel: ExtraDimViewModel = viewModel()
        LifecycleResumeEffect(Unit) {
            viewModel.refresh()
            onPauseOrDispose { }
        }
    }

    @Composable
    override fun state(): FeatureState {
        val viewModel: ExtraDimViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        return when {
            uiState.isLoading -> FeatureState(stringResource(R.string.common_applying))
            uiState.message != null -> FeatureState(stringResource(R.string.common_problem_see_details), StatusTone.ERROR)
            !uiState.isSupported -> FeatureState(stringResource(R.string.common_not_supported), StatusTone.UNSUPPORTED, isSupported = false)
            uiState.mode == ExtraDimMode.OFF -> FeatureState(uiState.mode.title)
            else -> FeatureState(uiState.mode.title, StatusTone.ACTIVE)
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: ExtraDimViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()

        if (!uiState.isSupported) {
            NoticeCard(stringResource(R.string.common_not_supported), stringResource(R.string.extra_dim_this_unit_doesnt_have_extra), icon = Icons.Rounded.Block)
        }
        // Its options are greyed out one by one: "Off" has to stay usable.
        CompositionLocalProvider(LocalSettingsUsable provides true) { Options(uiState, viewModel, isUnlocked) }
        Help()
    }

    @Composable
    private fun Options(uiState: ExtraDimUiState, viewModel: ExtraDimViewModel, isUnlocked: Boolean) {
        SettingsCard {
            Column(modifier = Modifier.selectableGroup()) {
                ExtraDimMode.entries.forEach { mode ->
                    OptionRow(
                        title = mode.title,
                        description = summary(mode),
                        isSelected = uiState.mode == mode,
                        isEnabled = isUnlocked && !uiState.isLoading && (uiState.isSupported || mode == ExtraDimMode.OFF),
                        onClick = { viewModel.setMode(mode) }
                    )
                }
            }
            uiState.message?.let { Notice(stringResource(R.string.common_didnt_work), it, tone = StatusTone.ERROR) }
            if (uiState.mode == ExtraDimMode.ADVANCED && uiState.isSupported) {
                ActionButton(
                    text = stringResource(R.string.extra_dim_re_apply_now),
                    onClick = viewModel::resyncNow,
                    isRunning = uiState.isResyncRunning,
                    isEnabled = isUnlocked,
                    status = uiState.resyncStatus
                )
            }
        }
    }

    @Composable
    private fun Help() {
        HelpSection(
            stringResource(R.string.common_off) to stringResource(R.string.extra_dim_androids_default_extra_dim_kept),
            stringResource(R.string.common_basic) to
                stringResource(R.string.extra_dim_extra_dim_no_longer_kept),
            stringResource(R.string.common_advanced) to
                stringResource(R.string.extra_dim_like_basic_fyt_plus_plus)
        )
    }

    private fun summary(mode: ExtraDimMode): String = when (mode) {
        ExtraDimMode.OFF -> str(R.string.extra_dim_androids_default_nothing_corrected)
        ExtraDimMode.BASIC -> str(R.string.extra_dim_extra_dim_no_longer_kept_2)
        ExtraDimMode.ADVANCED -> str(R.string.extra_dim_basic_re_applied_after_every)
    }
}
