package de.marcely.fytplusplus.ui.features.privacy

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.privacy.AgnssMode
import de.marcely.fytplusplus.privacy.Check
import de.marcely.fytplusplus.privacy.FileServerMode
import de.marcely.fytplusplus.privacy.PrivacyVerdict
import de.marcely.fytplusplus.privacy.ProbeMode
import de.marcely.fytplusplus.privacy.Verdict
import de.marcely.fytplusplus.privacy.gnss.StationCatalog
import de.marcely.fytplusplus.ui.components.ActionButton
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.OptionRow
import de.marcely.fytplusplus.ui.components.SectionLabel
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.components.color
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.Privilege
import kotlinx.coroutines.delay
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import de.marcely.fytplusplus.ui.components.Notice
import de.marcely.fytplusplus.ui.components.NoticeCard
import de.marcely.fytplusplus.ui.components.icon

object PrivacyFeature : Feature {
    override val id = "privacy"
    override val title = "Privacy"
    override val description = "What the unit sends out and opens up by itself: GPS assistance, the internet check and file sharing."
    override val icon: ImageVector = Icons.Rounded.Shield
    override val category = FeatureCategory.SYSTEM
    override val requires = Privilege.ROOT

    private const val STATUS_INTERVAL_MS = 15_000L

    @Composable
    override fun KeepFresh() {
        val viewModel: PrivacyViewModel = viewModel()
        LifecycleResumeEffect(Unit) {
            viewModel.refresh()
            onPauseOrDispose { }
        }
    }

    @Composable
    override fun state(): FeatureState {
        val viewModel: PrivacyViewModel = viewModel()
        val ui by viewModel.uiState.collectAsStateWithLifecycle()
        if (ui.agnssMode == AgnssMode.STOCK && ui.probeMode == ProbeMode.STOCK && ui.fileServerMode == FileServerMode.STOCK) {
            return FeatureState("Stock")
        }
        if (ui.device == null) return FeatureState("Reading status...")
        fun Verdict.shown() = if (ui.isApplying) whileApplying() else this
        val own = ui.own ?: return FeatureState("Reading status...")
        val verdicts = listOf(
            PrivacyVerdict.agnss(ui.agnssMode, ui.device, own, ui.nowMillis).shown(),
            PrivacyVerdict.probe(ui.probeMode, ui.device).shown(),
            PrivacyVerdict.fileServer(ui.fileServerMode, ui.device).shown()
        )
        // Stock / Partly / Full: how many of the three are changed. Red if one of them isn't working.
        val changed = listOf(
            ui.agnssMode != AgnssMode.STOCK,
            ui.probeMode != ProbeMode.STOCK,
            ui.fileServerMode != FileServerMode.STOCK
        ).count { it }
        val tone = if (verdicts.any { it.level == Verdict.Level.PROBLEM }) StatusTone.ERROR else StatusTone.ACTIVE
        return FeatureState(if (changed == 3) "Full" else "Partly", tone)
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: PrivacyViewModel = viewModel()
        val ui by viewModel.uiState.collectAsStateWithLifecycle()
        var isPickingCountry by remember { mutableStateOf(false) }

        // "2 min ago" and the daemon's log move on while the details are open.
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(lifecycle) {
            // Not behind other apps: each time runs a script as root.
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    delay(STATUS_INTERVAL_MS)
                    viewModel.refresh()
                }
            }
        }

        val own = ui.own
        fun Verdict.shown() = when {
            ui.device == null && ui.isAccessActive -> Verdict("Reading status...", Verdict.Level.WAITING)
            ui.isApplying -> whileApplying()
            else -> this
        }
        val agnssVerdict = own?.let { PrivacyVerdict.agnss(ui.agnssMode, ui.device, it, ui.nowMillis).shown() }

        // Back to stock is always possible.
        val hasAgnss = ui.device?.serviceExists != false

        SectionLabel("GPS assistance (A-GNSS)")
        SettingsCard {
            agnssVerdict?.let { VerdictNotice(it) }
            Column(modifier = Modifier.selectableGroup()) {
                OptionRow(
                    title = "Stock",
                    description = "Asks a server in China. Often fails in other countries",
                    isSelected = ui.agnssMode == AgnssMode.STOCK,
                    isEnabled = isUnlocked && !ui.isApplying,
                    onClick = { viewModel.setAgnssMode(AgnssMode.STOCK) }
                )
                OptionRow(
                    title = "Off",
                    description = "GPS may be slow on start",
                    isSelected = ui.agnssMode == AgnssMode.OFF,
                    isEnabled = isUnlocked && !ui.isApplying && hasAgnss,
                    onClick = { viewModel.setAgnssMode(AgnssMode.OFF) }
                )
                OptionRow(
                    title = "Own provider",
                    tag = "Recommended",
                    description = "Public station near you",
                    isSelected = ui.agnssMode == AgnssMode.OWN,
                    isEnabled = isUnlocked && !ui.isApplying && hasAgnss,
                    onClick = { viewModel.setAgnssMode(AgnssMode.OWN) }
                )
            }
            if (ui.agnssMode == AgnssMode.OWN) {
                HorizontalDivider()
                CountryRow(
                    label = countryLabel(ui.country, ui.autoCountry),
                    isEnabled = isUnlocked,
                    onClick = { isPickingCountry = true }
                )
            }
        }

        if (agnssVerdict != null && agnssVerdict.checks.isNotEmpty()) {
            SettingsCard {
                agnssVerdict.checks.forEach { CheckRow(it) }
                ActionButton(
                    text = if (ui.agnssMode == AgnssMode.OWN) "Check and update now" else "Check now",
                    onClick = { viewModel.checkNow() },
                    isRunning = ui.isApplying || own.isDownloading,
                    isEnabled = isUnlocked
                )
            }
        }

        SectionLabel("Internet check")
        SettingsCard {
            VerdictNotice(PrivacyVerdict.probe(ui.probeMode, ui.device).shown())
            Column(modifier = Modifier.selectableGroup()) {
                OptionRow(
                    title = "Stock",
                    description = "Huawei and Google",
                    isSelected = ui.probeMode == ProbeMode.STOCK,
                    isEnabled = isUnlocked && !ui.isApplying,
                    onClick = { viewModel.setProbeMode(ProbeMode.STOCK) }
                )
                OptionRow(
                    title = "Google only",
                    tag = "Recommended",
                    description = "Like most phones",
                    isSelected = ui.probeMode == ProbeMode.GOOGLE,
                    isEnabled = isUnlocked && !ui.isApplying,
                    onClick = { viewModel.setProbeMode(ProbeMode.GOOGLE) }
                )
            }
            Note("A change applies from the next time a network connects.")
        }

        SectionLabel("File Manager sharing")
        SettingsCard {
            VerdictNotice(PrivacyVerdict.fileServer(ui.fileServerMode, ui.device).shown())
            Column(modifier = Modifier.selectableGroup()) {
                OptionRow(
                    title = "Stock",
                    description = "Anyone on the same Wi-Fi, no password",
                    isSelected = ui.fileServerMode == FileServerMode.STOCK,
                    isEnabled = isUnlocked && !ui.isApplying,
                    onClick = { viewModel.setFileServerMode(FileServerMode.STOCK) }
                )
                OptionRow(
                    title = "Block",
                    tag = "Recommended",
                    description = "Only this unit",
                    isSelected = ui.fileServerMode == FileServerMode.BLOCK,
                    isEnabled = isUnlocked && !ui.isApplying,
                    onClick = { viewModel.setFileServerMode(FileServerMode.BLOCK) }
                )
            }
        }

        ui.applyProblem?.let { NoticeCard("Couldn't apply everything", it, tone = StatusTone.ERROR) }
        ui.device?.let { device ->
            if (ui.agnssMode != AgnssMode.STOCK || ui.probeMode != ProbeMode.STOCK || ui.fileServerMode != FileServerMode.STOCK) {
                Note(
                    when {
                        device.hasBootScript -> "Applied at every boot by the root manager, before FYT++ starts."
                        device.canUseBootScripts -> "Not yet saved for the next boot: tap Check now."
                        else -> "Applied again whenever FYT++ starts (the root manager has no boot scripts)."
                    }
                )
            }
        }

        HelpSection(
            "GPS assistance" to
                "To find its position, the GPS chip needs the orbit of each satellite. Reading it from the satellites " +
                "takes 30 seconds or more each, so units get it from a server.\n\n" +
                "The firmware asks Rx Networks in China, but waits only 0.1 s for an answer that takes about 0.3 s. So " +
                "it never gets it and asks again every second.",
            "Own provider" to
                "A firewall rule sends these requests to FYT++ on the unit instead. It answers at once with orbits " +
                "that public stations received in the last hour. They are published by BKG, Germany's federal agency " +
                "for cartography and geodesy.\n\n" +
                "The station doesn't have to be close: stations in your region see the same satellites. Nothing about " +
                "the unit or its position is sent. If FYT++ isn't running, GPS works without assistance.",
            "Internet check" to
                "Android asks a server whether a network really has internet. This firmware adds a Huawei server to " +
                "Google's. \"Google only\" removes it.",
            "File Manager sharing" to
                "The DUDU File Manager can share the unit's files over Wi-Fi (port 4571). Anyone on the same network " +
                "can then download, upload and delete files, without a password. \"Block\" refuses every connection " +
                "from outside the unit.",
            "Going back" to "Stock undoes every change."
        )

        if (isPickingCountry) {
            CountryDialog(
                selected = ui.country,
                autoCountry = ui.autoCountry,
                onSelect = {
                    viewModel.setCountry(it)
                    isPickingCountry = false
                },
                onDismiss = { isPickingCountry = false }
            )
        }
    }

    private fun countryLabel(country: String?, auto: StationCatalog.Country?): String = when (country) {
        null -> auto?.let { "${it.flag} ${it.displayName} (automatic)" } ?: "Automatic"
        StationCatalog.WORLDWIDE -> "Worldwide"
        else -> StationCatalog.byIso3(country)?.let { "${it.flag} ${it.displayName}" } ?: country
    }
}

@Composable
private fun VerdictNotice(verdict: Verdict) {
    val tone = when (verdict.level) {
        Verdict.Level.WORKING -> StatusTone.ACTIVE
        Verdict.Level.PROBLEM -> StatusTone.ERROR
        Verdict.Level.WAITING, Verdict.Level.NEUTRAL -> StatusTone.NEUTRAL
    }
    Notice(
        title = verdict.headline,
        text = verdict.detail,
        tone = tone,
        icon = if (verdict.level == Verdict.Level.WAITING) Icons.Rounded.Schedule else tone.icon
    )
}

@Composable
private fun CheckRow(check: Check) {
    val (icon, color) = when (check.state) {
        Check.State.OK -> Icons.Rounded.CheckCircle to StatusTone.ACTIVE.color()
        Check.State.PROBLEM -> Icons.Rounded.ErrorOutline to StatusTone.ERROR.color()
        Check.State.WAITING -> Icons.Rounded.Schedule to StatusTone.NEUTRAL.color()
    }
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp).padding(top = 2.dp))
        Spacer(modifier = Modifier.width(12.dp))
        Column {
            Text(check.title, style = MaterialTheme.typography.titleSmall)
            Text(check.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun CountryRow(label: String, isEnabled: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = isEnabled, onClick = onClick)
            .alpha(if (isEnabled) 1f else 0.38f)
            .heightIn(min = 56.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Rounded.Public, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text("Stations in", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(label, style = MaterialTheme.typography.titleSmall)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = "Choose", tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CountryDialog(
    selected: String?,
    autoCountry: StationCatalog.Country?,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    val byRegion = remember {
        StationCatalog.COUNTRIES.groupBy { it.region }.mapValues { (_, list) -> list.sortedBy { it.displayName } }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Stations in") },
        text = {
            LazyColumn(modifier = Modifier.heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                item {
                    OptionRow(
                        title = "Automatic",
                        description = autoCountry?.let { "Where the unit is: ${it.flag} ${it.displayName}" },
                        isSelected = selected == null,
                        onClick = { onSelect(null) }
                    )
                }
                StationCatalog.Region.entries.forEach { region ->
                    val countries = byRegion[region].orEmpty()
                    if (countries.isEmpty()) return@forEach
                    item { SectionLabel(region.title) }
                    items(countries, key = { it.iso3 }) { country ->
                        OptionRow(
                            title = "${country.flag} ${country.displayName}",
                            isSelected = selected == country.iso3,
                            onClick = { onSelect(country.iso3) }
                        )
                    }
                }
                item { SectionLabel("Other") }
                item {
                    OptionRow(
                        title = "Worldwide",
                        description = "All stations merged. Up to 1.5 MB per hour, so only if no country fits.",
                        isSelected = selected == StationCatalog.WORLDWIDE,
                        onClick = { onSelect(StationCatalog.WORLDWIDE) }
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}
