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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.R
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
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.delay
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import de.marcely.fytplusplus.ui.components.Notice
import de.marcely.fytplusplus.ui.components.NoticeCard
import de.marcely.fytplusplus.ui.components.icon

object PrivacyFeature : Feature {
    override val id = "privacy"
    override val title: String get() = str(R.string.privacy_privacy)
    override val description: String get() = str(R.string.privacy_what_unit_sends_out_opens)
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
            return FeatureState(stringResource(R.string.common_stock))
        }
        if (ui.device == null) return FeatureState(stringResource(R.string.privacy_reading_status))
        fun Verdict.shown() = if (ui.isApplying) whileApplying() else this
        val own = ui.own ?: return FeatureState(stringResource(R.string.privacy_reading_status))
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
        return FeatureState(if (changed == 3) stringResource(R.string.privacy_full) else stringResource(R.string.privacy_partly), tone)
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
            ui.device == null && ui.isAccessActive -> Verdict(str(R.string.privacy_reading_status), Verdict.Level.WAITING)
            ui.isApplying -> whileApplying()
            else -> this
        }
        val agnssVerdict = own?.let { PrivacyVerdict.agnss(ui.agnssMode, ui.device, it, ui.nowMillis).shown() }

        // Back to stock is always possible.
        val hasAgnss = ui.device?.serviceExists != false

        SectionLabel(stringResource(R.string.privacy_gps_assistance_gnss))
        SettingsCard {
            agnssVerdict?.let { VerdictNotice(it) }
            Column(modifier = Modifier.selectableGroup()) {
                OptionRow(
                    title = stringResource(R.string.common_stock),
                    description = stringResource(R.string.privacy_asks_server_china_often_fails),
                    isSelected = ui.agnssMode == AgnssMode.STOCK,
                    isEnabled = isUnlocked && !ui.isApplying,
                    onClick = { viewModel.setAgnssMode(AgnssMode.STOCK) }
                )
                OptionRow(
                    title = stringResource(R.string.common_off),
                    description = stringResource(R.string.privacy_gps_may_be_slow_start),
                    isSelected = ui.agnssMode == AgnssMode.OFF,
                    isEnabled = isUnlocked && !ui.isApplying && hasAgnss,
                    onClick = { viewModel.setAgnssMode(AgnssMode.OFF) }
                )
                OptionRow(
                    title = stringResource(R.string.common_own_provider),
                    tag = stringResource(R.string.common_recommended),
                    description = stringResource(R.string.privacy_public_station_near_you),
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
                    text = if (ui.agnssMode == AgnssMode.OWN) stringResource(R.string.privacy_check_update_now) else stringResource(R.string.privacy_check_now),
                    onClick = { viewModel.checkNow() },
                    isRunning = ui.isApplying || own.isDownloading,
                    isEnabled = isUnlocked
                )
            }
        }

        SectionLabel(stringResource(R.string.privacy_internet_check))
        SettingsCard {
            VerdictNotice(PrivacyVerdict.probe(ui.probeMode, ui.device).shown())
            Column(modifier = Modifier.selectableGroup()) {
                OptionRow(
                    title = stringResource(R.string.common_stock),
                    description = stringResource(R.string.privacy_huawei_google),
                    isSelected = ui.probeMode == ProbeMode.STOCK,
                    isEnabled = isUnlocked && !ui.isApplying,
                    onClick = { viewModel.setProbeMode(ProbeMode.STOCK) }
                )
                OptionRow(
                    title = stringResource(R.string.common_google_only),
                    tag = stringResource(R.string.common_recommended),
                    description = stringResource(R.string.privacy_like_most_phones),
                    isSelected = ui.probeMode == ProbeMode.GOOGLE,
                    isEnabled = isUnlocked && !ui.isApplying,
                    onClick = { viewModel.setProbeMode(ProbeMode.GOOGLE) }
                )
            }
            Note(stringResource(R.string.privacy_change_applies_from_next_time))
        }

        SectionLabel(stringResource(R.string.privacy_file_manager_sharing))
        SettingsCard {
            VerdictNotice(PrivacyVerdict.fileServer(ui.fileServerMode, ui.device).shown())
            Column(modifier = Modifier.selectableGroup()) {
                OptionRow(
                    title = stringResource(R.string.common_stock),
                    description = stringResource(R.string.privacy_anyone_same_wi_fi_no),
                    isSelected = ui.fileServerMode == FileServerMode.STOCK,
                    isEnabled = isUnlocked && !ui.isApplying,
                    onClick = { viewModel.setFileServerMode(FileServerMode.STOCK) }
                )
                OptionRow(
                    title = stringResource(R.string.common_block),
                    tag = stringResource(R.string.common_recommended),
                    description = stringResource(R.string.privacy_only_this_unit),
                    isSelected = ui.fileServerMode == FileServerMode.BLOCK,
                    isEnabled = isUnlocked && !ui.isApplying,
                    onClick = { viewModel.setFileServerMode(FileServerMode.BLOCK) }
                )
            }
        }

        ui.applyProblem?.let { NoticeCard(stringResource(R.string.privacy_couldnt_apply_everything), it, tone = StatusTone.ERROR) }
        ui.device?.let { device ->
            if (ui.agnssMode != AgnssMode.STOCK || ui.probeMode != ProbeMode.STOCK || ui.fileServerMode != FileServerMode.STOCK) {
                Note(
                    when {
                        device.hasBootScript -> stringResource(R.string.privacy_applied_at_every_boot_by)
                        device.canUseBootScripts -> stringResource(R.string.privacy_not_yet_saved_next_boot)
                        else -> stringResource(R.string.privacy_applied_again_whenever_fyt_plus)
                    }
                )
            }
        }

        HelpSection(
            stringResource(R.string.privacy_gps_assistance) to
                stringResource(R.string.privacy_find_position_gps_chip_needs),
            stringResource(R.string.common_own_provider) to
                stringResource(R.string.privacy_firewall_rule_sends_these_requests),
            stringResource(R.string.privacy_internet_check) to
                stringResource(R.string.privacy_android_asks_server_whether_network),
            stringResource(R.string.privacy_file_manager_sharing) to
                stringResource(R.string.privacy_dudu_file_manager_can_share),
            stringResource(R.string.privacy_going_back) to stringResource(R.string.privacy_stock_undoes_every_change)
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
        null -> auto?.let { str(R.string.privacy_automatic, it.flag, it.displayName) } ?: str(R.string.common_automatic)
        StationCatalog.WORLDWIDE -> str(R.string.privacy_worldwide)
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
            Text(stringResource(R.string.privacy_stations), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(label, style = MaterialTheme.typography.titleSmall)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = stringResource(R.string.privacy_choose), tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
        title = { Text(stringResource(R.string.privacy_stations)) },
        text = {
            LazyColumn(modifier = Modifier.heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                item {
                    OptionRow(
                        title = stringResource(R.string.common_automatic),
                        description = autoCountry?.let { stringResource(R.string.privacy_where_unit, it.flag, it.displayName) },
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
                item { SectionLabel(stringResource(R.string.privacy_other)) }
                item {
                    OptionRow(
                        title = stringResource(R.string.privacy_worldwide),
                        description = stringResource(R.string.privacy_all_stations_merged_up_1),
                        isSelected = selected == StationCatalog.WORLDWIDE,
                        onClick = { onSelect(StationCatalog.WORLDWIDE) }
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) } }
    )
}
