package de.marcely.fytplusplus.ui.features.wifi

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.ui.components.ActionButton
import de.marcely.fytplusplus.ui.components.HelpSection
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.Notice
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.features.Feature
import de.marcely.fytplusplus.ui.features.FeatureCategory
import de.marcely.fytplusplus.ui.features.FeatureState
import de.marcely.fytplusplus.ui.features.FeatureToggle
import de.marcely.fytplusplus.util.str

object WifiBluetoothFeature : Feature {
    override val id = "wifi_bluetooth"
    override val title: String get() = str(R.string.wifi_bluetooth_wi_fi_bluetooth)
    override val description: String get() = str(R.string.wifi_bluetooth_connects_your_hotspot_as_soon)
    override val icon: ImageVector = Icons.Rounded.Wifi
    override val category = FeatureCategory.SYSTEM

    @Composable
    override fun state(): FeatureState {
        val viewModel: WifiBluetoothViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val count = uiState.ssids.size
        val toggle = FeatureToggle(uiState.isEnabled, viewModel::setEnabled)
        return when {
            !uiState.isEnabled -> FeatureState(stringResource(R.string.common_off), toggle = toggle)
            count == 0 -> FeatureState(stringResource(R.string.wifi_bluetooth_add_hotspot), StatusTone.WARNING, toggle)
            else -> FeatureState(pluralStringResource(R.plurals.wifi_bluetooth_hotspots_2, count, count), StatusTone.ACTIVE, toggle)
        }
    }

    @Composable
    override fun Details(isUnlocked: Boolean) {
        val viewModel: WifiBluetoothViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        // Reading the connected network may run a shell command, so only while this is visible.
        LifecycleStartEffect(Unit) {
            viewModel.startWifiWatch()
            onStopOrDispose { viewModel.stopWifiWatch() }
        }

        if (uiState.isEnabled) {
            SettingsCard {
                WifiSsidList(
                    ssids = uiState.ssids,
                    addableSsid = uiState.addableSsid,
                    isNameUnreadable = uiState.isNetworkConnected && uiState.connectedSsid == null,
                    onAdd = viewModel::addSsid,
                    onRemove = viewModel::removeSsid
                )
                if (!uiState.isAccessActive) {
                    Notice(
                        stringResource(R.string.wifi_bluetooth_works_better_access),
                        stringResource(R.string.wifi_bluetooth_without_fyt_plus_plus_cant)
                    )
                }
                ActionButton(
                    text = stringResource(R.string.wifi_bluetooth_connect_now),
                    onClick = viewModel::connectNow,
                    isRunning = uiState.isConnecting,
                    isEnabled = uiState.ssids.isNotEmpty(),
                    status = uiState.connectStatus
                )
            }
        }
        HelpSection(
            stringResource(R.string.wifi_bluetooth_switches_wi_fi_connects_one)
        )
    }
}

@Composable
private fun WifiSsidList(
    ssids: List<String>,
    addableSsid: String?,
    isNameUnreadable: Boolean,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit
) {
    var input by rememberSaveable { mutableStateOf("") }
    val submit = {
        if (input.isNotBlank()) {
            onAdd(input)
            input = ""
        }
    }

    Text(text = stringResource(R.string.wifi_bluetooth_hotspots), style = MaterialTheme.typography.titleSmall)
    if (ssids.isEmpty()) {
        Note(stringResource(R.string.wifi_bluetooth_no_hotspots_added_yet))
    }
    ssids.forEach { ssid ->
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Icon(
                imageVector = Icons.Rounded.Wifi,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(text = ssid, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            IconButton(onClick = { onRemove(ssid) }) {
                Icon(imageVector = Icons.Rounded.Delete, contentDescription = stringResource(R.string.wifi_bluetooth_remove, ssid))
            }
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            label = { Text(stringResource(R.string.wifi_bluetooth_wi_fi_ssid)) },
            placeholder = { Text(stringResource(R.string.wifi_bluetooth_e_g_myhotspot)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(8.dp))
        IconButton(onClick = submit, enabled = input.isNotBlank()) {
            Icon(imageVector = Icons.Rounded.Add, contentDescription = stringResource(R.string.wifi_bluetooth_add_ssid))
        }
    }

    // Keeps the name on the button while it animates away.
    var shownSsid by remember { mutableStateOf("") }
    if (addableSsid != null) shownSsid = addableSsid
    AnimatedVisibility(visible = addableSsid != null) {
        OutlinedButton(onClick = { addableSsid?.let(onAdd) }) {
            Icon(imageVector = Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.wifi_bluetooth_add_current_network, shownSsid))
        }
    }

    if (isNameUnreadable) {
        Note(stringResource(R.string.wifi_bluetooth_wi_fi_connected_reading_name))
    }
}
