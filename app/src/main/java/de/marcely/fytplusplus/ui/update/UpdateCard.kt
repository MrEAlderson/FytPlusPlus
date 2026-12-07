package de.marcely.fytplusplus.ui.update

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.marcely.fytplusplus.ui.theme.FytPlusPlusTheme
import de.marcely.fytplusplus.update.UpdatePhase
import de.marcely.fytplusplus.update.UpdateUiState

/** The "Updates" card of the Misc tab. */
@Composable
fun UpdateCard(
    uiState: UpdateUiState,
    onCheckOnOpenChanged: (Boolean) -> Unit,
    onCheckNow: () -> Unit,
    onShowUpdate: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.SystemUpdate,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(end = 8.dp)
                )
                Column {
                    Text(
                        text = "Updates",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Installed version: ${uiState.currentVersion}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = uiState.isCheckOnOpenEnabled,
                        role = Role.Switch,
                        onValueChange = onCheckOnOpenChanged
                    )
                    .padding(vertical = 8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Check when I open the app",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Asks GitHub for a newer release. Never in the background.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(checked = uiState.isCheckOnOpenEnabled, onCheckedChange = null)
            }

            Spacer(modifier = Modifier.height(8.dp))

            val release = uiState.release
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (release != null && uiState.phase != UpdatePhase.CHECKING) {
                    Button(onClick = onShowUpdate) { Text("Update to ${release.version}") }
                    Spacer(modifier = Modifier.width(8.dp))
                }
                OutlinedButton(
                    onClick = onCheckNow,
                    enabled = uiState.phase != UpdatePhase.CHECKING && !uiState.isBusy
                ) {
                    Text("Check for updates")
                }
                Spacer(modifier = Modifier.width(12.dp))
                when (uiState.phase) {
                    UpdatePhase.CHECKING ->
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    UpdatePhase.UP_TO_DATE -> {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("You're up to date", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                    }
                    UpdatePhase.CHECK_FAILED -> Text(
                        text = "Couldn't check. Are you online?",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                    else -> Unit
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun UpdateCardPreview() {
    FytPlusPlusTheme {
        UpdateCard(UpdateUiState(currentVersion = "1.0", phase = UpdatePhase.UP_TO_DATE), {}, {}, {})
    }
}
