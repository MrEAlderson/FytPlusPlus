package de.marcely.fytplusplus.ui.access

import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Adb
import androidx.compose.material.icons.rounded.ElectricalServices
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.marcely.fytplusplus.shell.AccessMode
import de.marcely.fytplusplus.shell.AccessStatus
import de.marcely.fytplusplus.ui.components.Notice
import de.marcely.fytplusplus.ui.components.StatusCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.components.badgeColors
import de.marcely.fytplusplus.ui.theme.FytPlusPlusTheme

/** Status and the access methods. Doesn't scroll on its own. */
@Composable
fun AccessContent(
    uiState: AccessUiState,
    onSelectMode: (AccessMode) -> Unit,
    onUpdateAdbHost: (String) -> Unit,
    onUpdateAdbPort: (String) -> Unit,
    onConnectAdb: () -> Unit,
    onRequestShizuku: () -> Unit,
    onTestRoot: () -> Unit,
    onRefreshStatuses: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Hero Access Status Card
        AccessStatusCard(
            isAccessActive = uiState.isAccessActive,
            activeMode = uiState.activeMode
        )

        Text(
            text = "Choose one",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 8.dp)
        )

        // Root Access Card
        AccessMethodCard(
            mode = AccessMode.ROOT,
            title = "Root",
            description = "Unlocks every feature. Works with Magisk, KernelSU or SuperSU.",
            icon = Icons.Rounded.Security,
            status = uiState.modeStatuses[AccessMode.ROOT] ?: AccessStatus.NOT_CONFIGURED,
            isSelected = uiState.activeMode == AccessMode.ROOT,
            onSelect = { onSelectMode(AccessMode.ROOT) },
            onRefresh = onRefreshStatuses,
            isRecommended = true
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                OutlinedButton(
                    onClick = onTestRoot
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = "Test root access")
                }
            }
        }

        // Shizuku Access Card
        AccessMethodCard(
            mode = AccessMode.SHIZUKU,
            title = "Shizuku",
            description = "For units without root. Needs the Shizuku app.",
            icon = Icons.Rounded.Extension,
            status = uiState.modeStatuses[AccessMode.SHIZUKU] ?: AccessStatus.NOT_CONFIGURED,
            isSelected = uiState.activeMode == AccessMode.SHIZUKU,
            onSelect = { onSelectMode(AccessMode.SHIZUKU) },
            onRefresh = onRefreshStatuses
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Button(
                    onClick = onRequestShizuku
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Key,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = "Allow in Shizuku")
                }
            }
        }

        // ADB Access Card
        AccessMethodCard(
            mode = AccessMode.ADB,
            title = "Local ADB",
            description = "For units without root. Uses Android's wireless debugging.",
            icon = Icons.Rounded.Adb,
            status = uiState.modeStatuses[AccessMode.ADB] ?: AccessStatus.NOT_CONFIGURED,
            isSelected = uiState.activeMode == AccessMode.ADB,
            onSelect = { onSelectMode(AccessMode.ADB) },
            onRefresh = onRefreshStatuses
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = uiState.adbHost,
                        onValueChange = onUpdateAdbHost,
                        label = { Text("IP address") },
                        placeholder = { Text("127.0.0.1") },
                        singleLine = true,
                        modifier = Modifier.weight(2f)
                    )
                    OutlinedTextField(
                        value = uiState.adbPort,
                        onValueChange = onUpdateAdbPort,
                        label = { Text("Port") },
                        placeholder = { Text("5555") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                // While connecting, the button says so.
                uiState.adbConnectionStatusMessage?.takeIf { !uiState.isConnectingAdb }?.let { message ->
                    if (uiState.modeStatuses[AccessMode.ADB] == AccessStatus.GRANTED) {
                        Notice("Connected", message, tone = StatusTone.ACTIVE)
                    } else {
                        Notice("Couldn't connect", message, tone = StatusTone.ERROR)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {

                    Button(
                        onClick = onConnectAdb,
                        enabled = !uiState.isConnectingAdb
                    ) {
                        if (uiState.isConnectingAdb) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Connecting...")
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.ElectricalServices,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Connect ADB")
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AccessStatusCard(
    isAccessActive: Boolean,
    activeMode: AccessMode?
) {
    if (isAccessActive) {
        StatusCard("Access is set up", "FYT++ uses ${activeMode?.title ?: "it"}.", StatusTone.ACTIVE)
    } else {
        StatusCard("Access isn't set up", "Most features need it. Choose one of these below.", StatusTone.WARNING, icon = Icons.Rounded.Lock)
    }
}

/** The name shown to the user. */
private val AccessMode.title: String
    get() = when (this) {
        AccessMode.ROOT -> "Root"
        AccessMode.SHIZUKU -> "Shizuku"
        AccessMode.ADB -> "ADB"
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AccessMethodCard(
    mode: AccessMode,
    title: String,
    description: String,
    icon: ImageVector,
    status: AccessStatus,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onRefresh: () -> Unit = {},
    isRecommended: Boolean = false,
    content: @Composable () -> Unit
) {
    ElevatedCard(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.surfaceContainerHigh
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onSelect() }
            .then(
                if (isSelected) {
                    Modifier.border(
                        2.dp,
                        MaterialTheme.colorScheme.primary,
                        RoundedCornerShape(16.dp)
                    )
                } else Modifier
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    RadioButton(
                        selected = isSelected,
                        onClick = onSelect
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    // The tag moves below the title where both don't fit in one line.
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                        if (isRecommended) {
                            RecommendedTag(modifier = Modifier.align(Alignment.CenterVertically))
                        }
                    }
                }
                StatusChip(status = status, onClick = onRefresh)
            }

            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 48.dp)
            )

            AnimatedVisibility(visible = isSelected) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                ) {
                    content()
                }
            }
        }
    }
}

@Composable
private fun RecommendedTag(modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier
    ) {
        Text(
            text = "Recommended",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun StatusChip(status: AccessStatus, onClick: () -> Unit = {}) {
    val (label, containerColor, labelColor) = when (status) {
        AccessStatus.GRANTED -> Triple("Granted", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
        AccessStatus.DENIED -> StatusTone.ERROR.badgeColors().let { (container, content) -> Triple("Denied", container, content) }
        AccessStatus.DISCONNECTED -> Triple("Not connected", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
        AccessStatus.NOT_CONFIGURED -> Triple("Not set up", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
        AccessStatus.NOT_AVAILABLE -> Triple("Not available", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
        AccessStatus.CHECKING -> Triple("Checking...", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
    }

    SuggestionChip(
        onClick = onClick,
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium
            )
        },
        colors = SuggestionChipDefaults.suggestionChipColors(
            containerColor = containerColor,
            labelColor = labelColor
        ),
        shape = RoundedCornerShape(12.dp),
        border = null
    )
}

@Composable
fun CommandVerificationCard(
    uiState: AccessUiState,
    onUpdateTestCommand: (String) -> Unit,
    onRunTestCommand: () -> Unit
) {
    ElevatedCard(
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Terminal,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Command Execution Test",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            OutlinedTextField(
                value = uiState.testCommandInput,
                onValueChange = onUpdateTestCommand,
                label = { Text("Shell Command") },
                placeholder = { Text("e.g. getprop ro.fyt.platform") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Button(
                    onClick = onRunTestCommand,
                    enabled = uiState.isAccessActive && !uiState.isExecutingCommand
                ) {
                    if (uiState.isExecutingCommand) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Running...")
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Run Command")
                    }
                }
            }

            if (uiState.testCommandResult != null) {
                val result = uiState.testCommandResult
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF1E1E1E))
                        .padding(12.dp)
                ) {
                    Column {
                        Text(
                            text = "Exit Code: ${result.exitCode}",
                            color = if (result.isSuccess) Color.Green else Color.Red,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        if (result.stdout.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "STDOUT:\n${result.stdout}",
                                color = Color.LightGray,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp
                            )
                        }
                        if (result.stderr.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "STDERR:\n${result.stderr}",
                                color = Color(0xFFFFB4AB),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
fun AccessContentPreview() {
    FytPlusPlusTheme {
        AccessContent(
            uiState = AccessUiState(
                activeMode = AccessMode.ROOT,
                isAccessActive = true,
                modeStatuses = mapOf(
                    AccessMode.ROOT to AccessStatus.GRANTED,
                    AccessMode.SHIZUKU to AccessStatus.DENIED,
                    AccessMode.ADB to AccessStatus.DISCONNECTED
                )
            ),
            onSelectMode = {},
            onUpdateAdbHost = {},
            onUpdateAdbPort = {},
            onConnectAdb = {},
            onRequestShizuku = {},
            onTestRoot = {},
            onRefreshStatuses = {}
        )
    }
}
