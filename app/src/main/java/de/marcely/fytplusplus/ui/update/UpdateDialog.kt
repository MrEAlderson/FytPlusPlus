package de.marcely.fytplusplus.ui.update

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.ui.theme.FytPlusPlusTheme
import de.marcely.fytplusplus.update.AppRelease
import de.marcely.fytplusplus.update.UpdatePhase
import de.marcely.fytplusplus.update.UpdateUiState

/** Offers a found update and follows it through download and installation. */
@Composable
fun UpdateDialog(
    uiState: UpdateUiState,
    onInstall: () -> Unit,
    onCancelDownload: () -> Unit,
    onDismiss: () -> Unit
) {
    val release = uiState.release ?: return
    if (!uiState.isDialogVisible) return
    val context = LocalContext.current

    AlertDialog(
        // A running download is only stopped by its Cancel button, not by an accidental tap.
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.SystemUpdate, contentDescription = null) },
        title = {
            Text(
                when (uiState.phase) {
                    UpdatePhase.DOWNLOADING -> stringResource(R.string.update_dialog_downloading_update)
                    UpdatePhase.INSTALLING -> stringResource(R.string.update_dialog_installing_update)
                    UpdatePhase.NEEDS_PERMISSION -> stringResource(R.string.update_dialog_one_more_step)
                    UpdatePhase.INSTALL_FAILED -> stringResource(R.string.common_update_failed)
                    else -> stringResource(R.string.update_dialog_update_available)
                }
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (uiState.phase) {
                    UpdatePhase.DOWNLOADING -> {
                        LinearProgressIndicator(
                            progress = { uiState.downloadProgress },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text("${(uiState.downloadProgress * 100).toInt()} %")
                    }
                    UpdatePhase.INSTALLING -> {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(stringResource(R.string.update_dialog_fyt_plus_plus_closes_while))
                    }
                    UpdatePhase.NEEDS_PERMISSION -> Text(
                        stringResource(R.string.update_dialog_android_needs_your_permission_before)
                    )
                    UpdatePhase.INSTALL_FAILED -> Text(uiState.errorMessage.orEmpty())
                    else -> {
                        val size = release.apkSize.takeIf { it > 0 }
                            ?.let { " · " + Formatter.formatShortFileSize(context, it) }.orEmpty()
                        Text(stringResource(R.string.update_dialog_version, uiState.currentVersion, release.version, size))
                        if (release.notes.isNotEmpty()) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = release.notes,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier
                                        // Head units are wide and low: keep the buttons on screen.
                                        .heightIn(max = 160.dp)
                                        .verticalScroll(rememberScrollState())
                                        .padding(12.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            when (uiState.phase) {
                UpdatePhase.DOWNLOADING -> TextButton(onClick = onCancelDownload) { Text(stringResource(R.string.common_cancel)) }
                UpdatePhase.INSTALLING -> Unit
                UpdatePhase.NEEDS_PERMISSION -> Column {
                    Button(onClick = {
                        val settings = Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${context.packageName}")
                        )
                        runCatching { context.startActivity(settings) }
                    }) { Text(stringResource(R.string.update_dialog_open_settings)) }
                    TextButton(onClick = onInstall) { Text(stringResource(R.string.common_install)) }
                }
                UpdatePhase.INSTALL_FAILED -> Button(onClick = onInstall) { Text(stringResource(R.string.update_dialog_try_again)) }
                else -> Button(onClick = onInstall) { Text(stringResource(R.string.update_dialog_update_now)) }
            }
        },
        dismissButton = {
            if (!uiState.isBusy) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.update_dialog_later)) }
            }
        }
    )
}

@Preview
@Composable
private fun UpdateDialogPreview() {
    FytPlusPlusTheme {
        UpdateDialog(
            uiState = UpdateUiState(
                currentVersion = "1.0",
                phase = UpdatePhase.AVAILABLE,
                release = AppRelease("1.1", "Changes\n• Added an update checker", "", 2_700_000),
                isDialogVisible = true
            ),
            onInstall = {},
            onCancelDownload = {},
            onDismiss = {}
        )
    }
}
