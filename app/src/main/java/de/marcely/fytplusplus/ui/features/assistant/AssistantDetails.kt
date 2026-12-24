package de.marcely.fytplusplus.ui.features.assistant

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.assistant.AssistantApp
import de.marcely.fytplusplus.assistant.ButtonRoute
import de.marcely.fytplusplus.ui.common.rememberAppIconBitmap
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.Notice
import de.marcely.fytplusplus.ui.components.NoticeAction
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.components.SwitchRow

/** The options of the assistant button fix, shown while it is on. */
@Composable
internal fun AssistantDetails(
    uiState: AssistantButtonUiState,
    onAppSelected: (AssistantApp) -> Unit,
    onScreenFlashHiddenChanged: (Boolean) -> Unit
) {
    val context = LocalContext.current
    var isPickerShown by rememberSaveable { mutableStateOf(false) }

    if (uiState.isEnabled) {
        SettingsCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                uiState.selected?.let {
                    AssistantIcon(it.packageName)
                    Spacer(modifier = Modifier.width(12.dp))
                }
                Text(
                    text = uiState.selected?.label ?: stringResource(R.string.assistant_no_assistant_chosen),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(onClick = { isPickerShown = true }) {
                    Text(stringResource(R.string.assistant_choose_assistant))
                }
            }

            val selected = uiState.selected ?: return@SettingsCard

            if (!selected.hasOverlay) {
                Note(stringResource(R.string.assistant_has_no_overlay_so_opens, selected.label))
            } else if (uiState.needsSystemAssistant) {
                Notice(
                    title = stringResource(R.string.assistant_overlay_not_ready_yet),
                    text = stringResource(R.string.assistant_make_androids_digital_assistant_access, selected.label)
                ) {
                    NoticeAction(stringResource(R.string.assistant_open_assistant_settings)) {
                        context.tryStart(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
                    }
                }
            }

            if (selected.hasOverlay) {
                SwitchRow(
                    title = stringResource(R.string.assistant_hide_screen_flash),
                    description = stringResource(R.string.assistant_no_flash_around_edges_return),
                    isChecked = uiState.isScreenFlashHidden,
                    onCheckedChange = onScreenFlashHiddenChanged
                )
            }

            when (uiState.route) {
                ButtonRoute.FYT -> Notice(stringResource(R.string.assistant_assistant_button_set_up), null, tone = StatusTone.ACTIVE)
                ButtonRoute.SELECTOR -> Notice(
                    title = stringResource(R.string.assistant_one_step_left),
                    text = stringResource(R.string.assistant_access_set_up_fyt_plus),
                    steps = listOf(stringResource(R.string.assistant_tap_test_below), stringResource(R.string.assistant_choose_fyt_plus_plus_assistant))
                )
                ButtonRoute.OTHER_APP -> Notice(
                    title = stringResource(R.string.assistant_another_app_has_button),
                    text = null,
                    steps = listOf(stringResource(R.string.assistant_open_apps_info_clear_defaults), stringResource(R.string.assistant_come_back_tap_test))
                ) { NoticeAction(stringResource(R.string.assistant_open_app_info)) { context.openCurrentHandlerSettings() } }
            }

            // The same intent the button sends.
            OutlinedButton(onClick = { context.tryStart(Intent(Intent.ACTION_VOICE_COMMAND)) }) {
                Text(stringResource(R.string.assistant_test))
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
        title = { Text(stringResource(R.string.assistant_choose_assistant)) },
        text = {
            if (apps.isEmpty()) {
                Text(stringResource(R.string.assistant_no_assistant_app_installed))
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
                                Text(text = app.label, style = MaterialTheme.typography.titleSmall)
                                Note(if (app.hasOverlay) stringResource(R.string.assistant_overlay) else stringResource(R.string.assistant_full_screen))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } }
    )
}

@Composable
private fun AssistantIcon(packageName: String) {
    val icon by rememberAppIconBitmap(packageName, 96)
    val modifier = Modifier.size(32.dp)
    icon?.let { Image(bitmap = it, contentDescription = null, modifier = modifier) } ?: Spacer(modifier)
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
