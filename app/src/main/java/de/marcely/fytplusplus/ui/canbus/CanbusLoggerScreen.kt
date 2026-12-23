package de.marcely.fytplusplus.ui.canbus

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
                        Text("Canbox logger")
                        Text(
                            text = statusText(connectionState, connectionError, entries.size, canbusId),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (connectionState == SyuCanbusConnection.State.FAILED ||
                        connectionState == SyuCanbusConnection.State.NOT_AVAILABLE
                    ) {
                        TextButton(onClick = viewModel::reconnect) { Text("Retry") }
                    }
                    IconButton(onClick = { showCommands = true }) {
                        Icon(Icons.AutoMirrored.Rounded.ListAlt, contentDescription = "Known commands")
                    }
                    IconButton(onClick = { showInfo = true }) {
                        Icon(Icons.Rounded.Info, contentDescription = "Info")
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
                    Text(if (paused) "Continue" else "Pause")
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
                    Text("Save")
                }
                FilledTonalButton(onClick = viewModel::clear, enabled = entries.isNotEmpty()) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Clear")
                }
                Spacer(Modifier.weight(1f))
                SingleChoiceSegmentedButtonRow {
                    SegmentedButton(
                        selected = !showRaw,
                        onClick = { viewModel.setShowRaw(false) },
                        shape = SegmentedButtonDefaults.itemShape(0, 2),
                    ) { Text("Readable") }
                    SegmentedButton(
                        selected = showRaw,
                        onClick = { viewModel.setShowRaw(true) },
                        shape = SegmentedButtonDefaults.itemShape(1, 2),
                    ) { Text("Raw") }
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
                    label = { Text("Raw sniffer") },
                )
                FilterChip(
                    selected = isChangesOnly,
                    onClick = { viewModel.setChangesOnly(!isChangesOnly) },
                    label = { Text("Only changes") },
                )
                FilterChip(
                    selected = isInBackground,
                    onClick = { viewModel.setInBackground(!isInBackground) },
                    label = { Text("Keep logging in background") },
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
                text = "Decoder: " + profile.description,
                fontSize = 12.sp,
                color = if (profile.verified) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.padding(horizontal = 16.dp),
            )

            logFile?.let {
                Text(
                    text = "Written to $it (newest ${CanbusLogFile.DEFAULT_KEEP} files)",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }

            if (paused) {
                Text(
                    text = "Paused: new frames are not recorded" + if (skipped > 0) " ($skipped skipped)" else "",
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
                            title = "Waiting for the canbox",
                            text = "Switch the ignition on, press a steering wheel key or open a door.",
                            tone = StatusTone.NEUTRAL,
                            icon = Icons.Rounded.HourglassEmpty,
                        )
                        SyuCanbusConnection.State.NOT_AVAILABLE -> HeadUnitNotice()
                        SyuCanbusConnection.State.FAILED -> NoticeCard(
                            title = "Couldn't connect",
                            text = "The head unit's service didn't accept the connection.",
                            tone = StatusTone.ERROR,
                            detail = connectionError,
                        ) { NoticeAction("Retry", viewModel::reconnect) }
                        else -> StatusCard(
                            title = "Connecting",
                            text = "One moment.",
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
    reply == null -> "Sniffer: no answer from a patched canbox (needs the tunnel firmware and canbus protocol 362)"
    reply.version < CanboxProtocol.VERSION -> "Sniffer: the canbox firmware is too old (version ${reply.version}), flash the current file"
    reply.sniffMode == 0 -> "Sniffer: switching on…"
    else -> "Sniffer on: ${reply.framesSniffed} car frames passed on, ${reply.framesNotSniffed} left out (link busy)"
}

private fun statusText(state: SyuCanbusConnection.State, error: String?, count: Int, canbusId: Int?): String {
    val status = when (state) {
        SyuCanbusConnection.State.CONNECTED -> "Connected"
        SyuCanbusConnection.State.CONNECTING -> "Connecting…"
        SyuCanbusConnection.State.DISCONNECTED -> "Disconnected"
        SyuCanbusConnection.State.NOT_AVAILABLE -> "Head unit not reachable"
        SyuCanbusConnection.State.FAILED -> "Failed: ${error ?: "unknown error"}"
    }
    val id = canbusId?.let { " · canbus ID $it (protocol ${it and 0xFFFF})" } ?: ""
    return "$status$id · $count frames"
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
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text("About the canbox logger") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Shows what the canbox sends to the head unit. Capturing works with any canbox that is " +
                        "connected through the MCU, which includes every Raise Hyundai/Kia canbus ID. " +
                        "These are not raw CAN frames: the canbox translates the car's CAN bus into its own " +
                        "serial protocol and only reports what its firmware knows about, unless the raw sniffer is on.",
                )
                Text(
                    "Raw sniffer: a canbox with FYT++'s tunnel firmware (canbus protocol 362) also passes on the " +
                        "CAN frames it receives from the car, shown as \"Car bus 0x…\". It sends at most 200 a " +
                        "second, and only while the link to the head unit has room, so on a busy bus some are left " +
                        "out; the count is shown. \"Only changes\" leaves out frames whose data is the same as the " +
                        "last one with that ID or command, but repeats one every ${CanbusLogger.REPEAT_MS / 1000} s, so that " +
                        "you can see what the bus keeps sending (the box then passes on every frame and this app filters). " +
                        "Frames of known IDs are explained, e.g. speed, outside temperature and the engine.",
                )
                Text(
                    "The logger records while this screen is open. \"Keep logging in background\" lets it go on " +
                        "after you close it, with a notification to stop it. The screen keeps the last " +
                        "${CanbusLoggerViewModel.MAX_ENTRIES} entries (Save writes them), but everything is also written to " +
                        "a file as it happens: ${CanbusLogFile.DEFAULT_KEEP} files of up to " +
                        "${CanbusLogFile.DEFAULT_MAX_BYTES / (1024 * 1024)} MB are kept, the oldest is deleted. " +
                        "Entries called \"Sent by FYT++\" are what the app gave the canbox.",
                )
                Text(
                    "Path: car CAN → canbox → MCU → com.syu.ms. FYT++ registers with com.syu.ms (service " +
                        "com.syu.ms.toolkit, canbus module 7, update 1019), which then forwards every frame. " +
                        "No root is needed. After the first registration, com.syu.ms keeps forwarding until it restarts.",
                )
                Text(
                    "Decoding depends on the canbus ID selected in the head unit (the low 16 bits are the protocol). " +
                        "Protocol 447 (Sonata 9 E and others) and 362 (Tucson, Sportage, Sorento and others) have " +
                        "their own rules. Other protocols are decoded with the 447 rules and every field is marked " +
                        "as unverified, because the canbox firmware for them may use the same command numbers differently.",
                )
                Text(
                    "Raw bytes are [len, cmd, data…]. len is the frame length on the wire (data + 4); header and " +
                        "checksum were already removed by the MCU. In the readable view, d0, d1, … are the data bytes.",
                )
                Text(
                    "Only frames from the canbox are visible. What the head unit sends to the canbox (clock, " +
                        "settings, audio source, …) is not shown; see Known commands for that direction.",
                )
                Text(
                    "Readable view: red cards are commands the stock firmware doesn't handle. Lines marked with " +
                        "? are guessed or unknown (no label in the stock UI), and any data byte the decoder didn't use " +
                        "is listed as unknown. Meanings come from the decompiled com.syu.ms and com.syu.canbus.",
                )
                Text("Save writes the entries on the screen as text, raw and decoded, with a count of every frame the logger received.")
            }
        },
    )
}

@Composable
private fun KnownCommandsDialog(profile: Profile, onDismiss: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text("Known commands" + (profile.protocol?.let { " (protocol $it)" } ?: "")) },
        text = {
            Column {
                PrimaryTabRow(selectedTabIndex = tab) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Canbox → HU") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("HU → canbox") })
                    Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("Settings") })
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
                                        "No own list for this protocol; showing the protocol 447 list.",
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
                                    "Sent by com.syu.ms for protocol 447 (362 is nearly the same); not visible in the log.",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            items(OutgoingCommands.all) { CommandRow(it) }
                        }
                        else -> {
                            item {
                                Text(
                                    "Reported with 0x52 [id, value], written with 0x83 [id, value]. " +
                                        "Entries marked with ? have no label in the stock UI.",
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
