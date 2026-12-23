package de.marcely.fytplusplus.ui.features.canbox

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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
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
import de.marcely.fytplusplus.canbus.tunnel.withIcon
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.SectionLabel
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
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
    var simOn by remember { mutableStateOf(emptySet<String>()) }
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
                title = { Text("Canbox connection and tests") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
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
            SectionLabel("Connection")
            ConnectionCard(status, diagnostics)

            SectionLabel("Simulated head unit")
            SimulationCard(
                status, diagnostics, values, onValues = { values = it }, viewModel,
                on = simOn, onOn = { simOn = it }, manual = simManual, onManual = { simManual = it },
                onOpenLab = { isLabOpen = true },
            )

            SectionLabel("Arrow codes")
            ArrowCodesCard(uiState.arrows, viewModel)

            SectionLabel("What the head unit reports")
            InputsCard(diagnostics, uiState.hasNotificationAccess, viewModel::allowNotifications)

            SectionLabel("Navigation")
            NavigationCard(diagnostics, uiState.icons, viewModel)

            SectionLabel("Custom frames")
            CustomFramesCard(uiState.customFrames, viewModel)

            SectionLabel("Frames given to the canbox")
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
            "1. Head unit service",
            when {
                status == CanboxStatus.NO_HEAD_UNIT -> "not reachable"
                canbusId != null -> "connected"
                else -> "waiting"
            },
            when {
                status == CanboxStatus.NO_HEAD_UNIT -> false
                canbusId != null -> true
                else -> null
            },
        )
        Check(
            "2. Car profile (protocol ${CanboxProtocol.PROTOCOL})",
            if (canbusId == null) "unknown" else "car ${canbusId shr 16}, protocol ${canbusId and 0xFFFF}",
            canbusId?.let { it and 0xFFFF == CanboxProtocol.PROTOCOL },
        )
        Check(
            "3. Patched firmware answers",
            when {
                reply == null -> "no answer"
                reply.version != CanboxProtocol.VERSION -> "version ${reply.version}: flash the current file"
                else -> "version ${reply.version}, ${diagnostics.replyAgeMs?.div(1000) ?: 0} s ago"
            },
            reply?.let { it.version == CanboxProtocol.VERSION } ?: false,
        )
        Check(
            "4. Car bus",
            if (reply == null) "unknown" else "${reply.busKbit} kbit/s, " + if (reply.isBusReady) "ready" else "asleep",
            reply?.let { it.isBusReady && it.busKbit == 100 },
        )
        val missing = diagnostics.commandsSent - diagnostics.commandsReceived
        Check(
            "5. Commands arriving",
            if (reply == null) "-" else "${diagnostics.commandsReceived} of ${diagnostics.commandsSent}",
            // The answer can overtake a command or two.
            reply?.let { missing <= 3 },
        )
        Check(
            "6. Frames on the car bus",
            if (reply == null) "-" else "${reply.framesSent} sent, ${reply.framesFailed} failed",
            reply?.let { it.framesFailed == 0 },
        )
        Check(
            "7. Frames the box repeats now",
            if (reply == null || reply.heldIds.isEmpty()) "none" else reply.heldIds.joinToString { id(it) },
            null,
        )
        Note("The counters are the box's own since it got power. Nothing needs to be ticked for this check.")
    }
}

/** A switch of the simulation: the frames it sends, and the options that shape them. */
private class SimGroup(val title: String, val extras: List<CanboxExtra>)

private val SIM_GROUPS = listOf(
    SimGroup("Audio source", listOf(CanboxExtra.AUDIO_SOURCE, CanboxExtra.RADIO_PRESET)),
    SimGroup("Audio titles", listOf(CanboxExtra.FM_NAME, CanboxExtra.DAB_NAME, CanboxExtra.TRACK_TITLE, CanboxExtra.USB_TITLE)),
    SimGroup("Phone call", listOf(CanboxExtra.CALL_STATE, CanboxExtra.CALL_NUMBER, CanboxExtra.CALL_NAME)),
    SimGroup("Turn arrows", listOf(CanboxExtra.TURN_ARROWS)),
    SimGroup("Trip and destination", listOf(CanboxExtra.TRIP, CanboxExtra.DESTINATION)),
    SimGroup("Speed limit and cameras", listOf(CanboxExtra.SPEED_LIMIT, CanboxExtra.SPEED_CAMERA)),
    SimGroup("Compass heading", listOf(CanboxExtra.HEADING)),
    SimGroup("Language and volume", listOf(CanboxExtra.LANGUAGE_VOLUME)),
    SimGroup("Head unit identity", listOf(CanboxExtra.IDENTITY)),
    SimGroup("Unused OEM frames", listOf(CanboxExtra.IDLE_FRAMES)),
    SimGroup("Network management replay", listOf(CanboxExtra.NETWORK_MANAGEMENT)),
)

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
    on: Set<String>,
    onOn: (Set<String>) -> Unit,
    manual: Map<Int, IntArray>,
    onManual: (Map<Int, IntArray>) -> Unit,
    onOpenLab: () -> Unit,
) {
    val context = LocalContext.current
    val selected = SIM_GROUPS.filter { it.title in on }.flatMap { it.extras }.toSet()

    LaunchedEffect(selected, values, manual) {
        viewModel.simulate(context, selected, values, manual.mapValues { (_, v) -> ByteArray(8) { v[it].toByte() } })
    }

    SettingsCard {
        Note(
            "Each switch keeps the frames of its group on the car's bus like the real head unit does, and follows " +
                "the options below it. Test with the car parked."
        )
        if (status != CanboxStatus.RUNNING) Notice("Not ready", "Steps 1 to 4 above have to work first.")
    }

    SIM_GROUPS.forEach { group ->
        val isOn = group.title in on
        val ids = group.extras.flatMap { it.ids }.distinct()
        val alsoSent = group.extras.flatMap { CanboxTest.companions(it) }.toSet() - group.extras.toSet()
        SettingsCard {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(group.title, style = MaterialTheme.typography.titleMedium)
                    Note(ids.joinToString { id(it) })
                }
                Switch(checked = isOn, onCheckedChange = { checked ->
                    onOn(if (checked) on + group.title else on - group.title)
                    if (!checked) onManual(manual - ids.toSet())
                })
            }
            if (isOn && alsoSent.isNotEmpty()) {
                Note("Also sends: " + alsoSent.joinToString { it.title } + " (the OEM unit sends these along).")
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
                    "The lab tries the turn frame's other fields (side streets, units, tenths), frames the bench " +
                        "recordings never had, the Android Auto, CarPlay and turn-by-turn text channels, and call states."
                )
                FilledTonalButton(onClick = onOpenLab) { Text("Open the turn-by-turn lab") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GroupOptions(group: SimGroup, values: TestValues, onValues: (TestValues) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (group.title) {
            "Audio source" -> {
                SimSource.entries.forEach { source ->
                    FilterChip(
                        selected = values.source == source,
                        onClick = { onValues(values.copy(source = source)) },
                        label = { Text(source.title) },
                    )
                }
                NumberField("FM (10 kHz)", values.frequency) { onValues(values.copy(frequency = it)) }
                NumberField("AM (kHz)", values.amFrequency) { onValues(values.copy(amFrequency = it)) }
                NumberField("Station button", values.preset) { onValues(values.copy(preset = it.coerceIn(1, 6))) }
            }
            "Audio titles" -> {
                Field("Station name (FM)", values.stationName) { onValues(values.copy(stationName = it)) }
                Field("Title (DAB, Bluetooth, USB)", values.title) { onValues(values.copy(title = it)) }
                Note("Which one shows follows the source chosen under Audio source.")
            }
            "Phone call" -> {
                CallPhase.entries.forEach { phase ->
                    FilterChip(
                        selected = values.callPhase == phase,
                        onClick = { onValues(values.copy(callPhase = phase)) },
                        label = { Text(phase.title) },
                    )
                }
                Field("Caller name", values.callerName) { onValues(values.copy(callerName = it)) }
                Field("Caller number", values.callerNumber) { onValues(values.copy(callerNumber = it)) }
            }
            "Turn arrows" -> {
                Maneuver.entries.forEach { maneuver ->
                    FilterChip(
                        selected = values.maneuver == maneuver,
                        onClick = { onValues(values.copy(maneuver = maneuver)) },
                        label = { Text(maneuver.title) },
                    )
                }
                NumberField("Metres to turn", values.metersToTurn) { onValues(values.copy(metersToTurn = it)) }
            }
            "Trip and destination" -> {
                Field("Road (destination)", values.road) { onValues(values.copy(road = it)) }
                NumberField("Metres left", values.metersLeft) { onValues(values.copy(metersLeft = it)) }
                NumberField("Minutes left", values.minutesLeft) { onValues(values.copy(minutesLeft = it)) }
            }
            "Speed limit and cameras" -> NumberField("Speed limit", values.speedLimit) { onValues(values.copy(speedLimit = it)) }
            "Compass heading" -> {
                Text("Heading: ${values.heading} deg", modifier = Modifier.width(160.dp))
                Slider(
                    value = values.heading.toFloat(),
                    onValueChange = { onValues(values.copy(heading = it.toInt())) },
                    valueRange = 0f..359f,
                    modifier = Modifier.width(360.dp),
                )
            }
            "Language and volume" -> {
                Text("Volume: ${values.volume} of 35", modifier = Modifier.width(160.dp))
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
                Text("By hand")
                Switch(
                    checked = manual != null,
                    onCheckedChange = { onManual(if (it) IntArray(8) { i -> sent[i].toInt() and 0xFF } else null) },
                    modifier = Modifier.padding(start = 8.dp),
                )
            } else {
                Note("Text, UTF-16 (set by its option)")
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
                    "Display type 0D shows arrows (direction 0 forward, 3-15 right, 1B-2D left in 22.5 deg steps, 18 none). " +
                        "Other types: 19 split, 20/21 roundabout, 2B-2E highways, 40+ highway view (see CanboxFrames). Types 11-14, 17 and 18 show a crossing: direction 0-2 forward, 0C-0E right and 24-26 left into it. " +
                        "Side streets and the other fields: see the turn-by-turn lab."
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
            "The direction code each maneuver sends (byte 3 of 0x115, display type 0D). Right turns are 3 per 22.5 deg " +
                "(3 to 15), left turns 2D down to 1B, 0 is forward and 18 no arrow; other values are not saved. Roundabouts, forks and arrival pick their own display type."
        )
        // The others pick a view of their own: no 0x0D arrow code to set.
        Maneuver.entries.filter { TurnViews.usesArrow(it) }.forEach { maneuver ->
            var text by remember(maneuver) { mutableStateOf((arrows[maneuver] ?: 0).toString()) }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(maneuver.title, modifier = Modifier.weight(1f))
                NumberBox("Code", text) { entered ->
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
        Note("Play something, tune the radio or make a call, and check that it shows up here.")
        if (!hasNotificationAccess) {
            Notice("Allow notification access", "Media titles and navigation can't be read without it.") {
                NoticeAction("Allow", onAllow)
            }
        }
        Check("Active app (FYT id)", car.appId.toString(), null)
        Check("Radio", "${car.frequency ?: "-"} ${car.stationName}", null)
        Check("Media app", car.mediaPackage ?: "nothing playing", null)
        Check("Media title", car.mediaTitle ?: "-", null)
        Check("Bluetooth music title", car.bluetoothTitle.ifBlank { "-" }, null)
        Check("Phone state", "${car.phoneState} " + PHONE_STATES.getOrElse(car.phoneState) { "" }, null)
        Check("Caller", listOf(car.phoneName, car.phoneNumber).filter { it.isNotBlank() }.joinToString().ifBlank { "-" }, null)
        Check("Volume", "${car.volume} of ${car.volumeMax}", null)
        Check("Heading", car.heading?.let { "${it.toInt()} deg" } ?: "-", null)
        Check("Speed limit from another app", car.speedLimit?.toString() ?: "-", null)
    }
}

private val PHONE_STATES = listOf("disconnected", "linking", "connected", "dialing", "ringing", "talking", "pairing")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NavigationCard(
    diagnostics: CanboxDiagnostics,
    icons: Map<Long, Maneuver>,
    viewModel: CanboxViewModel,
) {
    // Read on every refresh of the diagnostics.
    val seen: SeenNavigation? = diagnostics.let { CanboxNotificationListener.lastSeen }
    val navigation = diagnostics.car.navigation?.withIcon(icons)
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
        Note("What the car is given, from all of them together:")
        val car = diagnostics.car
        val merged = car.navigation
        Check("Turn in", merged?.metersToTurn?.let { "$it m" } ?: "-", merged?.metersToTurn != null)
        Check("Maneuver", merged?.maneuver?.title ?: "-", merged?.maneuver != null)
        Check("Road", merged?.road?.ifBlank { null } ?: "-", merged?.road?.isNotBlank() == true)
        Check("Left", "${merged?.metersLeft ?: "-"} m, ${merged?.minutesLeft ?: "-"} min", merged?.metersLeft != null)
        Check("Destination", car.destination ?: merged?.destination ?: "-", (car.destination ?: merged?.destination) != null)
        Check(
            "Speed limit",
            car.speedLimit?.let { "$it ${if (car.isSpeedLimitMph) "mph" else "km/h"}" } ?: "-",
            car.speedLimit != null,
        )
        Check(
            "Speed camera",
            car.speedCamera?.let { c ->
                c.kind.title + (c.limitKmh?.let { ", $it km/h" } ?: "") + (c.metersAway?.let { ", in $it m" } ?: "")
            } ?: "-",
            car.speedCamera != null,
        )
    }
    SectionLabel("Navigation notification")
    SettingsCard {
        if (seen == null) {
            Note("No notification seen yet. Start guidance in Google Maps (also the patched one) or OsmAnd.")
            return@SettingsCard
        }
        Check("App", seen.app, null)
        Check("Title", seen.title.ifBlank { "-" }, null)
        Check("Text", seen.text.ifBlank { "-" }, null)
        Check("Header", seen.subText.ifBlank { "-" }, null)
        if (navigation == null) {
            Note("Guidance has ended, or no distance could be read from it.")
        } else {
            Check("Read: to next turn", navigation.metersToTurn?.let { "$it m" } ?: "-", navigation.metersToTurn != null)
            Check("Read: maneuver", navigation.maneuver?.title ?: "-", navigation.maneuver != null)
            Check("Read: road", navigation.road.ifBlank { "-" }, navigation.road.isNotBlank())
            Check("Read: left", "${navigation.metersLeft ?: "-"} m, ${navigation.minutesLeft ?: "-"} min", navigation.metersLeft != null)
        }
        val icon = seen.icon
        val signature = seen.iconSignature
        if (icon != null && signature != null) {
            Note(
                "Arrow pictures are learned from steps whose text names the maneuver. If this one is missing " +
                    "or wrong, choose what it means."
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(icon.asImageBitmap(), contentDescription = "Arrow picture", modifier = Modifier.size(64.dp))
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
            Note("Nothing is being sent: nothing is ticked or tested.")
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
            "Add your own CAN frames with any ID (0x000 to 0x7FF) and 8 bytes. While switched on they are sent " +
                "every 200 ms, as long as the canbox features or this screen run. IDs the box has a slot for " +
                "(see the frame list) replace what that slot sends; at most ${CanboxProtocol.CUSTOM_SLOTS} other " +
                "IDs can be sent at once. Needs the current canbox firmware.",
        )
        if (customFrames.isEmpty()) {
            Note("No custom frames added yet.")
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
                        !frame.isValidId -> " (ID above 0x7FF)"
                        isOverflow -> " (more than ${CanboxProtocol.CUSTOM_SLOTS} custom IDs on: not sent)"
                        isKnown -> " (replaces the box's slot)"
                        else -> ""
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isKnown && frame.isValidId) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(start = 8.dp).weight(1f),
                )
                TextButton(onClick = { viewModel.deleteCustomFrame(frame.id) }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
                Switch(
                    checked = frame.enabled,
                    onCheckedChange = { viewModel.setCustomFrameEnabled(frame.id, it) },
                    modifier = Modifier.padding(start = 8.dp),
                )
            }

            val labels = if (frame.canId in CanboxProtocol.SLOT_IDS) FrameDocs.bytes(frame.canId) else List(8) { "your data" }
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
            Text("Add custom frame")
        }
    }
}
