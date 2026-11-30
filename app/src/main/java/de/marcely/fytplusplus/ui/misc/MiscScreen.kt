package de.marcely.fytplusplus.ui.misc

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.BrightnessMedium
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.ui.theme.AppThemeMode
import de.marcely.fytplusplus.ui.theme.FytPlusPlusTheme
import de.marcely.fytplusplus.util.CarLinkDisableManager
import de.marcely.fytplusplus.util.SleepCleanupExemption

@Composable
fun MiscScreen(
    viewModel: MiscViewModel = viewModel(),
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    // The exemption can change outside the app (firmware, DUDU settings, another tool):
    // re-read the real value whenever this tab comes to the foreground.
    LifecycleResumeEffect(Unit) {
        viewModel.refreshKeepAliveStatus()
        viewModel.refreshCarLinkStatus()
        viewModel.refreshExtraDimMode()
        onPauseOrDispose { }
    }

    MiscScreenContent(
        uiState = uiState,
        onThemeModeSelected = viewModel::setThemeMode,
        onWifiWithBluetoothEnabledChanged = viewModel::setWifiWithBluetoothEnabled,
        onWifiWithBluetoothSsidChanged = viewModel::setWifiWithBluetoothSsid,
        onConnectWifiNow = viewModel::connectWifiNow,
        onCarLinkDisabledChanged = viewModel::setCarLinkDisabled,
        onExtraDimModeSelected = viewModel::setExtraDimMode,
        onResyncExtraDimNow = viewModel::resyncExtraDimNow,
        onKeepAliveDuringSleepChanged = viewModel::setKeepAliveDuringSleep,
        modifier = modifier
    )
}

@Composable
fun MiscScreenContent(
    uiState: MiscUiState,
    onThemeModeSelected: (AppThemeMode) -> Unit,
    onWifiWithBluetoothEnabledChanged: (Boolean) -> Unit = {},
    onWifiWithBluetoothSsidChanged: (String) -> Unit = {},
    onConnectWifiNow: () -> Unit = {},
    onCarLinkDisabledChanged: (Boolean) -> Unit = {},
    onExtraDimModeSelected: (ExtraDimMode) -> Unit = {},
    onResyncExtraDimNow: () -> Unit = {},
    onKeepAliveDuringSleepChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "Miscellaneous Settings",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground
        )

        // Appearance Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(bottom = 12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Palette,
                        contentDescription = "Appearance",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(end = 8.dp)
                    )
                    Column {
                        Text(
                            text = "Appearance",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Choose your preferred application theme",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                AppThemeOption.entries.forEach { option ->
                    ThemeOptionRow(
                        title = option.title,
                        subtitle = option.subtitle,
                        icon = option.icon,
                        isSelected = uiState.themeMode == option.mode,
                        onSelect = { onThemeModeSelected(option.mode) }
                    )
                }
            }
        }

        // WiFi with Bluetooth Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bluetooth,
                        contentDescription = "Wi-Fi with Bluetooth",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(end = 8.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Wi-Fi with Bluetooth",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Switch Wi-Fi on and connect to your hotspot as soon as a phone connects via Bluetooth. Also speeds up the reconnect after ACC ON.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = uiState.isWifiWithBluetoothEnabled,
                        onCheckedChange = onWifiWithBluetoothEnabledChanged
                    )
                }

                AnimatedVisibility(visible = uiState.isWifiWithBluetoothEnabled) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp)
                    ) {
                        OutlinedTextField(
                            value = uiState.wifiWithBluetoothSsid,
                            onValueChange = onWifiWithBluetoothSsidChanged,
                            label = { Text("Wi-Fi SSID") },
                            placeholder = { Text("e.g. MyHotspot") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Wifi,
                                    contentDescription = null
                                )
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "The hotspot must be saved in Android's Wi-Fi settings: connect to it once by hand. " +
                                "FYT++ then scans with shell rights, which Android does not throttle, so it doesn't wait for Android's 20-160 s scan cycle. " +
                                "If Android keeps ignoring the visible hotspot (a temporary block after failed attempts), FYT++ resets Wi-Fi once.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (!uiState.isAccessActive) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Without access (Access tab) FYT++ can't switch Wi-Fi on or scan unthrottled.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.error
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(
                                onClick = onConnectWifiNow,
                                enabled = uiState.wifiWithBluetoothSsid.isNotBlank() && !uiState.isWifiFastConnectRunning
                            ) {
                                Text("Connect now")
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            if (uiState.isWifiFastConnectRunning) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            }
                        }

                        uiState.wifiFastConnectStatus?.let { status ->
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = status,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // CarLink Control Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                val isEnabled = uiState.isCarLinkInstalled
                val alpha = if (isEnabled) 1f else 0.38f

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .let {
                            if (isEnabled && !uiState.isCarLinkLoading) {
                                it.clickable {
                                    onCarLinkDisabledChanged(!uiState.isCarLinkDisabled)
                                }
                            } else {
                                it
                            }
                        }
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Android,
                        contentDescription = "CarLink",
                        tint = if (isEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha),
                        modifier = Modifier.padding(end = 8.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Disable CarLink",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha)
                        )
                        Text(
                            text = "Stops the unit from offering wireless Android Auto and CarPlay, which makes your phone show \"Connecting to Android Auto\". " +
                                "CarLink is disabled and stopped; if the firmware keeps starting it, it's uninstalled for this user. Switch this off to get it back.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    if (uiState.isCarLinkLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                    } else {
                        Switch(
                            checked = uiState.isCarLinkDisabled,
                            onCheckedChange = onCarLinkDisabledChanged,
                            enabled = isEnabled
                        )
                    }
                }

                if (!uiState.isCarLinkInstalled) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "CarLink (com.syu.carlink) is not installed on this device",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Medium
                    )
                }

                uiState.carLinkStatus?.takeIf { it.isPresent }?.let { status ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = carLinkStatusText(status),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (status.isDisabled && status.isRunning == true) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                uiState.carLinkMessage?.let { message ->
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = message,
                        fontSize = 12.sp,
                        color = if (uiState.isCarLinkMessageError) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.primary
                    )
                }

                if (uiState.isCarLinkDisabled) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Notification still there? 1. Restart the unit once (a real reboot). " +
                            "2. Your phone remembers that this car offers Android Auto: remove the car in the phone's " +
                            "Android Auto settings (Previously connected cars), unpair it in the Bluetooth settings and pair it again.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        ExtraDimCard(
            uiState = uiState,
            onModeSelected = onExtraDimModeSelected,
            onResyncNow = onResyncExtraDimNow
        )

        KeepAliveDuringSleepCard(
            uiState = uiState,
            onCheckedChange = onKeepAliveDuringSleepChanged
        )
    }
}

private fun carLinkStatusText(status: CarLinkDisableManager.Status): String {
    val app = when {
        status.isRemoved -> "uninstalled for this user"
        status.isPackageDisabled -> "disabled"
        else -> "enabled"
    }
    val process = when (status.isRunning) {
        true -> "running"
        false -> "not running"
        null -> "unknown (needs access)"
    }
    return "App: $app | Process: $process"
}

private fun extraDimModeDescription(mode: ExtraDimMode): String = when (mode) {
    ExtraDimMode.OFF -> "Android's default. Extra Dim is kept across reboots and nothing is corrected."
    ExtraDimMode.BASIC ->
        "Extra Dim is no longer kept on after a reboot. This only changes one system setting and runs nothing in the " +
            "background. It may not be enough: it doesn't help after ACC off/on (sleep), where the display itself loses the dimming."
    ExtraDimMode.ADVANCED ->
        "Basic, plus: after every ACC ON or boot, FYT++ sends the current Extra Dim state to the display again (4 s after " +
            "it comes on, with a change too small to see). Also fixes a mismatch after sleep and works with apps that switch Extra Dim by time of day."
}

@Composable
private fun ExtraDimCard(
    uiState: MiscUiState,
    onModeSelected: (ExtraDimMode) -> Unit,
    onResyncNow: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.BrightnessMedium,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(end = 8.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Fix: Extra Dim Desync",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "For when the Extra Dim setting says on while the screen stays bright, or off while it stays dim.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (uiState.isExtraDimModeLoading) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            val canChange = uiState.isAccessActive && !uiState.isExtraDimModeLoading
            Column(modifier = Modifier.selectableGroup()) {
                ExtraDimMode.entries.forEach { mode ->
                    val isSelected = uiState.extraDimMode == mode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .selectable(
                                selected = isSelected,
                                enabled = canChange,
                                role = Role.RadioButton,
                                onClick = { onModeSelected(mode) }
                            )
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = isSelected, onClick = null, enabled = canChange)
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = mode.title,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = extraDimModeDescription(mode),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            if (!uiState.isAccessActive) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Needs Root, Shizuku or ADB (Access tab).",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.error
                )
            }

            uiState.extraDimMessage?.let { message ->
                Spacer(modifier = Modifier.height(4.dp))
                Text(text = message, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
            }

            AnimatedVisibility(visible = uiState.extraDimMode == ExtraDimMode.ADVANCED) {
                Column(modifier = Modifier.padding(top = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            onClick = onResyncNow,
                            enabled = !uiState.isExtraDimResyncRunning
                        ) {
                            Text("Re-apply now")
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        if (uiState.isExtraDimResyncRunning) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        }
                    }

                    uiState.extraDimResyncStatus?.let { status ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = status,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun KeepAliveDuringSleepCard(
    uiState: MiscUiState,
    onCheckedChange: (Boolean) -> Unit
) {
    val status = uiState.keepAliveStatus
    // The switch shows the firmware's actual state. Unknown or unsupported states are never shown as "on".
    val isChecked = status?.isExempt == true
    val canToggle = uiState.isAccessActive &&
        !uiState.isKeepAliveLoading &&
        status != null &&
        status.isAvailable != false &&
        status.isExempt != null
    val alpha = if (canToggle) 1f else 0.6f

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .let { if (canToggle) it.clickable { onCheckedChange(!isChecked) } else it }
            ) {
                Icon(
                    imageVector = Icons.Rounded.Bedtime,
                    contentDescription = "Keep alive during sleep",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(end = 8.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Keep FYT++ alive during sleep",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha)
                    )
                    Text(
                        text = "Adds FYT++ to the firmware's sleep cleanup exemption list (persist.lsec.appid_ignore). " +
                            "Without it, the unit may force-stop FYT++ when the car is switched off; then ACC ON auto-start " +
                            "and Wi-Fi with Bluetooth stop working until the app is opened again. Requires root.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                if (uiState.isKeepAliveLoading) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                } else {
                    Switch(
                        checked = isChecked,
                        onCheckedChange = onCheckedChange,
                        enabled = canToggle
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = keepAliveStatusText(uiState),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (uiState.isKeepAliveRequested && status?.isExempt == false) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "You enabled this, but the entry is currently missing. FYT++ re-adds it on the next app start, boot or ACC ON while Root access is active.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.error
                )
            }

            uiState.keepAliveMessage?.let { message ->
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = message,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

private fun keepAliveStatusText(uiState: MiscUiState): String {
    val status = uiState.keepAliveStatus ?: return "Reading firmware state..."
    if (status.isAvailable == false) {
        return "This firmware has no sleep cleanup list, so this setting is not needed."
    }
    if (status.isExempt == null) {
        return if (uiState.isAccessActive) {
            "Current state could not be read (unexpected format of ${SleepCleanupExemption.PROP_EXEMPT_LIST})."
        } else {
            "Current state unknown: grant access in the Access tab to read it."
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

private enum class AppThemeOption(
    val mode: AppThemeMode,
    val title: String,
    val subtitle: String,
    val icon: ImageVector
) {
    SYSTEM(
        mode = AppThemeMode.SYSTEM,
        title = "System default",
        subtitle = "Follow system theme settings",
        icon = Icons.Rounded.BrightnessAuto
    ),
    LIGHT(
        mode = AppThemeMode.LIGHT,
        title = "Light theme",
        subtitle = "Always use light mode",
        icon = Icons.Rounded.LightMode
    ),
    DARK(
        mode = AppThemeMode.DARK,
        title = "Dark theme",
        subtitle = "Always use dark mode",
        icon = Icons.Rounded.DarkMode
    )
}

@Composable
private fun ThemeOptionRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    isSelected: Boolean,
    onSelect: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onSelect() }
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(
            selected = isSelected,
            onClick = onSelect
        )
        Spacer(modifier = Modifier.width(8.dp))
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
fun MiscScreenPreview() {
    FytPlusPlusTheme {
        MiscScreenContent(
            uiState = MiscUiState(
                themeMode = AppThemeMode.SYSTEM,
                isWifiWithBluetoothEnabled = true,
                wifiWithBluetoothSsid = "MyCarHotspot"
            ),
            onThemeModeSelected = {}
        )
    }
}
