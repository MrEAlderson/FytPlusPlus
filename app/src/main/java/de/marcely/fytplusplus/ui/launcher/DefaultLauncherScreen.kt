package de.marcely.fytplusplus.ui.launcher

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.NoticeCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.theme.FytPlusPlusTheme

/**
 * The installed launcher applications, allowing direct default launcher selection and setting FYT
 * system parameters via shell privileges. Doesn't scroll on its own.
 */
@Composable
fun DefaultLauncherContent(
    uiState: LauncherUiState,
    onSelectLauncher: (LauncherApp) -> Unit,
    onResetDefault: () -> Unit,
    onClearActionMessage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Note(
            stringResource(R.string.default_launcher_another_launcher_some_original_features)
        )

        // Reset Button
        AnimatedVisibility(visible = uiState.isDefaultLauncherPropSet) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start
            ) {
                OutlinedButton(
                    onClick = onResetDefault,
                    enabled = !uiState.isSettingDefault
                ) {
                    Icon(
                        imageVector = Icons.Rounded.RestartAlt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = stringResource(R.string.default_launcher_reset_default_launcher))
                }
            }
        }

        // Outcome of the last change
        AnimatedVisibility(visible = uiState.actionMessage != null) {
            uiState.actionMessage?.let { msg ->
                val isError = uiState.lastCommandResult?.isSuccess == false
                NoticeCard(
                    title = if (isError) stringResource(R.string.common_didnt_work) else stringResource(R.string.default_launcher_done),
                    text = listOfNotNull(msg, uiState.actionWarning).joinToString(" "),
                    tone = when {
                        isError -> StatusTone.ERROR
                        uiState.actionWarning != null -> StatusTone.WARNING
                        else -> StatusTone.ACTIVE
                    },
                    onDismiss = onClearActionMessage,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.default_launcher_installed_home_apps, uiState.launchers.size),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )

            if (uiState.isLoading || uiState.isSettingDefault) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                )
            }
        }

        // Launcher List
        if (uiState.launchers.isEmpty() && !uiState.isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Home,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(R.string.default_launcher_no_launcher_applications_found),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                uiState.launchers.forEach { launcher ->
                    LauncherRowItem(
                        launcher = launcher,
                    ) { onSelectLauncher(launcher) }
                }
            }
        }
    }
}

@Composable
fun LauncherRowItem(
    launcher: LauncherApp,
    onClick: () -> Unit,
) {
    ElevatedCard(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = if (launcher.isDefault) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
            } else {
                MaterialTheme.colorScheme.surface
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Left: App Icon
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(6.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (launcher.icon != null) {
                    // Convert once per icon, not on every recomposition (allocation + GC churn).
                    val iconBitmap = remember(launcher.icon) { launcher.icon.toImageBitmap() }
                    Image(
                        bitmap = iconBitmap,
                        contentDescription = launcher.label,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Android,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.width(16.dp))

            // Center: App Name & Component
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = launcher.label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )

                Text(
                    text = launcher.packageName,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Text(
                    text = launcher.activityName,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            // Right: RadioButton
            RadioButton(
                selected = launcher.isDefault,
                onClick = onClick,
            )
        }
    }
}

@Preview
@Composable
fun DefaultLauncherScreenPreview() {
    FytPlusPlusTheme {
        DefaultLauncherContent(
            uiState = LauncherUiState(
                launchers = listOf(
                    LauncherApp(
                        label = "FYT Launcher",
                        packageName = "com.fyt.launcher",
                        activityName = "com.fyt.launcher.MainActivity",
                        isDefault = true,
                    ),
                    LauncherApp(
                        label = "Nova Launcher",
                        packageName = "com.teslacoilsw.launcher",
                        activityName = "com.teslacoilsw.launcher.NovaLauncher",
                        isDefault = false,
                    ),
                ),
                currentDefault = LauncherApp(
                    label = "FYT Launcher",
                    packageName = "com.fyt.launcher",
                    activityName = "com.fyt.launcher.MainActivity",
                    isDefault = true,
                ),
                isAccessActive = true,
            ),
            onSelectLauncher = {},
            onResetDefault = {},
            onClearActionMessage = {},
        )
    }
}
