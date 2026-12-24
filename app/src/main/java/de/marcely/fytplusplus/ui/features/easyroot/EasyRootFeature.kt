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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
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

/**
 * One-button Magisk root for FYT units, on the unit itself. The heavy lifting and all the safety are in
 * [EasyRoot]; this is the page under Settings > Developer. It needs no access mode of its own — it reaches
 * the unit's adb directly — so it stays usable before any access is set up.
 */
object EasyRootFeature : Feature {
    override val id = "easy_root"
    override val title = "Easy Root"
    override val description =
        "Roots this FYT head unit with Magisk, with no PC. It patches the unit's own boot image, backs the " +
            "stock one up first, and never touches a unit it isn't sure about."
    override val icon: ImageVector = Icons.Rounded.Security
    override val category = FeatureCategory.DEVELOPER
    override val requires = Privilege.NONE
    override val isSubpage = true

    @Composable
    override fun state(): FeatureState {
        val vm: EasyRootViewModel = viewModel()
        val ui by vm.uiState.collectAsStateWithLifecycle()
        return when (ui.status) {
            RootState.ROOTED -> FeatureState("Rooted", StatusTone.ACTIVE)
            RootState.NOT_ROOTED -> FeatureState("Not rooted")
            RootState.UNKNOWN -> FeatureState("Open to check")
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

        StatusTop(ui)
        if (ui.status != RootState.ROOTED) {
            CheckCard(ui, vm)
            InstallCard(ui, vm)
        }
        if (ui.backupPath != null) RestoreCard(ui, vm)
        HelpSection(
            "How it works: Easy Root downloads the official Magisk app (so it's always the current version, never a " +
                "stale bundled one), checks it is really signed by Magisk, then reads the boot image already on your " +
                "unit, has Magisk patch that exact image, and writes it back to the same slot. Because the patch is " +
                "built from your own firmware, it can't be the \"wrong version\" that causes a root bootloop. The unit " +
                "needs internet the first time; the verified download is kept for later.\n\n" +
                "What it protects: before writing anything it saves your stock boot image to the unit and to internal " +
                "storage (/sdcard/FytPlusPlus), and it refuses to flash if that backup didn't work. The patched image " +
                "is checked to be a real boot image first. Only the active slot is changed; the other slot keeps its " +
                "stock boot.\n\n" +
                "If a boot ever hangs: hold \"volume down\" on the steering wheel right as the DUDU logo appears to get " +
                "into Magisk's safe mode, or come back here and use \"Restore stock boot\".\n\n" +
                "After rooting: install updates from a USB stick, not the in-app updater — the updater can bootloop a " +
                "rooted unit. You will need to root again after every firmware update.",
            title = "What it does, and the safety net"
        )
    }
}

@Composable
private fun StatusTop(ui: EasyRootUiState) {
    when (ui.status) {
        RootState.ROOTED -> StatusCard(
            title = "This head unit is rooted",
            text = "Magisk" + (ui.magiskVersion?.let { " $it" } ?: "") + " is installed. There's nothing to do here.",
            tone = StatusTone.ACTIVE
        )
        RootState.NOT_ROOTED -> StatusCard(
            title = "Not rooted yet",
            text = "Run the safety check, then install Magisk. A backup is made before anything is written.",
            tone = StatusTone.NEUTRAL
        )
        RootState.UNKNOWN -> StatusCard(
            title = if (ui.isLoadingStatus) "Checking…" else "Root status unknown",
            text = if (ui.isLoadingStatus) "Reading the unit." else "Couldn't reach the unit's adb yet. Run the check below.",
            tone = StatusTone.NEUTRAL,
            isBusy = ui.isLoadingStatus
        )
    }
}

@Composable
private fun CheckCard(ui: EasyRootUiState, vm: EasyRootViewModel) {
    SettingsCard {
        SectionLabel("1. Can this unit be rooted?")
        Note("A safety check. It only reads the unit and changes nothing.")
        Button(onClick = vm::checkRootability, enabled = !ui.isBusy) {
            Text(if (ui.rootability == null) "Run check" else "Check again")
        }
        ui.rootability?.let { r ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                r.checks.forEach { CheckLine(it) }
            }
            if (r.canRoot) {
                Notice("Ready to root", "Every check passed.", tone = StatusTone.ACTIVE)
            } else {
                Notice("Not ready", r.blocker, tone = StatusTone.WARNING)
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
        SectionLabel("2. Install Magisk")
        when {
            ui.needsReboot -> Notice(
                title = "Almost done — reboot to finish",
                text = ui.successMessage,
                tone = StatusTone.ACTIVE
            ) { Button(onClick = vm::reboot, enabled = ui.step == null) { Text("Reboot now") } }

            ui.step != null -> {
                Note("${ui.step}…", tone = StatusTone.ACTIVE)
                if (ui.log.isNotEmpty()) InstallLog(ui.log)
            }

            ui.isConfirming -> Notice(
                title = "Root this head unit now?",
                text = "This takes a minute or two, and needs the unit online to fetch Magisk. Don't switch the " +
                    "car off while it runs.",
                steps = listOf(
                    "Download and verify the official Magisk app.",
                    "Back up your current (stock) boot image to the unit.",
                    "Patch that image with Magisk and write it back.",
                    "Install the Magisk app, then you reboot."
                )
            ) {
                Button(onClick = vm::install) { Text("Yes, root it") }
                OutlinedButton(onClick = vm::dismissInstall) { Text("Cancel") }
            }

            ui.rootability == null -> Note("Run the check above first.")
            !ui.rootability.canRoot -> Note("Clear the check above before you can root.")
            else -> Button(onClick = vm::askInstall, enabled = !ui.isBusy) { Text("Root device") }
        }
        ui.errorMessage?.let { Notice("It didn't work", it, tone = StatusTone.ERROR) }
    }
}

@Composable
private fun RestoreCard(ui: EasyRootUiState, vm: EasyRootViewModel) {
    SettingsCard {
        SectionLabel("Undo")
        Note("A stock boot backup is saved on the unit, so you can put things back if a boot ever fails.")
        ui.backupPath?.let { Note(it) }
        if (ui.isConfirmingRestore) {
            Notice(
                title = "Restore the stock boot image?",
                text = "This writes your backed-up stock boot back and removes Magisk after a reboot."
            ) {
                Button(onClick = vm::restore) { Text("Yes, restore") }
                OutlinedButton(onClick = vm::dismissRestore) { Text("Cancel") }
            }
        } else {
            OutlinedButton(onClick = vm::askRestore, enabled = !ui.isBusy) {
                Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Restore stock boot")
            }
        }
        ui.restoreMessage?.let { Note(it) }
    }
}

@Composable
private fun InstallLog(log: List<String>) {
    ExpandableSection(title = "Details") {
        Text(
            text = log.joinToString("\n"),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
