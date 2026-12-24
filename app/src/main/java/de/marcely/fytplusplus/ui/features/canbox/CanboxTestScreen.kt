package de.marcely.fytplusplus.ui.features.canbox

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.canbus.tunnel.CallPhase
import de.marcely.fytplusplus.canbus.tunnel.CanboxDiagnostics
import de.marcely.fytplusplus.canbus.tunnel.CanboxEngine
import de.marcely.fytplusplus.canbus.tunnel.CanboxExtra
import de.marcely.fytplusplus.canbus.tunnel.CanboxNotificationListener
import de.marcely.fytplusplus.canbus.tunnel.CanboxProtocol
import de.marcely.fytplusplus.canbus.tunnel.CanboxStatus
import de.marcely.fytplusplus.canbus.tunnel.CanboxTest
import de.marcely.fytplusplus.canbus.tunnel.CustomCanboxFrame
import de.marcely.fytplusplus.canbus.tunnel.FrameDocs
import de.marcely.fytplusplus.canbus.tunnel.SimSource
import de.marcely.fytplusplus.canbus.tunnel.Maneuver
import de.marcely.fytplusplus.canbus.tunnel.TurnViews
import de.marcely.fytplusplus.canbus.tunnel.SeenNavigation
import de.marcely.fytplusplus.canbus.tunnel.DrivebyNavigation
import de.marcely.fytplusplus.canbus.tunnel.TestValues
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.SectionLabel
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import de.marcely.fytplusplus.canbus.tunnel.NavigationSource
import de.marcely.fytplusplus.canbus.tunnel.SourceStatus
import de.marcely.fytplusplus.ui.components.Notice
import de.marcely.fytplusplus.ui.components.NoticeAction

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CanboxTestScreen(onBack: () -> Unit) {
    val viewModel: CanboxViewModel = viewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val diagnostics by viewModel.diagnostics.collectAsStateWithLifecycle()
    var values by remember { mutableStateOf(TestValues()) }
    // Kept here, so that the switches stay as they were after a visit to the lab.
    var simOn by remember { mutableStateOf(emptySet<SimGroup>()) }
    var simManual by remember { mutableStateOf(emptyMap<Int, IntArray>()) }
    var lab by remember { mutableStateOf(LabState()) }
    var isLabOpen by rememberSaveable { mutableStateOf(false) }

    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose { }
    }

    if (isLabOpen) {
        TurnLabScreen(
            state = lab,
            onState = { lab = it },
            values = values,
            onValues = { values = it },
            status = status,
            diagnostics = diagnostics,
            viewModel = viewModel,
            onBack = { isLabOpen = false },
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.canbox_test_canbox_connection_tests)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionLabel(stringResource(R.string.canbox_test_connection))
            ConnectionCard(status, diagnostics)

            SectionLabel(stringResource(R.string.canbox_test_simulated_head_unit))
            SimulationCard(
                status, diagnostics, values, onValues = { values = it }, viewModel,
                on = simOn, onOn = { simOn = it }, manual = simManual, onManual = { simManual = it },
                onOpenLab = { isLabOpen = true },
            )

            SectionLabel(stringResource(R.string.canbox_test_arrow_codes))
            ArrowCodesCard(uiState.arrows, viewModel)

            SectionLabel(stringResource(R.string.canbox_test_what_head_unit_reports))
            InputsCard(diagnostics, uiState.hasNotificationAccess, viewModel::allowNotifications)

            SectionLabel(stringResource(R.string.common_navigation))
            NavigationCard(diagnostics, uiState.icons, viewModel)

            SectionLabel(stringResource(R.string.canbox_test_custom_frames))
            CustomFramesCard(uiState.customFrames, viewModel)

            SectionLabel(stringResource(R.string.canbox_test_frames_given_canbox))
            FramesCard(diagnostics)
        }
    }
}

/** A line of the connection check: what was looked at, and what was found. */
@Composable
private fun Check(label: String, value: String, isGood: Boolean?) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Note(value, tone = when (isGood) {
            true -> StatusTone.ACTIVE
            false -> StatusTone.ERROR
            null -> StatusTone.NEUTRAL
        })
    }
}

@Composable
private fun ConnectionCard(status: CanboxStatus, diagnostics: CanboxDiagnostics) {
    val reply = diagnostics.reply
    val canbusId = diagnostics.canbusId
    SettingsCard {
        Check(
            stringResource(R.string.canbox_test_1_head_unit_service),
            when {
                status == CanboxStatus.NO_HEAD_UNIT -> stringResource(R.string.canbox_test_not_reachable)
                canbusId != null -> stringResource(R.string.canbox_test_connected)
                else -> stringResource(R.string.canbox_test_waiting)
            },
            when {
                status == CanboxStatus.NO_HEAD_UNIT -> false
                canbusId != null -> true
                else -> null
            },
        )
        Check(
            stringResource(R.string.canbox_test_2_car_profile_protocol, CanboxProtocol.PROTOCOL),
            if (canbusId == null) stringResource(R.string.common_unknown) else stringResource(R.string.canbox_test_car_protocol, canbusId shr 16, canbusId and 0xFFFF),
            canbusId?.let { it and 0xFFFF == CanboxProtocol.PROTOCOL },
        )
        Check(
            stringResource(R.string.canbox_test_3_patched_firmware_answers),
            when {
                reply == null -> stringResource(R.string.canbox_test_no_answer)
                reply.version != CanboxProtocol.VERSION -> stringResource(R.string.canbox_test_version_flash_current_file, reply.version)
                else -> stringResource(R.string.canbox_test_version_ago, reply.version, diagnostics.replyAgeMs?.div(1000) ?: 0)
            },
            reply?.let { it.version == CanboxProtocol.VERSION } ?: false,
        )
        Check(
            stringResource(R.string.canbox_test_4_car_bus),
            if (reply == null) stringResource(R.string.common_unknown) else stringResource(R.string.canbox_test_kbit, reply.busKbit, if (reply.isBusReady) stringResource(R.string.canbox_test_ready) else stringResource(R.string.canbox_test_asleep)),
            reply?.let { it.isBusReady && it.busKbit == 100 },
        )
        val missing = diagnostics.commandsSent - diagnostics.commandsReceived
        Check(
            stringResource(R.string.canbox_test_5_commands_arriving),
            if (reply == null) "-" else stringResource(R.string.canbox_test_of, diagnostics.commandsReceived, diagnostics.commandsSent),
            // The answer can overtake a command or two.
            reply?.let { missing <= 3 },
        )
        Check(
            stringResource(R.string.canbox_test_6_frames_car_bus),
            if (reply == null) "-" else stringResource(R.string.canbox_test_sent_failed, reply.framesSent, reply.framesFailed),
            reply?.let { it.framesFailed == 0 },
        )
        Check(
            stringResource(R.string.canbox_test_7_frames_box_repeats_now),
            if (reply == null || reply.heldIds.isEmpty()) stringResource(R.string.canbox_test_none) else reply.heldIds.joinToString { id(it) },
            null,
        )
        Note(stringResource(R.string.canbox_test_counters_are_boxs_own_since))
    }
}

/** A switch of the simulation: the frames it sends, and the options that shape them. */
private enum class SimGroup(@param:StringRes private val titleRes: Int, val extras: List<CanboxExtra>) {
    AUDIO_SOURCE(R.string.canbox_test_audio_source, listOf(CanboxExtra.AUDIO_SOURCE, CanboxExtra.RADIO_PRESET)),
    AUDIO_TITLES(R.string.canbox_test_audio_titles, listOf(CanboxExtra.FM_NAME, CanboxExtra.DAB_NAME, CanboxExtra.TRACK_TITLE, CanboxExtra.USB_TITLE)),
    PHONE_CALL(R.string.canbox_test_phone_call, listOf(CanboxExtra.CALL_STATE, CanboxExtra.CALL_NUMBER, CanboxExtra.CALL_NAME)),
    TURN_ARROWS(R.string.canbox_test_turn_arrows, listOf(CanboxExtra.TURN_ARROWS)),
    TRIP(R.string.canbox_test_trip_destination, listOf(CanboxExtra.TRIP, CanboxExtra.DESTINATION)),
    SPEED_LIMIT(R.string.canbox_test_speed_limit_cameras, listOf(CanboxExtra.SPEED_LIMIT, CanboxExtra.SPEED_CAMERA)),
    HEADING(R.string.canbox_test_compass_heading, listOf(CanboxExtra.HEADING)),
    LANGUAGE_VOLUME(R.string.common_language_volume, listOf(CanboxExtra.LANGUAGE_VOLUME)),
    IDENTITY(R.string.canbox_test_head_unit_identity, listOf(CanboxExtra.IDENTITY)),
    IDLE_FRAMES(R.string.common_unused_oem_frames, listOf(CanboxExtra.IDLE_FRAMES)),
    NETWORK_MANAGEMENT(R.string.canbox_test_network_management_replay, listOf(CanboxExtra.NETWORK_MANAGEMENT));

    val title: String get() = str(titleRes)
}

/**
 * Simulates the OEM head unit: each group is a switch that keeps its frames on the bus, from the values
 * set in it, until it is switched off or the screen closes. The frames are listed in hex with the option
 * that sets each byte, and can be typed by hand.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SimulationCard(
    status: CanboxStatus,
    diagnostics: CanboxDiagnostics,
    values: TestValues,
    onValues: (TestValues) -> Unit,
    viewModel: CanboxViewModel,
    on: Set<SimGroup>,
    onOn: (Set<SimGroup>) -> Unit,
    manual: Map<Int, IntArray>,
    onManual: (Map<Int, IntArray>) -> Unit,
    onOpenLab: () -> Unit,
) {
    val context = LocalContext.current
    val selected = SimGroup.entries.filter { it in on }.flatMap { it.extras }.toSet()

    LaunchedEffect(selected, values, manual) {
        viewModel.simulate(context, selected, values, manual.mapValues { (_, v) -> ByteArray(8) { v[it].toByte() } })
    }

    SettingsCard {
        Note(
            stringResource(R.string.canbox_test_each_switch_keeps_frames_group)
        )
        if (status != CanboxStatus.RUNNING) Notice(stringResource(R.string.common_not_ready), stringResource(R.string.canbox_test_steps_1_4_above_have))
    }

    SimGroup.entries.forEach { group ->
        val isOn = group in on
        val ids = group.extras.flatMap { it.ids }.distinct()
        val alsoSent = group.extras.flatMap { CanboxTest.companions(it) }.toSet() - group.extras.toSet()
        SettingsCard {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(group.title, style = MaterialTheme.typography.titleMedium)
                    Note(ids.joinToString { id(it) })
                }
                Switch(checked = isOn, onCheckedChange = { checked ->
                    onOn(if (checked) on + group else on - group)
                    if (!checked) onManual(manual - ids.toSet())
                })
            }
            if (isOn && alsoSent.isNotEmpty()) {
                Note(stringResource(R.string.canbox_test_also_sends_oem_unit_sends, alsoSent.joinToString { it.title }))
            }
            GroupOptions(group, values, onValues)
            if (isOn) {
                ids.forEach { canId ->
                    val sent = diagnostics.data[canId] ?: return@forEach
                    FrameRow(canId, sent, manual[canId]) { edited -> onManual(if (edited == null) manual - canId else manual + (canId to edited)) }
                }
            }
            if (group.extras.contains(CanboxExtra.TURN_ARROWS)) {
                Note(
                    stringResource(R.string.canbox_test_lab_tries_turn_frames_other)
                )
                FilledTonalButton(onClick = onOpenLab) { Text(stringResource(R.string.canbox_test_open_turn_by_turn_lab)) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GroupOptions(group: SimGroup, values: TestValues, onValues: (TestValues) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (group) {
            SimGroup.AUDIO_SOURCE -> {
                SimSource.entries.forEach { source ->
                    FilterChip(
                        selected = values.source == source,
                        onClick = { onValues(values.copy(source = source)) },
                        label = { Text(source.title) },
                    )
                }
                NumberField(stringResource(R.string.canbox_test_fm_10_khz), values.frequency) { onValues(values.copy(frequency = it)) }
                NumberField(stringResource(R.string.canbox_test_am_khz), values.amFrequency) { onValues(values.copy(amFrequency = it)) }
                NumberField(stringResource(R.string.canbox_test_station_button), values.preset) { onValues(values.copy(preset = it.coerceIn(1, 6))) }
            }
            SimGroup.AUDIO_TITLES -> {
                Field(stringResource(R.string.canbox_test_station_name_fm), values.stationName) { onValues(values.copy(stationName = it)) }
                Field(stringResource(R.string.canbox_test_title_dab_bluetooth_usb), values.title) { onValues(values.copy(title = it)) }
                Note(stringResource(R.string.canbox_test_which_one_shows_follows_source))
            }
            SimGroup.PHONE_CALL -> {
                CallPhase.entries.forEach { phase ->
                    FilterChip(
                        selected = values.callPhase == phase,
                        onClick = { onValues(values.copy(callPhase = phase)) },
                        label = { Text(phase.title) },
                    )
                }
                Field(stringResource(R.string.common_caller_name), values.callerName) { onValues(values.copy(callerName = it)) }
                Field(stringResource(R.string.common_caller_number), values.callerNumber) { onValues(values.copy(callerNumber = it)) }
            }
            SimGroup.TURN_ARROWS -> {
                Maneuver.entries.forEach { maneuver ->
                    FilterChip(
                        selected = values.maneuver == maneuver,
                        onClick = { onValues(values.copy(maneuver = maneuver)) },
                        label = { Text(maneuver.title) },
                    )
                }
                NumberField(stringResource(R.string.canbox_test_metres_turn), values.metersToTurn) { onValues(values.copy(metersToTurn = it)) }
            }
            SimGroup.TRIP -> {
                Field(stringResource(R.string.canbox_test_road_destination), values.road) { onValues(values.copy(road = it)) }
                NumberField(stringResource(R.string.canbox_test_metres_left), values.metersLeft) { onValues(values.copy(metersLeft = it)) }
                NumberField(stringResource(R.string.canbox_test_minutes_left), values.minutesLeft) { onValues(values.copy(minutesLeft = it)) }
            }
            SimGroup.SPEED_LIMIT -> NumberField(stringResource(R.string.common_speed_limit), values.speedLimit) { onValues(values.copy(speedLimit = it)) }
            SimGroup.HEADING -> {
                Text(stringResource(R.string.canbox_test_heading_deg, values.heading), modifier = Modifier.width(160.dp))
                Slider(
                    value = values.heading.toFloat(),
                    onValueChange = { onValues(values.copy(heading = it.toInt())) },
                    valueRange = 0f..359f,
                    modifier = Modifier.width(360.dp),
                )
            }
            SimGroup.LANGUAGE_VOLUME -> {
                Text(stringResource(R.string.canbox_test_volume_35, values.volume), modifier = Modifier.width(160.dp))
                Slider(
                    value = values.volume.toFloat(),
                    onValueChange = { onValues(values.copy(volume = it.toInt())) },
                    valueRange = 0f..35f,
                    steps = 34,
                    modifier = Modifier.width(360.dp),
                )
            }
            else -> Unit
        }
    }
}

/**
 * One frame in hex, with the option behind each byte. With "By hand" the bytes are typed, and replace
 * what the options would send for this ID.
 */
@Composable
private fun FrameRow(canId: Int, sent: ByteArray, manual: IntArray?, onManual: (IntArray?) -> Unit) {
    val labels = FrameDocs.bytes(canId)
    val isFrame = sent.size == 8 && CanboxProtocol.slot(canId) < TEXT_SLOT_START
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                id(canId) + "  " + sent.take(if (isFrame) 8 else 24).joinToString(" ") { "%02x".format(it) } +
                    if (!isFrame) " ..." else "",
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.weight(1f),
            )
            if (isFrame) {
                Text(stringResource(R.string.canbox_test_by_hand))
                Switch(
                    checked = manual != null,
                    onCheckedChange = { onManual(if (it) IntArray(8) { i -> sent[i].toInt() and 0xFF } else null) },
                    modifier = Modifier.padding(start = 8.dp),
                )
            } else {
                Note(stringResource(R.string.canbox_test_text_utf_16_set_by))
            }
        }
        if (isFrame) {
            for (i in 0 until 8) {
                val label = labels[i]
                if (manual == null && label.isEmpty()) continue
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("b$i", fontFamily = FontFamily.Monospace, modifier = Modifier.width(32.dp))
                    Text("%02x".format(sent[i]), fontFamily = FontFamily.Monospace, modifier = Modifier.width(36.dp))
                    Note(
                        if (canId == 0x115 && i == 0) FrameDocs.displayName(sent[0].toInt() and 0xFF) + " - " + label
                        else label.ifEmpty { "fixed" },
                        modifier = Modifier.weight(1f),
                    )
                    if (manual != null) {
                        TextButton(onClick = { onManual(manual.copyOf().also { it[i] = (it[i] - 1) and 0xFF }) }) { Text("-") }
                        HexBox(manual[i]) { v -> onManual(manual.copyOf().also { it[i] = v }) }
                        TextButton(onClick = { onManual(manual.copyOf().also { it[i] = (it[i] + 1) and 0xFF }) }) { Text("+") }
                    }
                }
            }
            if (canId == 0x115 && manual != null) {
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FrameDocs.QUICK_PICKS.forEach { (title, type, direction) ->
                        FilterChip(
                            selected = manual[0] == type,
                            onClick = { onManual(manual.copyOf().also { it[0] = type; it[3] = direction }) },
                            label = { Text(title) },
                        )
                    }
                }
            }
            if (canId == 0x115) {
                Note(
                    stringResource(R.string.canbox_test_display_type_0d_shows_arrows)
                )
            }
        }
    }
}

@Composable
private fun HexBox(value: Int, onChange: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf("%02x".format(value)) }
    OutlinedTextField(
        value = text,
        onValueChange = { entered ->
            text = entered.filter { it in "0123456789abcdefABCDEF" }.take(2)
            text.toIntOrNull(16)?.let(onChange)
        },
        singleLine = true,
        modifier = Modifier.width(88.dp),
    )
}

@Composable
private fun ArrowCodesCard(arrows: Map<Maneuver, Int>, viewModel: CanboxViewModel) {
    SettingsCard {
        Note(
            stringResource(R.string.canbox_test_direction_code_each_maneuver_sends)
        )
        // The others pick a view of their own: no 0x0D arrow code to set.
        Maneuver.entries.filter { TurnViews.usesArrow(it) }.forEach { maneuver ->
            var text by remember(maneuver) { mutableStateOf((arrows[maneuver] ?: 0).toString()) }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(maneuver.title, modifier = Modifier.weight(1f))
                NumberBox(stringResource(R.string.canbox_test_code), text) { entered ->
                    text = entered
                    // Only the 16 arrow positions (multiples of 3 up to 2D) are saved.
                    entered.toIntOrNull()?.let { viewModel.setArrow(maneuver, it) }
                }
            }
        }
    }
}

private val TEXT_SLOT_START = CanboxProtocol.slot(0x485)

@Composable
private fun InputsCard(diagnostics: CanboxDiagnostics, hasNotificationAccess: Boolean, onAllow: () -> Unit) {
    val car = diagnostics.car
    SettingsCard {
        Note(stringResource(R.string.canbox_test_play_something_tune_radio_or))
        if (!hasNotificationAccess) {
            Notice(stringResource(R.string.common_allow_notification_access), stringResource(R.string.canbox_test_media_titles_navigation_cant_be)) {
                NoticeAction(stringResource(R.string.common_allow), onAllow)
            }
        }
        Check(stringResource(R.string.canbox_test_active_app_fyt_id), car.appId.toString(), null)
        Check(stringResource(R.string.common_radio), "${car.frequency ?: "-"} ${car.stationName}", null)
        Check(stringResource(R.string.canbox_test_media_app), car.mediaPackage ?: stringResource(R.string.canbox_test_nothing_playing), null)
        Check(stringResource(R.string.canbox_test_media_title), car.mediaTitle ?: "-", null)
        Check(stringResource(R.string.canbox_test_bluetooth_music_title), car.bluetoothTitle.ifBlank { "-" }, null)
        Check(stringResource(R.string.canbox_test_phone_state), "${car.phoneState} " + phoneStates().getOrElse(car.phoneState) { "" }, null)
        Check(stringResource(R.string.canbox_test_caller), listOf(car.phoneName, car.phoneNumber).filter { it.isNotBlank() }.joinToString().ifBlank { "-" }, null)
        Check(stringResource(R.string.canbox_test_volume), stringResource(R.string.canbox_test_of, car.volume, car.volumeMax), null)
        Check(stringResource(R.string.canbox_test_heading), car.heading?.let { stringResource(R.string.canbox_test_deg, it.toInt()) } ?: "-", null)
        Check(stringResource(R.string.canbox_test_speed_limit_from_another_app), car.speedLimit?.toString() ?: "-", null)
    }
}

private fun phoneStates() = listOf(str(R.string.canbox_test_disconnected), str(R.string.canbox_test_linking), str(R.string.canbox_test_connected), str(R.string.canbox_test_dialing), str(R.string.canbox_test_ringing), str(R.string.canbox_test_talking_2), str(R.string.canbox_test_pairing))

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NavigationCard(
    diagnostics: CanboxDiagnostics,
    icons: Map<Long, Maneuver>,
    viewModel: CanboxViewModel,
) {
    // Read on every refresh of the diagnostics.
    val seen: SeenNavigation? = diagnostics.let { CanboxNotificationListener.lastSeen }
    val navigation = diagnostics.car.navigation
    var sources by remember { mutableStateOf(emptyList<Pair<NavigationSource, SourceStatus>>()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                sources = withContext(Dispatchers.IO) { viewModel.sourceStatuses() }
                delay(1_000)
            }
        }
    }
    SettingsCard {
        sources.forEach { (source, status) -> CanboxFeature.SourceRow(source, status) }
        Note(stringResource(R.string.canbox_test_what_car_given_from_all))
        val car = diagnostics.car
        val merged = car.navigation
        Check(stringResource(R.string.canbox_test_turn), merged?.metersToTurn?.let { stringResource(R.string.common_m_2, it) } ?: "-", merged?.metersToTurn != null)
        Check(stringResource(R.string.canbox_test_maneuver), merged?.maneuver?.title ?: "-", merged?.maneuver != null)
        Check(stringResource(R.string.canbox_test_road), merged?.road?.ifBlank { null } ?: "-", merged?.road?.isNotBlank() == true)
        Check(stringResource(R.string.canbox_test_left), stringResource(R.string.canbox_test_m_min, merged?.metersLeft ?: "-", merged?.minutesLeft ?: "-"), merged?.metersLeft != null)
        Check(stringResource(R.string.canbox_test_destination), car.destination ?: merged?.destination ?: "-", (car.destination ?: merged?.destination) != null)
        Check(
            stringResource(R.string.common_speed_limit),
            car.speedLimit?.let { "$it ${if (car.isSpeedLimitMph) "mph" else stringResource(R.string.common_unit_km_h)}" } ?: "-",
            car.speedLimit != null,
        )
        Check(
            stringResource(R.string.canbox_test_speed_camera),
            car.speedCamera?.let { c ->
                c.kind.title + (c.limitKmh?.let { stringResource(R.string.common_km_h, it) } ?: "") + (c.metersAway?.let { stringResource(R.string.common_m, it) } ?: "")
            } ?: "-",
            car.speedCamera != null,
        )
    }
    SectionLabel(stringResource(R.string.common_navigation_notification))
    SettingsCard {
        if (seen == null) {
            Note(stringResource(R.string.canbox_test_no_notification_seen_yet_start))
            return@SettingsCard
        }
        Check(stringResource(R.string.canbox_test_app), seen.app, null)
        Check(stringResource(R.string.canbox_test_title), seen.title.ifBlank { "-" }, null)
        Check(stringResource(R.string.canbox_test_text), seen.text.ifBlank { "-" }, null)
        Check(stringResource(R.string.canbox_test_header), seen.subText.ifBlank { "-" }, null)
        if (navigation == null) {
            Note(stringResource(R.string.canbox_test_guidance_has_ended_or_no))
        } else {
            Check(stringResource(R.string.canbox_test_read_next_turn), navigation.metersToTurn?.let { stringResource(R.string.common_m_2, it) } ?: "-", navigation.metersToTurn != null)
            Check(stringResource(R.string.canbox_test_read_maneuver), navigation.maneuver?.title ?: "-", navigation.maneuver != null)
            Check(stringResource(R.string.canbox_test_read_road), navigation.road.ifBlank { "-" }, navigation.road.isNotBlank())
            Check(stringResource(R.string.canbox_test_read_left), stringResource(R.string.canbox_test_m_min, navigation.metersLeft ?: "-", navigation.minutesLeft ?: "-"), navigation.metersLeft != null)
        }
        val icon = seen.icon
        val signature = seen.iconSignature
        if (icon != null && signature != null) {
            Note(
                stringResource(R.string.canbox_test_arrow_pictures_are_learned_from)
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(icon.asImageBitmap(), contentDescription = stringResource(R.string.canbox_test_arrow_picture), modifier = Modifier.size(64.dp))
                FlowRow(
                    modifier = Modifier.padding(start = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Maneuver.entries.forEach { maneuver ->
                        val isSelected = icons[signature] == maneuver
                        FilterChip(
                            selected = isSelected,
                            onClick = { viewModel.setIcon(signature, maneuver.takeUnless { isSelected }) },
                            label = { Text(maneuver.title) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FramesCard(diagnostics: CanboxDiagnostics) {
    SettingsCard {
        if (diagnostics.data.isEmpty()) {
            Note(stringResource(R.string.canbox_test_nothing_being_sent_nothing_ticked))
        }
        diagnostics.data.forEach { (canId, data) ->
            Text(
                text = id(canId) + "  " + data.joinToString(" ") { "%02x".format(it) },
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

private fun id(canId: Int) = "0x%03X".format(canId)

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.width(220.dp))
}

@Composable
private fun NumberField(label: String, value: Int, onChange: (Int) -> Unit) {
    var text by remember { mutableStateOf(value.toString()) }
    NumberBox(label, text) { entered ->
        text = entered
        entered.toIntOrNull()?.let(onChange)
    }
}

@Composable
private fun NumberBox(label: String, text: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = text,
        onValueChange = { onChange(it.filter(Char::isDigit).take(6)) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.width(140.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomFramesCard(
    customFrames: List<CustomCanboxFrame>,
    viewModel: CanboxViewModel,
) {
    SettingsCard {
        Note(
            stringResource(R.string.canbox_test_add_your_own_can_frames, CanboxProtocol.CUSTOM_SLOTS),
        )
        if (customFrames.isEmpty()) {
            Note(stringResource(R.string.canbox_test_no_custom_frames_added_yet))
        }
    }

    customFrames.forEach { frame ->
        SettingsCard {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                // Keyed on the frame, not its ID: the text is what the user typed and is never rewritten.
                var canIdText by remember(frame.id) { mutableStateOf("%03X".format(frame.canId)) }
                OutlinedTextField(
                    value = canIdText,
                    onValueChange = { entered ->
                        canIdText = entered
                        val parsed = entered.trim().removePrefix("0x").removePrefix("0X").toIntOrNull(16)
                        if (parsed != null && parsed in 0..CanboxProtocol.CUSTOM_ID_MAX) {
                            viewModel.updateCustomFrame(frame.id, parsed, frame.data, frame.enabled)
                        }
                    },
                    label = { Text("CAN ID") },
                    singleLine = true,
                    // Anything else than 0x000 to 0x7FF is not applied.
                    prefix = { Text("0x") },
                    isError = canIdText.trim().removePrefix("0x").removePrefix("0X").toIntOrNull(16)
                        .let { it == null || it !in 0..CanboxProtocol.CUSTOM_ID_MAX },
                    modifier = Modifier.width(120.dp),
                )
                val isKnown = frame.canId in CanboxProtocol.SLOT_IDS.take(CanboxProtocol.DATA_SLOTS)
                val isOverflow = !isKnown && frame.enabled && customFrames.filter {
                    it.enabled && it.isValidId && it.canId !in CanboxProtocol.SLOT_IDS.take(CanboxProtocol.DATA_SLOTS)
                }.distinctBy { it.canId }.indexOfFirst { it.canId == frame.canId } >= CanboxProtocol.CUSTOM_SLOTS
                Text(
                    text = when {
                        !frame.isValidId -> stringResource(R.string.canbox_test_id_above_0x7ff)
                        isOverflow -> stringResource(R.string.canbox_test_more_than_custom_ids_not, CanboxProtocol.CUSTOM_SLOTS)
                        isKnown -> stringResource(R.string.canbox_test_replaces_boxs_slot)
                        else -> ""
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isKnown && frame.isValidId) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(start = 8.dp).weight(1f),
                )
                TextButton(onClick = { viewModel.deleteCustomFrame(frame.id) }) {
                    Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error)
                }
                Switch(
                    checked = frame.enabled,
                    onCheckedChange = { viewModel.setCustomFrameEnabled(frame.id, it) },
                    modifier = Modifier.padding(start = 8.dp),
                )
            }

            val labels = if (frame.canId in CanboxProtocol.SLOT_IDS) FrameDocs.bytes(frame.canId) else List(8) { stringResource(R.string.canbox_test_your_data) }
            for (i in 0 until 8) {
                val label = labels[i]
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("b$i", fontFamily = FontFamily.Monospace, modifier = Modifier.width(32.dp))
                    Text("%02x".format(frame.data[i]), fontFamily = FontFamily.Monospace, modifier = Modifier.width(36.dp))
                    Note(
                        if (frame.canId == 0x115 && i == 0) FrameDocs.displayName(frame.data[0]) + " - " + label
                        else label.ifEmpty { "fixed" },
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        val newData = frame.data.toMutableList().also { it[i] = (it[i] - 1) and 0xFF }
                        viewModel.updateCustomFrame(frame.id, frame.canId, newData, frame.enabled)
                    }) { Text("-") }
                    HexBox(frame.data[i]) { v ->
                        val newData = frame.data.toMutableList().also { it[i] = v }
                        viewModel.updateCustomFrame(frame.id, frame.canId, newData, frame.enabled)
                    }
                    TextButton(onClick = {
                        val newData = frame.data.toMutableList().also { it[i] = (it[i] + 1) and 0xFF }
                        viewModel.updateCustomFrame(frame.id, frame.canId, newData, frame.enabled)
                    }) { Text("+") }
                }
            }
            if (frame.canId == 0x115) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FrameDocs.QUICK_PICKS.forEach { (title, type, direction) ->
                        FilterChip(
                            selected = frame.data[0] == type,
                            onClick = {
                                val newData = frame.data.toMutableList().also { it[0] = type; it[3] = direction }
                                viewModel.updateCustomFrame(frame.id, frame.canId, newData, frame.enabled)
                            },
                            label = { Text(title) },
                        )
                    }
                }
            }
        }
    }

    SettingsCard {
        FilledTonalButton(onClick = { viewModel.addCustomFrame(0x115, List(8) { 0 }) }) {
            Text(stringResource(R.string.canbox_test_add_custom_frame))
        }
    }
}
