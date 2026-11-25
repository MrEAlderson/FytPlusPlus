package de.marcely.fytplusplus.ui.autostart

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.MiscellaneousServices
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Window
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import de.marcely.fytplusplus.ui.common.rememberAppIconBitmap
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.ui.theme.FytPlusPlusTheme

@Composable
fun AutoStartScreen(
    modifier: Modifier = Modifier,
    viewModel: AutoStartViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    AutoStartContent(
        uiState = uiState,
        onShowAddDialog = viewModel::showAddDialog,
        onDismissAddDialog = viewModel::dismissAddDialog,
        onLoadComponents = viewModel::loadComponentsForApp,
        onAddItem = viewModel::addItem,
        onRemoveItem = viewModel::removeItem,
        onToggleItemWifi = viewModel::toggleItemWifi,
        onSetBroadcastBootOnAccEnabled = viewModel::setBroadcastBootOnAccEnabled,
        onSetBroadcastBootOnAccConfiguredAppsOnly = viewModel::setBroadcastBootOnAccConfiguredAppsOnly,
        onSetPeriodicEnabled = viewModel::setPeriodicEnabled,
        onSetPeriodicInterval = viewModel::setPeriodicInterval,
        onSetHiddenDisplayLaunchEnabled = viewModel::setHiddenDisplayLaunchEnabled,
        onRefreshAccOnStatus = viewModel::refreshAccOnStatus,
        onForceKillConfiguredApps = viewModel::forceKillConfiguredApps,
        onDismissForceKillDialog = viewModel::dismissForceKillDialog,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutoStartContent(
    uiState: AutoStartUiState,
    onShowAddDialog: () -> Unit,
    onDismissAddDialog: () -> Unit,
    onLoadComponents: (String, AutoStartType) -> Unit,
    onAddItem: (AutoStartItem) -> Unit,
    onRemoveItem: (AutoStartItem) -> Unit,
    onToggleItemWifi: (AutoStartItem, Boolean) -> Unit,
    onSetBroadcastBootOnAccEnabled: (Boolean) -> Unit,
    onSetBroadcastBootOnAccConfiguredAppsOnly: (Boolean) -> Unit,
    onSetPeriodicEnabled: (Boolean) -> Unit,
    onSetPeriodicInterval: (Int) -> Unit,
    onSetHiddenDisplayLaunchEnabled: (Boolean) -> Unit = {},
    onRefreshAccOnStatus: () -> Unit = {},
    onForceKillConfiguredApps: () -> Unit,
    onDismissForceKillDialog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var itemToDelete by remember { mutableStateOf<AutoStartItem?>(null) }

    LaunchedEffect(Unit) {
        onRefreshAccOnStatus()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        floatingActionButton = {
            FloatingActionButton(
                onClick = onShowAddDialog,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Icon(imageVector = Icons.Rounded.Add, contentDescription = "Add Auto Start Item")
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 80.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Header & Title
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Auto Start Manager",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Configure apps, activities, and services to launch in the background." +
                                " Both regular boot and fast boot are supported",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Advanced Spoiler Card containing settings & checkboxes
            var isAdvancedExpanded by remember { mutableStateOf(false) }

            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { isAdvancedExpanded = !isAdvancedExpanded }
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column {
                                Text(
                                    text = "Advanced Settings",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "ACC ON broadcast & periodic checks configuration",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(onClick = { isAdvancedExpanded = !isAdvancedExpanded }) {
                            Icon(
                                imageVector = if (isAdvancedExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = if (isAdvancedExpanded) "Collapse Advanced" else "Expand Advanced"
                            )
                        }
                    }

                    AnimatedVisibility(visible = isAdvancedExpanded) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            // Broadcast BOOT_COMPLETED on ACC ON
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Broadcast BOOT_COMPLETED on ACC ON",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Switch(
                                        checked = uiState.isBroadcastBootOnAccEnabled,
                                        onCheckedChange = onSetBroadcastBootOnAccEnabled
                                    )
                                }
                                Text(
                                    text = "When waking up from hibernation (fast boot), sends BOOT_COMPLETED to all user-installed apps (system/FYT apps are skipped) so they auto-start just like on a regular full boot. Requires root.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                // Checkbox: Only apply for configured apps (only seen if broadcast switch is active)
                                AnimatedVisibility(visible = uiState.isBroadcastBootOnAccEnabled) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Checkbox(
                                            checked = uiState.isBroadcastBootOnAccConfiguredAppsOnly,
                                            onCheckedChange = onSetBroadcastBootOnAccConfiguredAppsOnly
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Only apply for configured apps",
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                text = "Only for added apps (not activities or services). When active, apps are started solely via BOOT_COMPLETED broadcast without manual intent launching.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }

                                // Last Received & Execution Status Info
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        val formattedTime = remember(uiState.lastAccOnTimestamp) {
                                            if (uiState.lastAccOnTimestamp > 0) {
                                                java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault())
                                                    .format(java.util.Date(uiState.lastAccOnTimestamp))
                                            } else {
                                                "Never"
                                            }
                                        }
                                        Text(
                                            text = "Last ACC ON Received: $formattedTime",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        if (uiState.lastAccOnTimestamp > 0) {
                                            val statusText = when (uiState.lastAccOnBootCompletedSuccess) {
                                                true -> "BOOT_COMPLETED broadcast: Successful"
                                                false -> "BOOT_COMPLETED broadcast: Failed"
                                                null -> "BOOT_COMPLETED broadcast: Disabled"
                                            }
                                            val statusColor = when (uiState.lastAccOnBootCompletedSuccess) {
                                                true -> MaterialTheme.colorScheme.primary
                                                false -> MaterialTheme.colorScheme.error
                                                null -> MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                            Text(
                                                text = uiState.lastAccOnStatusMessage ?: statusText,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = statusColor
                                            )
                                        }
                                    }
                                }
                            }

                            // Experimental: launch on a hidden virtual display
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Start apps on a hidden screen (experimental)",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Switch(
                                        checked = uiState.isHiddenDisplayLaunchEnabled,
                                        onCheckedChange = onSetHiddenDisplayLaunchEnabled
                                    )
                                }
                                Text(
                                    text = "Apps and activities are first started on an invisible virtual screen, so their " +
                                        "start-up and splash screens don't cover what you're using. After about " +
                                        "${AutoStartExecutor.HIDDEN_HOLD_MS / 1000} seconds they're moved to the real screen " +
                                        "and the previous app is put back on top, which may still show a short flicker. " +
                                        "Needs root (may not work with Shizuku/ADB) and a firmware that allows apps on " +
                                        "extra screens. If an app can't be started there, it's launched normally.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            // Periodic Checks
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Periodic Auto-Start Checks",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "Periodically verify and execute missing auto-start items",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = uiState.isPeriodicEnabled,
                                        onCheckedChange = onSetPeriodicEnabled
                                    )
                                }

                                if (uiState.isPeriodicEnabled) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        var intervalText by remember(uiState.periodicIntervalSeconds) {
                                            mutableStateOf(uiState.periodicIntervalSeconds.toString())
                                        }

                                        OutlinedTextField(
                                            value = intervalText,
                                            onValueChange = { newValue ->
                                                val filtered = newValue.filter { it.isDigit() }
                                                intervalText = filtered
                                                val num = filtered.toIntOrNull()
                                                if (num != null && num > 0) {
                                                    onSetPeriodicInterval(num)
                                                }
                                            },
                                            label = { Text("Periodic Interval") },
                                            suffix = { Text("s") },
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            singleLine = true,
                                            modifier = Modifier.width(180.dp)
                                        )
                                    }
                                }
                            }

                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 4.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            )

                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "Test Auto-Start & Force Kill",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Forcefully kills all apps configured in auto-start (apps, activities, or services). Useful to test auto-start functionality.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Button(
                                    onClick = onForceKillConfiguredApps,
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = !uiState.isForceKillRunning,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                    ),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    if (uiState.isForceKillRunning) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(20.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("Killing Configured Apps...")
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.Stop,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("Force Kill Configured Apps")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Items List or Empty State
            if (uiState.items.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Warning,
                                contentDescription = null,
                                modifier = Modifier.size(48.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "No Auto-Start Items Configured",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Tap the '+' button below to add apps, activities, or services that should run automatically.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val grouped = uiState.items.groupBy { it.type }

                    AutoStartType.entries.forEach { type ->
                        val groupItems = grouped[type] ?: emptyList()
                        if (groupItems.isNotEmpty()) {
                            Text(
                                text = when (type) {
                                    AutoStartType.APP -> "Apps"
                                    AutoStartType.ACTIVITY -> "Activities"
                                    AutoStartType.SERVICE -> "Services"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                            )

                            groupItems.forEach { item ->
                                AutoStartItemRow(
                                    item = item,
                                    onToggleWifi = { req -> onToggleItemWifi(item, req) },
                                    onDelete = { itemToDelete = item }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Add Dialog
    if (uiState.isAddDialogVisible) {
        AddAutoStartDialog(
            uiState = uiState,
            onDismiss = onDismissAddDialog,
            onLoadComponents = onLoadComponents,
            onAdd = onAddItem
        )
    }

    // Delete Confirmation Dialog
    if (itemToDelete != null) {
        AlertDialog(
            onDismissRequest = { itemToDelete = null },
            title = { Text("Delete Auto-Start Item") },
            text = { Text("Are you sure you want to remove '${itemToDelete?.appName}' from auto-start?") },
            confirmButton = {
                Button(
                    onClick = {
                        itemToDelete?.let { onRemoveItem(it) }
                        itemToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { itemToDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Force Kill Result Dialog
    if (uiState.isForceKillDialogVisible) {
        ForceKillResultDialog(
            result = uiState.forceKillResult,
            itemsCount = uiState.items.size,
            onDismiss = onDismissForceKillDialog
        )
    }
}

@Composable
fun AutoStartItemRow(
    item: AutoStartItem,
    onToggleWifi: (Boolean) -> Unit,
    onDelete: () -> Unit
) {
    var isItemAdvancedExpanded by remember { mutableStateOf(false) }

    val appIconBitmap by rememberAppIconBitmap(item.packageName, 96)

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    if (appIconBitmap != null) {
                        val bitmap = appIconBitmap
                        if (bitmap != null) {
                            Image(
                                bitmap = bitmap,
                                contentDescription = null,
                                modifier = Modifier.size(36.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = item.appName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (item.className != null) "${item.packageName} / ${item.className.substringAfterLast('.')}" else item.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(onClick = { isItemAdvancedExpanded = !isItemAdvancedExpanded }) {
                        Icon(
                            imageVector = if (isItemAdvancedExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = "Advanced Item Options"
                        )
                    }
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = "Delete Item",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            AnimatedVisibility(visible = isItemAdvancedExpanded) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Checkbox(
                        checked = item.requireWifi,
                        onCheckedChange = onToggleWifi
                    )
                    Column {
                        Text(
                            text = "With Wi-Fi",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Only launch when Wi-Fi and internet are connected",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

/** What the Add dialog's selection becomes after one Back press. */
internal data class AddDialogSelection(
    val packageName: String?,
    val className: String?,
    val searchQuery: String,
)

/**
 * One step back in the Add dialog, or `null` when it's on the first step with an empty
 * search and Back should close it.
 */
internal fun addDialogBackStep(
    type: AutoStartType,
    packageName: String?,
    className: String?,
    searchQuery: String,
): AddDialogSelection? = when {
    // Summary of an activity/service → back to its component list.
    className != null && type != AutoStartType.APP ->
        AddDialogSelection(packageName, null, searchQuery)
    // Component list, or the summary of a plain app → back to the app list.
    packageName != null -> AddDialogSelection(null, null, searchQuery)
    // App list with a search typed → clear the search first.
    searchQuery.isNotEmpty() -> AddDialogSelection(null, null, "")
    else -> null
}

@Composable
fun AddAutoStartDialog(
    uiState: AutoStartUiState,
    onDismiss: () -> Unit,
    onLoadComponents: (String, AutoStartType) -> Unit,
    onAdd: (AutoStartItem) -> Unit
) {
    var selectedTypeStr by rememberSaveable { mutableStateOf(AutoStartType.APP.name) }
    val selectedType = remember(selectedTypeStr) {
        try { AutoStartType.valueOf(selectedTypeStr) } catch (_: Exception) { AutoStartType.APP }
    }
    var selectedPackageName by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedClassName by rememberSaveable { mutableStateOf<String?>(null) }
    var requireWifi by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showSystemApps by rememberSaveable { mutableStateOf(false) }

    val selectedApp = remember(selectedPackageName, uiState.installedApps) {
        uiState.installedApps.find { it.packageName == selectedPackageName }
    }
    val selectedComponent = remember(selectedClassName, uiState.availableComponents) {
        uiState.availableComponents.find { it.className == selectedClassName }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Auto-Start Item") },
        text = {
            // Back walks the wizard backwards (summary → component list → app list → clear search)
            // and only closes the dialog from the untouched first step, so one press doesn't lose
            // the selection. It sits in the dialog's content (its own window), so it runs
            // before the dialog's dismiss-on-back handler.
            val backStep = addDialogBackStep(
                type = selectedType,
                packageName = selectedPackageName,
                className = selectedClassName,
                searchQuery = searchQuery,
            )
            BackHandler(enabled = backStep != null) {
                backStep?.let {
                    selectedPackageName = it.packageName
                    selectedClassName = it.className
                    searchQuery = it.searchQuery
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
            ) {
                val isWide = maxWidth > 550.dp

                val typeSelectorContent: @Composable () -> Unit = {
                    Text(text = "1. Choose Type", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AutoStartType.entries.forEach { type ->
                            val icon = when (type) {
                                AutoStartType.APP -> Icons.Rounded.Apps
                                AutoStartType.ACTIVITY -> Icons.Rounded.Window
                                AutoStartType.SERVICE -> Icons.Rounded.MiscellaneousServices
                            }
                            FilterChip(
                                selected = selectedType == type,
                                onClick = {
                                    selectedTypeStr = type.name
                                    selectedClassName = null
                                    selectedApp?.let { app ->
                                        if (type != AutoStartType.APP) {
                                            onLoadComponents(app.packageName, type)
                                        }
                                    }
                                },
                                label = { Text(type.name) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                val systemAppsCheckbox: @Composable () -> Unit = {
                    Surface(
                        onClick = { showSystemApps = !showSystemApps },
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Checkbox(
                                checked = showSystemApps,
                                onCheckedChange = { showSystemApps = it },
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "System Apps",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                val listOrDetailsContent: @Composable () -> Unit = {
                    if (selectedApp == null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = "2. Select Application", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                            systemAppsCheckbox()
                        }

                        if (uiState.isLoadingApps) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(if (isWide) 140.dp else 160.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator()
                            }
                        } else {
                            val filteredApps = remember(uiState.installedApps, searchQuery, showSystemApps) {
                                uiState.installedApps.filter { app ->
                                    val matchesSystem = showSystemApps || !app.isSystemApp
                                    val matchesQuery = searchQuery.isBlank() ||
                                        app.appName.contains(searchQuery, true) ||
                                        app.packageName.contains(searchQuery, true)
                                    matchesSystem && matchesQuery
                                }
                            }

                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                label = { Text("Search apps...") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )

                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(if (isWide) 140.dp else 180.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                items(filteredApps, key = { it.packageName }) { app ->
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                selectedPackageName = app.packageName
                                                if (selectedType != AutoStartType.APP) {
                                                    onLoadComponents(app.packageName, selectedType)
                                                }
                                            },
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(8.dp),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(32.dp)
                                                    .clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                val bmp by rememberAppIconBitmap(app.packageName, 64)
                                                bmp?.let {
                                                    Image(bitmap = it, contentDescription = null, modifier = Modifier.size(24.dp))
                                                }
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(text = app.appName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                                                Text(text = app.packageName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else if (selectedType != AutoStartType.APP && selectedComponent == null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = "3. Select ${selectedType.name}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                            TextButton(onClick = { selectedPackageName = null; selectedClassName = null }) {
                                Text("Change App")
                            }
                        }
                        Text(text = "App: ${selectedApp?.appName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)

                        if (uiState.availableComponents.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(if (isWide) 140.dp else 160.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(text = "No ${selectedType.name.lowercase()}s found in package.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(if (isWide) 140.dp else 180.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                items(uiState.availableComponents, key = { it.className }) { comp ->
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { selectedClassName = comp.className },
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(8.dp)
                                        ) {
                                            Text(text = comp.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                                            Text(text = comp.className, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .wrapContentHeight(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(text = "Summary", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                                    .clickable {
                                        selectedClassName = null
                                        if (selectedType == AutoStartType.APP) {
                                            selectedPackageName = null
                                        }
                                    },
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(text = "Summary (Tap to reconfigure)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                                        Icon(
                                            imageVector = Icons.Rounded.Edit,
                                            contentDescription = "Reconfigure",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(text = "Type: ${selectedType.name}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                                    Text(text = "App: ${selectedApp?.appName}", style = MaterialTheme.typography.bodySmall)
                                    if (selectedComponent != null) {
                                        Text(text = "Component: ${selectedComponent?.className}", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(text = "With Wi-Fi", style = MaterialTheme.typography.bodyMedium)
                                Switch(checked = requireWifi, onCheckedChange = { requireWifi = it })
                            }
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (isWide) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(
                                modifier = Modifier.weight(0.42f),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                typeSelectorContent()
                                if (selectedApp != null) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(text = "Selected App", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                        TextButton(onClick = { selectedPackageName = null; selectedClassName = null }) {
                                            Text("Change")
                                        }
                                    }
                                    Text(text = selectedApp?.appName ?: "", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                                } else {
                                    systemAppsCheckbox()
                                }
                            }
                            Column(
                                modifier = Modifier.weight(0.58f),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOrDetailsContent()
                            }
                        }
                    } else {
                        typeSelectorContent()
                        listOrDetailsContent()
                    }
                }
            }
        },
        confirmButton = {
            val canAdd = when (selectedType) {
                AutoStartType.APP -> selectedApp != null
                AutoStartType.ACTIVITY, AutoStartType.SERVICE -> selectedApp != null && selectedComponent != null
            }
            Button(
                onClick = {
                    val app = selectedApp ?: return@Button
                    val item = when (selectedType) {
                        AutoStartType.APP -> AutoStartItem(
                            type = AutoStartType.APP,
                            packageName = app.packageName,
                            appName = app.appName,
                            componentName = app.packageName,
                            requireWifi = requireWifi
                        )
                        AutoStartType.ACTIVITY, AutoStartType.SERVICE -> {
                            val comp = selectedComponent ?: return@Button
                            AutoStartItem(
                                type = selectedType,
                                packageName = app.packageName,
                                className = comp.className,
                                appName = app.appName,
                                componentName = "${app.packageName}/${comp.className}",
                                requireWifi = requireWifi
                            )
                        }
                    }
                    onAdd(item)
                },
                enabled = canAdd
            ) {
                Text("Add")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Preview
@Composable
fun AutoStartScreenPreview() {
    FytPlusPlusTheme {
        AutoStartContent(
            uiState = AutoStartUiState(
                items = listOf(
                    AutoStartItem(
                        type = AutoStartType.APP,
                        packageName = "com.example.app",
                        appName = "Example Music App",
                        componentName = "com.example.app",
                        requireWifi = true
                    )
                )
            ),
            onShowAddDialog = {},
            onDismissAddDialog = {},
            onLoadComponents = { _, _ -> },
            onAddItem = {},
            onRemoveItem = {},
            onToggleItemWifi = { _, _ -> },
            onSetBroadcastBootOnAccEnabled = {},
            onSetBroadcastBootOnAccConfiguredAppsOnly = {},
            onSetPeriodicEnabled = {},
            onSetPeriodicInterval = {},
            onForceKillConfiguredApps = {},
            onDismissForceKillDialog = {}
        )
    }
}

@Composable
fun ForceKillResultDialog(
    result: ForceKillExecutionResult?,
    itemsCount: Int,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Stop,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column {
                    Text(
                        text = "Force Kill Results",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Auto-start apps kill operation summary",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 400.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                if (itemsCount == 0) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(36.dp)
                            )
                            Text(
                                text = "No Auto-Start Items",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "There are no apps, activities, or services configured in auto-start to kill.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else if (result != null) {
                    val killed = result.killedApps
                    val alreadyKilled = result.alreadyKilledApps

                    val failedCount = killed.count { !it.wasKilled }
                    Text(
                        text = "Successfully killed ${killed.size - failedCount} app(s). ${alreadyKilled.size} app(s) were already not running." +
                            if (failedCount > 0) " $failedCount app(s) could not be stopped." else "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    if (killed.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Killed Apps (${killed.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            killed.forEach { app ->
                                ForceKillAppRow(
                                    appName = app.appName,
                                    packageName = app.packageName,
                                    statusText = if (app.wasKilled) "Killed" else "Failed",
                                    statusColor = if (app.wasKilled) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
                                    contentColor = if (app.wasKilled) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }

                    if (alreadyKilled.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Already Not Running (${alreadyKilled.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            alreadyKilled.forEach { app ->
                                ForceKillAppRow(
                                    appName = app.appName,
                                    packageName = app.packageName,
                                    statusText = "Not Running",
                                    statusColor = MaterialTheme.colorScheme.surfaceVariant,
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text("OK")
            }
        },
        shape = RoundedCornerShape(20.dp)
    )
}

@Composable
fun ForceKillAppRow(
    appName: String,
    packageName: String,
    statusText: String,
    statusColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color
) {
    val appIconBitmap by rememberAppIconBitmap(packageName, 72)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                if (appIconBitmap != null) {
                    val bitmap = appIconBitmap
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap,
                            contentDescription = null,
                            modifier = Modifier.size(28.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Apps,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Apps,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = appName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = packageName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Surface(
                color = statusColor,
                shape = RoundedCornerShape(6.dp)
            ) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = contentColor,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}
