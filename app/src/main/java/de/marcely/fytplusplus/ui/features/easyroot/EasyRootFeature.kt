package de.marcely.fytplusplus.ui.features.easyroot

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.ui.components.ExpandableSection
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.Notice
import de.marcely.fytplusplus.ui.components.SectionLabel
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.components.color
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.Privilege
import de.marcely.fytplusplus.ui.features.easyroot.EasyRoot.RootState
import de.marcely.fytplusplus.util.str

/**
 * One-button Magisk root for FYT units, on the unit itself. The heavy lifting and all the safety are in
 * [EasyRoot]; this is the page under Settings > Developer. It needs no access mode of its own — it reaches
 * the unit's adb directly — so it stays usable before any access is set up.
 */
object EasyRootFeature : Feature {
    override val id = "easy_root"
    override val title = "Easy Root"
    override val description: String get() =
        str(R.string.easy_root_roots_this_fyt_head_unit)
    override val icon: ImageVector = Icons.Rounded.Security
    override val category = FeatureCategory.DEVELOPER
    override val requires = Privilege.NONE
    override val isSubpage = true

    @Composable
    override fun state(): FeatureState {
        val vm: EasyRootViewModel = viewModel()
        val ui by vm.uiState.collectAsStateWithLifecycle()
        return when (ui.status) {
            RootState.ROOTED -> FeatureState(stringResource(R.string.easy_root_rooted), StatusTone.ACTIVE)
            RootState.NOT_ROOTED -> FeatureState(stringResource(R.string.easy_root_not_rooted))
            RootState.UNKNOWN -> FeatureState(stringResource(R.string.easy_root_open_check))
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val vm: EasyRootViewModel = viewModel()
        val ui by vm.uiState.collectAsStateWithLifecycle()
        LifecycleStartEffect(Unit) {
            vm.refresh()
            onStopOrDispose { }
        }

        // Before everything else: whoever restarts now may end up with a unit that doesn't start.
        ui.rebootProblem?.let { Notice(stringResource(R.string.easy_root_didnt_work), it, tone = StatusTone.ERROR) }
        BootloopProtectionTop(ui, vm)
        StatusTop(ui)
        if (ui.status != RootState.ROOTED) {
            CheckCard(ui, vm)
            InstallCard(ui, vm)
        }
        if (ui.backupPath != null) RestoreCard(ui, vm)
        HelpSection(
            stringResource(R.string.easy_root_how_works_easy_root_downloads),
            title = stringResource(R.string.easy_root_what_does_safety_net)
        )
        HelpSection(
            stringResource(R.string.easy_root_recovery_help),
            title = stringResource(R.string.easy_root_if_wont_boot)
        )
    }
}

/**
 * Bootloop protection, shown at the very top. It only matters once the unit is rooted, so before that it's a
 * small neutral line. After that it's a full card, a success only while the watcher really runs, so a rooted
 * user can tell at a glance whether the in-app updater is safe to touch.
 */
@Composable
private fun BootloopProtectionTop(ui: EasyRootUiState, vm: EasyRootViewModel) {
    when (ui.bootloopProtection) {
        EasyRoot.BootloopProtection.ACTIVE -> ProtectionCard(
            ui, stringResource(R.string.easy_root_bootloop_on_title), stringResource(R.string.easy_root_bootloop_on_text), StatusTone.ACTIVE
        ) { TurnOffButton(ui, vm) }

        EasyRoot.BootloopProtection.PENDING -> ProtectionCard(
            ui, stringResource(R.string.easy_root_bootloop_protection), stringResource(R.string.easy_root_bootloop_reboot_to_start), StatusTone.WARNING
        ) {
            Button(onClick = vm::reboot, enabled = !ui.isBusy && ui.rebootProblem == null) { Text(stringResource(R.string.easy_root_reboot_now)) }
            TurnOffButton(ui, vm)
        }

        EasyRoot.BootloopProtection.NOT_RUNNING -> ProtectionCard(
            ui, stringResource(R.string.easy_root_bootloop_off_title), stringResource(R.string.easy_root_bootloop_not_running), StatusTone.ERROR
        ) {
            TurnOnButton(ui, vm)
            TurnOffButton(ui, vm)
        }

        EasyRoot.BootloopProtection.INACTIVE -> ProtectionCard(
            ui, stringResource(R.string.easy_root_bootloop_off_title), stringResource(R.string.easy_root_bootloop_off_text), StatusTone.ERROR
        ) { TurnOnButton(ui, vm) }

        EasyRoot.BootloopProtection.NOT_ROOTED,
        EasyRoot.BootloopProtection.UNKNOWN -> Notice(
            title = stringResource(R.string.easy_root_bootloop_protection),
            text = stringResource(R.string.easy_root_bootloop_needs_root),
            tone = StatusTone.NEUTRAL
        )
    }
}

@Composable
private fun ProtectionCard(ui: EasyRootUiState, title: String, text: String, tone: StatusTone, actions: @Composable () -> Unit) {
    StatusCard(title = title, text = text, tone = tone) {
        if (ui.step != null) Note("${ui.step}…", tone = StatusTone.ACTIVE) else actions()
        ui.protectionMessage?.let { Note(it) }
    }
}

@Composable
private fun TurnOnButton(ui: EasyRootUiState, vm: EasyRootViewModel) {
    Button(onClick = vm::enableBootloopProtection, enabled = !ui.isBusy) { Text(stringResource(R.string.easy_root_bootloop_turn_on)) }
}

@Composable
private fun TurnOffButton(ui: EasyRootUiState, vm: EasyRootViewModel) {
    OutlinedButton(onClick = vm::disableBootloopProtection, enabled = !ui.isBusy) { Text(stringResource(R.string.easy_root_bootloop_turn_off)) }
}

@Composable
private fun StatusTop(ui: EasyRootUiState) {
    when (ui.status) {
        RootState.ROOTED -> StatusCard(
            title = stringResource(R.string.easy_root_this_head_unit_rooted),
            text = "${listOfNotNull("Magisk", ui.magiskVersion).joinToString(" ")} is installed. There's nothing to do here.",
            tone = StatusTone.ACTIVE
        )
        RootState.NOT_ROOTED -> StatusCard(
            title = stringResource(R.string.common_not_rooted_yet),
            text = stringResource(R.string.easy_root_run_safety_check_then_install),
            tone = StatusTone.NEUTRAL
        )
        RootState.UNKNOWN -> StatusCard(
            title = if (ui.isLoadingStatus) stringResource(R.string.easy_root_checking) else stringResource(R.string.easy_root_root_status_unknown),
            text = if (ui.isLoadingStatus) stringResource(R.string.easy_root_reading_unit) else stringResource(R.string.easy_root_couldnt_reach_units_adb_yet),
            tone = StatusTone.NEUTRAL,
            isBusy = ui.isLoadingStatus
        )
    }
}

@Composable
private fun CheckCard(ui: EasyRootUiState, vm: EasyRootViewModel) {
    SettingsCard {
        SectionLabel(stringResource(R.string.easy_root_1_can_this_unit_be))
        Note(stringResource(R.string.easy_root_safety_check_only_reads_unit))
        Button(onClick = vm::checkRootability, enabled = !ui.isBusy) {
            Text(if (ui.rootability == null) stringResource(R.string.easy_root_run_check) else stringResource(R.string.easy_root_check_again))
        }
        ui.rootability?.let { r ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                r.checks.forEach { CheckLine(it) }
            }
            if (r.canRoot) {
                Notice(stringResource(R.string.easy_root_ready_root), stringResource(R.string.easy_root_every_check_passed), tone = StatusTone.ACTIVE)
            } else {
                Notice(stringResource(R.string.common_not_ready), r.blocker, tone = StatusTone.WARNING)
            }
        }
    }
}

@Composable
private fun CheckLine(check: EasyRoot.RootCheck) {
    val tone = if (check.passed) StatusTone.ACTIVE else StatusTone.WARNING
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = if (check.passed) Icons.Rounded.CheckCircle else Icons.Rounded.Cancel,
            contentDescription = null,
            tint = tone.color(),
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(check.label, style = MaterialTheme.typography.bodyMedium)
            check.detail?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun InstallCard(ui: EasyRootUiState, vm: EasyRootViewModel) {
    SettingsCard {
        SectionLabel(stringResource(R.string.easy_root_2_install_magisk))
        when {
            ui.needsReboot && ui.rebootProblem == null -> Notice(
                title = stringResource(R.string.easy_root_almost_done_reboot_finish),
                text = ui.successMessage,
                tone = StatusTone.ACTIVE
            ) { Button(onClick = vm::reboot, enabled = ui.step == null) { Text(stringResource(R.string.easy_root_reboot_now)) } }

            ui.step != null -> {
                Note("${ui.step}…", tone = StatusTone.ACTIVE)
                if (ui.log.isNotEmpty()) InstallLog(ui.log)
            }

            ui.isConfirming -> Notice(
                title = stringResource(R.string.easy_root_root_this_head_unit_now),
                text = stringResource(R.string.easy_root_this_takes_minute_or_two),
                steps = listOf(
                    stringResource(R.string.easy_root_download_verify_official_magisk_app),
                    stringResource(R.string.easy_root_back_up_your_current_stock),
                    stringResource(R.string.easy_root_patch_image_magisk_write_back),
                    stringResource(R.string.easy_root_install_magisk_app_then_you)
                )
            ) {
                Button(onClick = vm::install) { Text(stringResource(R.string.easy_root_yes_root)) }
                OutlinedButton(onClick = vm::dismissInstall) { Text(stringResource(R.string.common_cancel)) }
            }

            ui.rootability == null -> Note(stringResource(R.string.easy_root_run_check_above_first))
            !ui.rootability.canRoot -> Note(stringResource(R.string.easy_root_clear_check_above_before_you))
            else -> Button(onClick = vm::askInstall, enabled = !ui.isBusy && ui.rebootProblem == null) { Text(stringResource(R.string.easy_root_root_device)) }
        }
        ui.errorMessage?.let { Notice(stringResource(R.string.easy_root_didnt_work), it, tone = StatusTone.ERROR) }
    }
}

@Composable
private fun RestoreCard(ui: EasyRootUiState, vm: EasyRootViewModel) {
    SettingsCard {
        SectionLabel(stringResource(R.string.easy_root_undo))
        Note(stringResource(R.string.easy_root_stock_boot_backup_saved_unit))
        ui.backupPath?.let { Note(it) }
        if (ui.isConfirmingRestore) {
            Notice(
                title = stringResource(R.string.easy_root_restore_stock_boot_image),
                text = stringResource(R.string.easy_root_this_writes_your_backed_up)
            ) {
                Button(onClick = vm::restore) { Text(stringResource(R.string.easy_root_yes_restore)) }
                OutlinedButton(onClick = vm::dismissRestore) { Text(stringResource(R.string.common_cancel)) }
            }
        } else {
            OutlinedButton(onClick = vm::askRestore, enabled = !ui.isBusy) {
                Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.easy_root_restore_stock_boot))
            }
        }
        ui.restoreMessage?.let { Note(it) }
    }
}

@Composable
private fun InstallLog(log: List<String>) {
    ExpandableSection(title = stringResource(R.string.easy_root_details)) {
        Text(
            text = log.joinToString("\n"),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
