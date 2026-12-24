package de.marcely.fytplusplus.ui.canbus

import androidx.compose.ui.res.stringResource
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.canbus.tunnel.CanboxProtocol
import android.content.ActivityNotFoundException
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.horizontalScroll
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ListAlt
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.canbus.SyuCanbusConnection
import de.marcely.fytplusplus.canbus.raise.CommandInfo
import de.marcely.fytplusplus.canbus.raise.OutgoingCommands
import de.marcely.fytplusplus.canbus.raise.Profile
import de.marcely.fytplusplus.canbus.raise.hex
import de.marcely.fytplusplus.ui.components.HeadUnitNotice
import de.marcely.fytplusplus.ui.components.NoticeAction
import de.marcely.fytplusplus.ui.components.NoticeCard
import de.marcely.fytplusplus.ui.components.StatusCard
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.util.str

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CanbusLoggerScreen(
    onBack: () -> Unit,
    viewModel: CanbusLoggerViewModel = viewModel(),
) {
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val paused by viewModel.paused.collectAsStateWithLifecycle()
    val skipped by viewModel.skippedWhilePaused.collectAsStateWithLifecycle()
    val showRaw by viewModel.showRaw.collectAsStateWithLifecycle()
    val connectionState by viewModel.connectionState.collectAsStateWithLifecycle()
    val connectionError by viewModel.connectionError.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val canbusId by viewModel.canbusId.collectAsStateWithLifecycle()
    val profile by viewModel.profile.collectAsStateWithLifecycle()
    val isSnifferOn by viewModel.isSnifferOn.collectAsStateWithLifecycle()
    val isChangesOnly by viewModel.isChangesOnly.collectAsStateWithLifecycle()
    val isInBackground by viewModel.isInBackground.collectAsStateWithLifecycle()
    val boxReply by viewModel.boxReply.collectAsStateWithLifecycle()
    val logFile by viewModel.logFile.collectAsStateWithLifecycle()

    var showInfo by rememberSaveable { mutableStateOf(false) }
    var showCommands by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        uri?.let(viewModel::save)
    }

    LaunchedEffect(message) {
        message?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.common_canbox_logger))
                        Text(
                            text = statusText(connectionState, connectionError, entries.size, canbusId),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
                actions = {
                    if (connectionState == SyuCanbusConnection.State.FAILED ||
                        connectionState == SyuCanbusConnection.State.NOT_AVAILABLE
                    ) {
                        TextButton(onClick = viewModel::reconnect) { Text(stringResource(R.string.canbus_logger_retry)) }
                    }
                    IconButton(onClick = { showCommands = true }) {
                        Icon(Icons.AutoMirrored.Rounded.ListAlt, contentDescription = stringResource(R.string.canbus_logger_known_commands))
                    }
                    IconButton(onClick = { showInfo = true }) {
                        Icon(Icons.Rounded.Info, contentDescription = stringResource(R.string.canbus_logger_info))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = viewModel::togglePaused) {
                    Icon(if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(if (paused) stringResource(R.string.canbus_logger_continue) else stringResource(R.string.canbus_logger_pause))
                }
                FilledTonalButton(
                    onClick = {
                        val name = viewModel.suggestedFileName()
                        try {
                            saveLauncher.launch(name)
                        } catch (_: ActivityNotFoundException) {
                            // Some head units come without Android's file picker.
                            viewModel.saveToDownloads(name)
                        }
                    },
                    enabled = entries.isNotEmpty(),
                ) {
                    Icon(Icons.Rounded.Save, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.canbus_logger_save))
                }
                FilledTonalButton(onClick = viewModel::clear, enabled = entries.isNotEmpty()) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.common_clear))
                }
                Spacer(Modifier.weight(1f))
                SingleChoiceSegmentedButtonRow {
                    SegmentedButton(
                        selected = !showRaw,
                        onClick = { viewModel.setShowRaw(false) },
                        shape = SegmentedButtonDefaults.itemShape(0, 2),
                    ) { Text(stringResource(R.string.canbus_logger_readable)) }
                    SegmentedButton(
                        selected = showRaw,
                        onClick = { viewModel.setShowRaw(true) },
                        shape = SegmentedButtonDefaults.itemShape(1, 2),
                    ) { Text(stringResource(R.string.canbus_logger_raw)) }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = isSnifferOn,
                    onClick = { viewModel.setSnifferOn(!isSnifferOn) },
                    label = { Text(stringResource(R.string.canbus_logger_raw_sniffer)) },
                )
                FilterChip(
                    selected = isChangesOnly,
                    onClick = { viewModel.setChangesOnly(!isChangesOnly) },
                    label = { Text(stringResource(R.string.canbus_logger_only_changes)) },
                )
                FilterChip(
                    selected = isInBackground,
                    onClick = { viewModel.setInBackground(!isInBackground) },
                    label = { Text(stringResource(R.string.canbus_logger_keep_logging_background)) },
                )
            }

            if (isSnifferOn) {
                Text(
                    text = snifferText(boxReply),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }

            Text(
                text = stringResource(R.string.canbus_logger_decoder, profile.description),
                fontSize = 12.sp,
                color = if (profile.verified) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.padding(horizontal = 16.dp),
            )

            logFile?.let {
                Text(
                    text = stringResource(R.string.canbus_logger_written_newest_files, it, CanbusLogFile.DEFAULT_KEEP),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }

            if (paused) {
                Text(
                    text = stringResource(R.string.canbus_logger_paused_new_frames_are_not) + if (skipped > 0) stringResource(R.string.canbus_logger_skipped, skipped) else "",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }

            HorizontalDivider(Modifier.padding(top = 4.dp))

            if (entries.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    when (connectionState) {
                        SyuCanbusConnection.State.CONNECTED -> StatusCard(
                            title = stringResource(R.string.canbus_logger_waiting_canbox),
                            text = stringResource(R.string.canbus_logger_switch_ignition_press_steering_wheel),
                            tone = StatusTone.NEUTRAL,
                            icon = Icons.Rounded.HourglassEmpty,
                        )
                        SyuCanbusConnection.State.NOT_AVAILABLE -> HeadUnitNotice()
                        SyuCanbusConnection.State.FAILED -> NoticeCard(
                            title = stringResource(R.string.common_couldnt_connect),
                            text = stringResource(R.string.canbus_logger_head_units_service_didnt_accept),
                            tone = StatusTone.ERROR,
                            detail = connectionError,
                        ) { NoticeAction(stringResource(R.string.canbus_logger_retry), viewModel::reconnect) }
                        else -> StatusCard(
                            title = stringResource(R.string.common_connecting_2),
                            text = stringResource(R.string.common_one_moment),
                            tone = StatusTone.NEUTRAL,
                            icon = Icons.Rounded.HourglassEmpty,
                            isBusy = true,
                        )
                    }
                }
            } else {
                LogList(entries = entries, showRaw = showRaw, follow = !paused)
            }
        }
    }

    if (showInfo) InfoDialog(onDismiss = { showInfo = false })
    if (showCommands) KnownCommandsDialog(profile = profile, onDismiss = { showCommands = false })
}

private fun snifferText(reply: CanboxProtocol.Reply?): String = when {
    reply == null -> str(R.string.canbus_logger_sniffer_no_answer_from_patched)
    reply.version < CanboxProtocol.VERSION -> str(R.string.canbus_logger_sniffer_canbox_firmware_too_old, reply.version)
    reply.sniffMode == 0 -> str(R.string.canbus_logger_sniffer_switching)
    else -> str(R.string.canbus_logger_sniffer_car_frames_passed_left, reply.framesSniffed, reply.framesNotSniffed)
}

private fun statusText(state: SyuCanbusConnection.State, error: String?, count: Int, canbusId: Int?): String {
    val status = when (state) {
        SyuCanbusConnection.State.CONNECTED -> str(R.string.common_connected)
        SyuCanbusConnection.State.CONNECTING -> str(R.string.canbus_logger_connecting)
        SyuCanbusConnection.State.DISCONNECTED -> str(R.string.canbus_logger_disconnected)
        SyuCanbusConnection.State.NOT_AVAILABLE -> str(R.string.common_head_unit_not_reachable)
        SyuCanbusConnection.State.FAILED -> str(R.string.common_failed, error ?: str(R.string.common_unknown_error))
    }
    val id = canbusId?.let { str(R.string.canbus_logger_canbus_id_protocol, it, it and 0xFFFF) } ?: ""
    return str(R.string.canbus_logger_frames, status, id, count)
}

@Composable
private fun LogList(entries: List<CanbusLogEntry>, showRaw: Boolean, follow: Boolean) {
    val listState = rememberLazyListState()
    // Keep the newest frame in view while recording, unless the user scrolled up to read.
    val atBottom = !listState.canScrollForward
    LaunchedEffect(entries.size, follow) {
        if (follow && atBottom && entries.isNotEmpty()) listState.scrollToItem(entries.size - 1)
    }
    SelectionContainer {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(if (showRaw) 2.dp else 8.dp),
        ) {
            items(entries, key = { it.id }) { entry ->
                if (showRaw) RawRow(entry) else ReadableRow(entry)
            }
        }
    }
}

@Composable
private fun RawRow(entry: CanbusLogEntry) {
    Row {
        Text(
            text = CanbusLoggerViewModel.formatTime(entry.timeMillis),
            fontFamily = FontFamily.Monospace,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = hex(entry.bytes),
            fontFamily = FontFamily.Monospace,
            fontSize = 13.sp,
            color = if (entry.decoded.known) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun ReadableRow(entry: CanbusLogEntry) {
    val decoded = entry.decoded
    val container = if (decoded.known) {
        MaterialTheme.colorScheme.surfaceContainerLow
    } else {
        MaterialTheme.colorScheme.errorContainer
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(container, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = decoded.title,
                fontWeight = FontWeight.SemiBold,
                color = if (decoded.known) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onErrorContainer,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = CanbusLoggerViewModel.formatTime(entry.timeMillis),
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        for (field in decoded.fields) {
            Row {
                Text(
                    text = (if (field.certain) "" else "? ") + field.name + ": ",
                    fontSize = 13.sp,
                    color = if (field.certain) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.tertiary,
                )
                Text(
                    text = field.value,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (field.certain) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.tertiary,
                )
            }
        }
        Text(
            text = hex(entry.bytes),
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
private fun InfoDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) } },
        title = { Text(stringResource(R.string.canbus_logger_about_canbox_logger)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.canbus_logger_shows_what_canbox_sends_head),
                )
                Text(
                    stringResource(R.string.canbus_logger_raw_sniffer_canbox_fyts_tunnel, CanbusLogger.REPEAT_MS / 1000),
                )
                Text(
                    stringResource(R.string.canbus_logger_logger_records_while_this_screen, CanbusLoggerViewModel.MAX_ENTRIES, CanbusLogFile.DEFAULT_KEEP, CanbusLogFile.DEFAULT_MAX_BYTES / (1024 * 1024)),
                )
                Text(
                    stringResource(R.string.canbus_logger_path_car_can_canbox_mcu),
                )
                Text(
                    stringResource(R.string.canbus_logger_decoding_depends_canbus_id_selected),
                )
                Text(
                    stringResource(R.string.canbus_logger_raw_bytes_are_len_cmd),
                )
                Text(
                    stringResource(R.string.canbus_logger_only_frames_from_canbox_are),
                )
                Text(
                    stringResource(R.string.canbus_logger_readable_view_red_cards_are),
                )
                Text(stringResource(R.string.canbus_logger_save_writes_entries_screen_as))
            }
        },
    )
}

@Composable
private fun KnownCommandsDialog(profile: Profile, onDismiss: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) } },
        title = { Text(stringResource(R.string.canbus_logger_known_commands) + (profile.protocol?.let { stringResource(R.string.canbus_logger_protocol, it) } ?: "")) },
        text = {
            Column {
                PrimaryTabRow(selectedTabIndex = tab) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(stringResource(R.string.canbus_logger_canbox_hu)) })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(stringResource(R.string.canbus_logger_hu_canbox)) })
                    Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text(stringResource(R.string.common_settings)) })
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when (tab) {
                        0 -> {
                            if (!profile.verified) {
                                item {
                                    Text(
                                        stringResource(R.string.canbus_logger_no_own_list_this_protocol),
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.tertiary,
                                    )
                                }
                            }
                            items(profile.incomingCommands) { CommandRow(it) }
                        }
                        1 -> {
                            item {
                                Text(
                                    stringResource(R.string.canbus_logger_sent_by_com_syu_ms),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            items(OutgoingCommands.all) { CommandRow(it) }
                        }
                        else -> {
                            item {
                                Text(
                                    stringResource(R.string.canbus_logger_reported_0x52_id_value_written),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            items(profile.settings) { setting ->
                                Row {
                                    Text(
                                        text = hex(setting.id),
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 13.sp,
                                        modifier = Modifier.width(52.dp),
                                    )
                                    Text(
                                        text = (if (setting.certain) "" else "? ") + setting.name,
                                        fontSize = 13.sp,
                                        color = if (setting.certain) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.tertiary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun CommandRow(command: CommandInfo) {
    Row {
        Text(
            text = hex(command.cmd),
            fontFamily = FontFamily.Monospace,
            fontSize = 13.sp,
            modifier = Modifier.width(52.dp),
        )
        Column {
            Text(command.name, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(command.description, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
