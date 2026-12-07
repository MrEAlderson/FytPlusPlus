package de.marcely.fytplusplus.ui.misc

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.marcely.fytplusplus.assistant.AssistantApp
import de.marcely.fytplusplus.assistant.ButtonRoute
import de.marcely.fytplusplus.ui.common.rememberAppIconBitmap

@Composable
fun AssistantButtonCard(
    uiState: AssistantButtonUiState,
    onEnabledChanged: (Boolean) -> Unit,
    onAppSelected: (AssistantApp) -> Unit,
    onScreenFlashHiddenChanged: (Boolean) -> Unit
) {
    val context = LocalContext.current
    var isPickerShown by rememberSaveable { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Mic,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(end = 8.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Fix: Broken Assistant Button",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Hint("For when the assistant button always asks which app to use, or doesn't open your assistant properly.")
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(checked = uiState.isEnabled, onCheckedChange = onEnabledChanged)
            }

            AnimatedVisibility(visible = uiState.isEnabled) {
                Column(modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        uiState.selected?.let {
                            AssistantIcon(it.packageName)
                            Spacer(modifier = Modifier.width(12.dp))
                        }
                        Text(
                            text = uiState.selected?.label ?: "No assistant chosen",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(onClick = { isPickerShown = true }) {
                            Text("Choose assistant")
                        }
                    }

                    val selected = uiState.selected ?: return@Column
                    Spacer(modifier = Modifier.height(8.dp))

                    if (!selected.hasOverlay) {
                        Hint("${selected.label} has no assistant overlay, so it opens full screen.")
                    } else if (uiState.needsSystemAssistant) {
                        Hint(
                            "${selected.label} only shows its overlay as Android's digital assistant. " +
                                "FYT++ sets that with Root, Shizuku or ADB; otherwise choose it yourself.",
                            isWarning = true
                        )
                        TextButton(onClick = { context.tryStart(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) }) {
                            Text("Open assistant settings")
                        }
                    }

                    if (selected.hasOverlay) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(vertical = 8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Hide screen flash",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Hint(
                                    "No flash around the screen edges, because the assistant no longer gets to read the screen: " +
                                        "it can't answer questions about what's on it, however it is opened. Needs Root, Shizuku or ADB."
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Switch(checked = uiState.isScreenFlashHidden, onCheckedChange = onScreenFlashHiddenChanged)
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    when (uiState.route) {
                        ButtonRoute.FYT -> Hint("The assistant button is set up.")
                        ButtonRoute.SELECTOR -> Hint(
                            "One step left: tap \"Test\", choose \"FYT++ Assistant Button\" and then \"Always\". " +
                                "With Root, Shizuku or ADB (Access tab) FYT++ does this for you.",
                            isWarning = true
                        )
                        ButtonRoute.OTHER_APP -> {
                            Hint(
                                "Another app is set to always handle the button. Clear its defaults (\"Open by default\" in its app info), then tap \"Test\".",
                                isWarning = true
                            )
                            TextButton(onClick = { context.openCurrentHandlerSettings() }) {
                                Text("Open that app's info")
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    // The same intent the button sends.
                    OutlinedButton(onClick = { context.tryStart(Intent(Intent.ACTION_VOICE_COMMAND)) }) {
                        Text("Test")
                    }
                }
            }
        }
    }

    if (isPickerShown) {
        AssistantPickerDialog(
            apps = uiState.installed,
            selectedPackage = uiState.selected?.packageName,
            onSelect = {
                onAppSelected(it)
                isPickerShown = false
            },
            onDismiss = { isPickerShown = false }
        )
    }
}

@Composable
private fun AssistantPickerDialog(
    apps: List<AssistantApp>,
    selectedPackage: String?,
    onSelect: (AssistantApp) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose assistant") },
        text = {
            if (apps.isEmpty()) {
                Text("No assistant app is installed.")
            } else {
                LazyColumn {
                    items(apps, key = { it.packageName }) { app ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(app) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = app.packageName == selectedPackage, onClick = null)
                            Spacer(modifier = Modifier.width(12.dp))
                            AssistantIcon(app.packageName)
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(text = app.label, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Hint(if (app.hasOverlay) "Overlay" else "Full screen")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun AssistantIcon(packageName: String) {
    val icon by rememberAppIconBitmap(packageName, 96)
    val modifier = Modifier.size(32.dp)
    icon?.let { Image(bitmap = it, contentDescription = null, modifier = modifier) } ?: Spacer(modifier)
}

@Composable
private fun Hint(text: String, isWarning: Boolean = false) {
    Text(
        text = text,
        fontSize = 12.sp,
        color = if (isWarning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    )
}

private fun Context.tryStart(intent: Intent) {
    try {
        startActivity(intent)
    } catch (_: Exception) {
        // No such screen on this firmware, or nothing handles the intent.
    }
}

private fun Context.openCurrentHandlerSettings() {
    val packageName = Intent(Intent.ACTION_VOICE_COMMAND).resolveActivity(packageManager)?.packageName ?: return
    tryStart(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
}
