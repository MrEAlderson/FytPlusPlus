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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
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

object WifiBluetoothFeature : Feature {
    override val id = "wifi_bluetooth"
    override val title = "Wi-Fi with Bluetooth"
    override val description = "Connects to your hotspot as soon as a phone connects via Bluetooth."
    override val icon: ImageVector = Icons.Rounded.Wifi
    override val category = FeatureCategory.SYSTEM

    @Composable
    override fun state(): FeatureState {
        val viewModel: WifiBluetoothViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val count = uiState.ssids.size
        val toggle = FeatureToggle(uiState.isEnabled, viewModel::setEnabled)
        return when {
            !uiState.isEnabled -> FeatureState("Off", toggle = toggle)
            count == 0 -> FeatureState("Add a hotspot", StatusTone.WARNING, toggle)
            else -> FeatureState(if (count == 1) "On, 1 hotspot" else "On, $count hotspots", StatusTone.ACTIVE, toggle)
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
                        "Works better with access",
                        "Without it, FYT++ can't switch Wi-Fi on and finds your hotspot later. Set it up in Settings > Access."
                    )
                }
                ActionButton(
                    text = "Connect now",
                    onClick = viewModel::connectNow,
                    isRunning = uiState.isConnecting,
                    isEnabled = uiState.ssids.isNotEmpty(),
                    status = uiState.connectStatus
                )
            }
        }
        HelpSection(
            "Switches Wi-Fi on and connects to one of your hotspots. Also speeds up the reconnect after ACC ON.\n\n" +
                "Connect to each hotspot once by hand, so that it is saved in Android's Wi-Fi settings.\n\n" +
                "Android alone looks for networks only every 20 to 160 seconds. With access, FYT++ doesn't have to wait " +
                "for that. If Android keeps ignoring a visible hotspot after failed attempts, FYT++ resets Wi-Fi once."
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

    Text(text = "Hotspots", style = MaterialTheme.typography.titleSmall)
    if (ssids.isEmpty()) {
        Note("No hotspots added yet.")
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
                Icon(imageVector = Icons.Rounded.Delete, contentDescription = "Remove $ssid")
            }
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            label = { Text("Wi-Fi SSID") },
            placeholder = { Text("e.g. MyHotspot") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(8.dp))
        IconButton(onClick = submit, enabled = input.isNotBlank()) {
            Icon(imageVector = Icons.Rounded.Add, contentDescription = "Add SSID")
        }
    }

    // Keeps the name on the button while it animates away.
    var shownSsid by remember { mutableStateOf("") }
    if (addableSsid != null) shownSsid = addableSsid
    AnimatedVisibility(visible = addableSsid != null) {
        OutlinedButton(onClick = { addableSsid?.let(onAdd) }) {
            Icon(imageVector = Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Add current network \"$shownSsid\"")
        }
    }

    if (isNameUnreadable) {
        Note("Wi-Fi is connected. Reading its name needs access (Settings > Access).")
    }
}
