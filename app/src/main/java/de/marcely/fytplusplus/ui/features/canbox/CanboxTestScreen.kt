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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
import de.marcely.fytplusplus.canbus.tunnel.CanboxDiagnostics
import de.marcely.fytplusplus.canbus.tunnel.CanboxEngine
import de.marcely.fytplusplus.canbus.tunnel.CanboxExtra
import de.marcely.fytplusplus.canbus.tunnel.CanboxNotificationListener
import de.marcely.fytplusplus.canbus.tunnel.CanboxProtocol
import de.marcely.fytplusplus.canbus.tunnel.CanboxStatus
import de.marcely.fytplusplus.canbus.tunnel.CanboxTest
import de.marcely.fytplusplus.canbus.tunnel.Maneuver
import de.marcely.fytplusplus.canbus.tunnel.SeenNavigation
import de.marcely.fytplusplus.canbus.tunnel.DrivebyNavigation
import de.marcely.fytplusplus.canbus.tunnel.TestValues
import de.marcely.fytplusplus.canbus.tunnel.withIcon
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.SectionLabel
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CanboxTestScreen(onBack: () -> Unit) {
    val viewModel: CanboxViewModel = viewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val diagnostics by viewModel.diagnostics.collectAsStateWithLifecycle()
    var values by remember { mutableStateOf(TestValues()) }

    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose { }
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
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SectionLabel("Connection")
            ConnectionCard(status, diagnostics)

            SectionLabel("Test each feature")
            TestCard(status, diagnostics, uiState.arrows, values, onValues = { values = it }, viewModel)

            SectionLabel("Arrow codes")
            ArrowCodesCard(status, uiState.arrows, values, viewModel)

            SectionLabel("What the head unit reports")
            InputsCard(diagnostics, uiState.hasNotificationAccess, viewModel::allowNotifications)

            SectionLabel("Navigation")
            NavigationCard(diagnostics, uiState.icons, viewModel)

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
            false -> StatusTone.WARNING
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TestCard(
    status: CanboxStatus,
    diagnostics: CanboxDiagnostics,
    arrows: Map<Maneuver, Int>,
    values: TestValues,
    onValues: (TestValues) -> Unit,
    viewModel: CanboxViewModel,
) {
    val context = LocalContext.current
    val canTest = status == CanboxStatus.RUNNING
    SettingsCard {
        Note(
            "A test puts made up values on the car's bus for ${CanboxEngine.TEST_MS / 1000} seconds, whether the " +
                "feature is ticked or not. Test with the car parked."
        )
        if (!canTest) Note("Tests need steps 1 to 4 above to be green.", tone = StatusTone.WARNING)

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("Title", values.title) { onValues(values.copy(title = it)) }
            Field("Station name", values.stationName) { onValues(values.copy(stationName = it)) }
            NumberField("FM (10 kHz)", values.frequency) { onValues(values.copy(frequency = it)) }
            NumberField("Station button", values.preset) { onValues(values.copy(preset = it.coerceIn(1, 6))) }
            Field("Caller name", values.callerName) { onValues(values.copy(callerName = it)) }
            Field("Caller number", values.callerNumber) { onValues(values.copy(callerNumber = it)) }
            Field("Road", values.road) { onValues(values.copy(road = it)) }
            NumberField("Metres to turn", values.metersToTurn) { onValues(values.copy(metersToTurn = it)) }
            NumberField("Metres left", values.metersLeft) { onValues(values.copy(metersLeft = it)) }
            NumberField("Minutes left", values.minutesLeft) { onValues(values.copy(minutesLeft = it)) }
            NumberField("Speed limit", values.speedLimit) { onValues(values.copy(speedLimit = it)) }
            NumberField("Heading (deg)", values.heading) { onValues(values.copy(heading = it)) }
            NumberField("Volume (0-40)", values.volume) { onValues(values.copy(volume = it.coerceIn(0, 40))) }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // The network management replay is left out: it has to be a deliberate choice.
            FilledTonalButton(
                enabled = canTest,
                onClick = {
                    viewModel.test(context, CanboxExtra.entries - CanboxExtra.NETWORK_MANAGEMENT, values)
                },
            ) { Text("Run all tests") }
            TextButton(enabled = diagnostics.testing != null, onClick = { viewModel.stopTest(context) }) {
                Text("Stop")
            }
        }

        CanboxExtra.entries.forEach { extra ->
            val isRunning = diagnostics.testing == extra
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(extra.title, style = MaterialTheme.typography.titleSmall)
                    Note(CanboxTest.expectation(extra, values))
                    if (isRunning) Note("Running. " + sentState(extra, diagnostics), tone = StatusTone.ACTIVE)
                }
                TextButton(enabled = canTest, onClick = { viewModel.test(context, listOf(extra), values) }) {
                    Text(if (isRunning) "Again" else "Test")
                }
            }
        }
        Note("The U-turn test uses the known code ${arrows[Maneuver.U_TURN] ?: 36}; other arrows are tried below.")
    }
}

/** Whether the box confirms what a running test gave it. */
private fun sentState(extra: CanboxExtra, diagnostics: CanboxDiagnostics): String {
    val reply = diagnostics.reply ?: return ""
    // Texts and one-time events are sent once; only repeated frames stay listed by the box.
    val repeated = extra.ids.filter { CanboxProtocol.slot(it) < TEXT_SLOT_START && it != EVENT_ID }
    return when {
        repeated.isEmpty() -> "Text handed to the canbox."
        reply.heldIds.containsAll(repeated) -> "The canbox confirms it is sending ${repeated.size} frame(s)."
        else -> "Waiting for the canbox to confirm..."
    }
}

private val TEXT_SLOT_START = CanboxProtocol.slot(0x485)
private const val EVENT_ID = 0x0FA

@Composable
private fun ArrowCodesCard(status: CanboxStatus, arrows: Map<Maneuver, Int>, values: TestValues, viewModel: CanboxViewModel) {
    val context = LocalContext.current
    SettingsCard {
        Note(
            "Only the U-turn (36) is known. Enter a number, press Show, look at the cluster and keep the number " +
                "for the maneuver it shows. 0 shows no arrow."
        )
        var probe by rememberSaveable { mutableStateOf("1") }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val code = probe.toIntOrNull()?.takeIf { it <= 255 }
            fun show(value: Int) = viewModel.test(context, listOf(CanboxExtra.TURN_ARROWS), values, value)
            NumberBox("Try code", probe) { probe = it }
            FilledTonalButton(enabled = status == CanboxStatus.RUNNING && code != null, onClick = { show(code!!) }) {
                Text("Show")
            }
            TextButton(
                enabled = status == CanboxStatus.RUNNING,
                onClick = {
                    val next = ((code ?: 0) + 1) and 0xFF
                    probe = next.toString()
                    show(next)
                },
            ) { Text("Show next") }
        }
        Maneuver.entries.forEach { maneuver ->
            var text by remember(maneuver) { mutableStateOf((arrows[maneuver] ?: 0).toString()) }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(maneuver.title, modifier = Modifier.weight(1f))
                NumberBox("Code", text) { entered ->
                    text = entered
                    entered.toIntOrNull()?.takeIf { it <= 255 }?.let { viewModel.setArrow(maneuver, it) }
                }
            }
        }
    }
}

@Composable
private fun InputsCard(diagnostics: CanboxDiagnostics, hasNotificationAccess: Boolean, onAllow: () -> Unit) {
    val car = diagnostics.car
    SettingsCard {
        Note("Play something, tune the radio or make a call, and check that it shows up here.")
        if (!hasNotificationAccess) {
            Note("No notification access: media titles and navigation can't be read.", tone = StatusTone.WARNING)
            TextButton(onClick = onAllow) { Text("Allow") }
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
    val sources = remember(diagnostics) { viewModel.sourceStatuses() }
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
