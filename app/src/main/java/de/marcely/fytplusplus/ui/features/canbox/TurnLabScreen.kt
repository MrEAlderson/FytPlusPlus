package de.marcely.fytplusplus.ui.features.canbox

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.marcely.fytplusplus.canbus.tunnel.CallPhase
import de.marcely.fytplusplus.canbus.tunnel.CanboxDiagnostics
import de.marcely.fytplusplus.canbus.tunnel.CanboxExtra
import de.marcely.fytplusplus.canbus.tunnel.CanboxProtocol
import de.marcely.fytplusplus.canbus.tunnel.CanboxStatus
import de.marcely.fytplusplus.canbus.tunnel.FrameLab
import de.marcely.fytplusplus.canbus.tunnel.FrameLab.TurnFrame
import de.marcely.fytplusplus.canbus.tunnel.TestValues
import de.marcely.fytplusplus.ui.components.Note
import de.marcely.fytplusplus.ui.components.Notice
import de.marcely.fytplusplus.ui.components.SectionLabel
import de.marcely.fytplusplus.ui.components.SettingsCard
import de.marcely.fytplusplus.ui.components.StatusTone
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Everything set in the lab; kept by the test screen, so it survives going back and forth. */
data class LabState(
    val isTurnOn: Boolean = false,
    val turn: TurnFrame = TurnFrame(),
    val barPercent: Int = 70,
    val referenceOn: Set<Int> = emptySet(),
    val referenceValues: Map<Int, Map<String, Int>> = emptyMap(),
    val textOn: Set<Int> = emptySet(),
    /** Channels that send only a first frame, to see whether the cluster answers. */
    val textProbe: Set<Int> = emptySet(),
    val texts: Map<Int, String> = emptyMap(),
    /** Bytes in hex put before the text, per channel. */
    val prefixes: Map<Int, String> = emptyMap(),
    val isCallOn: Boolean = false,
    val callPhase: CallPhase = CallPhase.RINGING,
    /** Byte 0 of 0x122 instead of what the planner picks; null keeps it. */
    val callSource: Int? = null,
) {
    fun referenceFrames(): Map<Int, ByteArray> = FrameLab.REFERENCE_FRAMES
        .filter { it.id in referenceOn }
        .associate { it.id to it.bytes(referenceValues[it.id].orEmpty()) }

    fun textFrames(): Map<Int, ByteArray> = FrameLab.TEXT_CHANNELS
        .filter { it.id in textOn }
        .associate { channel ->
            var payload = FrameLab.payload(texts[channel.id] ?: DEFAULT_TEXT, parseHex(prefixes[channel.id].orEmpty()))
            // A first frame is only valid for more than 7 bytes: spaces make up the rest.
            if (channel.id in textProbe) while (payload.size < 8) payload += " ".toByteArray(Charsets.UTF_16LE)
            channel.id to if (channel.id in textProbe) FrameLab.firstFrame(payload)
            else FrameLab.singleFrame(payload) ?: FrameLab.firstFrame(payload)
        }

    val watchIds: Set<Int>
        get() = if (textOn.isEmpty()) emptySet() else FrameLab.TEXT_CHANNELS.map { it.answerId }.toSet()

    companion object {
        const val DEFAULT_TEXT = "Hi!"

        fun parseHex(text: String): ByteArray =
            text.filter { it in "0123456789abcdefABCDEF" }.chunked(2).filter { it.length == 2 }
                .map { it.toInt(16).toByte() }.toByteArray()
    }
}

/**
 * The lab of the turn-by-turn tests: every field of 0x115, frames of the reference DBC that the bench
 * recordings don't have, the Android Auto, CarPlay and turn-by-turn text channels, and call states.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TurnLabScreen(
    state: LabState,
    onState: (LabState) -> Unit,
    values: TestValues,
    onValues: (TestValues) -> Unit,
    status: CanboxStatus,
    diagnostics: CanboxDiagnostics,
    viewModel: CanboxViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    BackHandler(onBack = onBack)

    LaunchedEffect(state, values) {
        val extras = buildSet {
            if (state.isTurnOn) add(CanboxExtra.TURN_ARROWS)
            if (state.isCallOn) addAll(listOf(CanboxExtra.CALL_STATE, CanboxExtra.CALL_NUMBER, CanboxExtra.CALL_NAME))
        }
        val manual = buildMap {
            if (state.isTurnOn) {
                put(0x115, state.turn.bytes())
                put(0x123, FrameLab.bar(state.barPercent))
            }
            val source = state.callSource
            if (state.isCallOn && source != null) {
                put(0x122, byteArrayOf(source.toByte(), 0xC1.toByte(), -1, -1, -1, -1, -1, -1))
            }
        }
        viewModel.simulate(context, extras, values.copy(callPhase = state.callPhase), manual)
        viewModel.lab(context, state.referenceFrames() + state.textFrames(), state.watchIds)
    }
    DisposableEffect(Unit) {
        onDispose { viewModel.lab(context, emptyMap(), emptySet()) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Turn-by-turn lab") },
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
            SettingsCard {
                Note(
                    "Fields and frames the OEM unit never used on the bench, with what other people found on " +
                        "newer Hyundai and Kia units. Each switch keeps its frames on the bus while this page is " +
                        "open. Test with the car parked and write down what the cluster shows."
                )
                if (status != CanboxStatus.RUNNING) {
                    Notice("The canbox isn't connected", "See the connection check on the previous page.")
                }
            }

            SectionLabel("Turn frame 0x115, all fields")
            TurnFrameCard(state, onState, diagnostics)

            SectionLabel("Frames not in the bench recordings")
            ReferenceFramesCards(state, onState, diagnostics)

            SectionLabel("Text channels: Android Auto, CarPlay, turn-by-turn")
            TextChannelCards(state, onState, diagnostics, viewModel)

            SectionLabel("Calls")
            CallCard(state, onState, values, onValues, diagnostics)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TurnFrameCard(state: LabState, onState: (LabState) -> Unit, diagnostics: CanboxDiagnostics) {
    val turn = state.turn
    fun set(t: TurnFrame) = onState(state.copy(turn = t))

    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Send", style = MaterialTheme.typography.titleMedium)
                Note("0x115 and the bar 0x123, with trip and destination as the OEM unit sends them along.")
            }
            Switch(checked = state.isTurnOn, onCheckedChange = { onState(state.copy(isTurnOn = it)) })
        }
        Hex("0x115", turn.bytes())
        diagnostics.data[0x115]?.let { if (state.isTurnOn) Hex("on the bus", it) }

        Text("Ready made", style = MaterialTheme.typography.titleSmall)
        Chips {
            FrameLab.SCENARIOS.forEach { (title, frame, bar) ->
                FilterChip(
                    selected = turn == frame && state.barPercent == bar,
                    onClick = { onState(state.copy(turn = frame, barPercent = bar)) },
                    label = { Text(title) },
                )
            }
        }

        Text("Byte 0: display type", style = MaterialTheme.typography.titleSmall)
        Note("Labels are the Gen5W decimal names. Only 0D and 20/21 draw side streets.")
        Chips {
            FrameLab.DISPLAY_TYPES.forEach { (code, label) ->
                FilterChip(selected = turn.displayType == code, onClick = { set(turn.copy(displayType = code)) }, label = { Text("%02X %s".format(code, label)) })
            }
            HexField("Type", turn.displayType, 2) { set(turn.copy(displayType = it)) }
        }

        Text("Bytes 1-2: side streets", style = MaterialTheme.typography.titleSmall)
        Note(
            "One bit per road leaving the junction, the route's own road included; the road you come from has " +
                "none. 0 draws a bare arrow. Bit 15 does nothing."
        )
        Chips {
            for (bit in 0..14) {
                val isSet = turn.sideStreets and (1 shl bit) != 0
                val angle = FrameLab.sideStreetAngle(bit)
                FilterChip(
                    selected = isSet,
                    onClick = { set(turn.copy(sideStreets = turn.sideStreets xor (1 shl bit))) },
                    label = { Text("bit $bit: ${angleText(angle)}") },
                )
            }
        }
        Chips {
            listOf("None" to 0, "Crossroad 0811" to FrameLab.CROSSROAD, "T 0810" to 0x0810, "All FFFF" to 0xFFFF).forEach { (title, mask) ->
                FilterChip(selected = turn.sideStreets == mask, onClick = { set(turn.copy(sideStreets = mask)) }, label = { Text(title) })
            }
            HexField("Mask", turn.sideStreets, 4) { set(turn.copy(sideStreets = it)) }
        }

        Text("Byte 3: direction", style = MaterialTheme.typography.titleSmall)
        Note("7.5 degrees per step; the views draw only the 22.5 degree grid (multiples of 3).")
        Chips {
            for (step in 0 until 16) {
                val code = step * 3
                FilterChip(selected = turn.direction == code, onClick = { set(turn.copy(direction = code)) }, label = { Text("%02X %s".format(code, angleText(step * 22.5))) })
            }
            Stepper("Raw", turn.direction, 0xFF, isHex = true) { set(turn.copy(direction = it)) }
        }

        Text("Bytes 4-5 and 6-7: distance", style = MaterialTheme.typography.titleSmall)
        Chips {
            NumberInput("Distance", turn.distance, 0xFFFF) { set(turn.copy(distance = it)) }
            FrameLab.UNITS.forEachIndexed { i, unit ->
                FilterChip(selected = turn.unit == i, onClick = { set(turn.copy(unit = i)) }, label = { Text("$i $unit") })
            }
            Stepper("Unit", turn.unit, 15) { set(turn.copy(unit = it)) }
        }
        Note("Byte 7 low nibble (\"times\"): probably the tenths, 15 none. Try 1 km with 2: does it show 1.2 km?")
        Chips {
            Stepper("Tenths", turn.decimal, 15) { set(turn.copy(decimal = it)) }
            Stepper("Bar (x10 %)", turn.bar, 15) { set(turn.copy(bar = it)) }
        }

        Text("Byte 6 low nibble: combined side street", style = MaterialTheme.typography.titleSmall)
        Note("On a Gen5W cluster: a second road beside the ramp of the exits 11-14. 1 right, 2 left, 3 both, 4 neither.")
        Chips {
            listOf("0 none", "1 right", "2 left", "3 both", "4 neither").forEachIndexed { i, title ->
                FilterChip(selected = turn.combined == i, onClick = { set(turn.copy(combined = i)) }, label = { Text(title) })
            }
            Stepper("Raw", turn.combined, 15) { set(turn.copy(combined = it)) }
        }

        Text("Bar of 0x123: ${state.barPercent} %", style = MaterialTheme.typography.titleSmall)
        Note("Newer clusters draw their bar from this frame rather than from byte 7 of 0x115.")
        Slider(
            value = state.barPercent.toFloat(),
            onValueChange = { onState(state.copy(barPercent = it.toInt())) },
            valueRange = 0f..100f,
            steps = 9,
        )
    }
}

@Composable
private fun ReferenceFramesCards(state: LabState, onState: (LabState) -> Unit, diagnostics: CanboxDiagnostics) {
    val customCount = (state.referenceFrames() + state.textFrames()).keys.count { id ->
        CanboxProtocol.SLOT_IDS.indexOf(id) !in 0 until CanboxProtocol.DATA_SLOTS
    }
    SettingsCard {
        Note(
            "From the reference DBC. The bench recordings never had them, so the cluster may ignore them. " +
                "IDs the box has no slot for take one of its ${CanboxProtocol.CUSTOM_SLOTS} custom slots, " +
                "together with the custom frames and the text channels."
        )
        if (customCount > CanboxProtocol.CUSTOM_SLOTS) {
            Notice("Too many frames", "$customCount need a custom slot, but only ${CanboxProtocol.CUSTOM_SLOTS} are sent.")
        }
    }
    FrameLab.REFERENCE_FRAMES.forEach { frame ->
        val isOn = frame.id in state.referenceOn
        val signalValues = state.referenceValues[frame.id].orEmpty()
        SettingsCard {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("0x%03X %s".format(frame.id, frame.name), style = MaterialTheme.typography.titleMedium)
                    Note(frame.note)
                }
                Switch(checked = isOn, onCheckedChange = {
                    onState(state.copy(referenceOn = if (it) state.referenceOn + frame.id else state.referenceOn - frame.id))
                })
            }
            if (isOn) {
                Hex("sent", frame.bytes(signalValues))
                frame.signals.forEach { signal ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(signal.name, style = MaterialTheme.typography.bodyMedium)
                            Note("${signal.length} bit, 0-${signal.max}" + if (signal.note.isEmpty()) "" else ", ${signal.note}")
                        }
                        Stepper("Value", signalValues[signal.name] ?: signal.default, signal.max.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) { v ->
                            onState(state.copy(referenceValues = state.referenceValues + (frame.id to signalValues + (signal.name to v))))
                        }
                    }
                }
                if (frame.id == 0x507 && diagnostics.data[0x507] != null) Hex("on the bus", diagnostics.data.getValue(0x507))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TextChannelCards(state: LabState, onState: (LabState) -> Unit, diagnostics: CanboxDiagnostics, viewModel: CanboxViewModel) {
    SettingsCard {
        Note(
            "ISO-TP texts, UTF-16LE like every other text channel. The box can only repeat one frame per ID, so a " +
                "whole text fits in a single frame only up to 3 characters. \"Answer check\" sends just the first " +
                "frame of a longer text: if the cluster supports the channel it answers with flow control " +
                "(30 00 05), as it did on the car for the known channels."
        )
        TextButton(onClick = { viewModel.clearWatched() }) { Text("Forget the answers seen") }
    }
    FrameLab.TEXT_CHANNELS.forEach { channel ->
        val isOn = channel.id in state.textOn
        val isProbe = channel.id in state.textProbe
        val answer = diagnostics.watched[channel.answerId]
        SettingsCard {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("0x%03X %s".format(channel.id, channel.title), style = MaterialTheme.typography.titleMedium)
                    Note(channel.note)
                }
                Switch(checked = isOn, onCheckedChange = {
                    onState(state.copy(textOn = if (it) state.textOn + channel.id else state.textOn - channel.id))
                })
            }
            Chips {
                FilterChip(selected = !isProbe, onClick = { onState(state.copy(textProbe = state.textProbe - channel.id)) }, label = { Text("Short text") })
                FilterChip(selected = isProbe, onClick = { onState(state.copy(textProbe = state.textProbe + channel.id)) }, label = { Text("Answer check") })
                OutlinedTextField(
                    value = state.texts[channel.id] ?: LabState.DEFAULT_TEXT,
                    onValueChange = { onState(state.copy(texts = state.texts + (channel.id to it))) },
                    label = { Text(if (isProbe) "Text" else "Text (3 characters)") },
                    singleLine = true,
                    modifier = Modifier.width(220.dp),
                )
                OutlinedTextField(
                    value = state.prefixes[channel.id].orEmpty(),
                    onValueChange = { entered ->
                        onState(state.copy(prefixes = state.prefixes + (channel.id to entered.filter { it in "0123456789abcdefABCDEF " }.take(8))))
                    },
                    label = { Text("Prefix (hex)") },
                    singleLine = true,
                    modifier = Modifier.width(140.dp),
                )
            }
            if (isOn) state.textFrames()[channel.id]?.let { Hex("sent", it) }
            Check(
                "Cluster's answer on 0x%03X".format(channel.answerId),
                if (answer == null) (if (isOn) "none yet" else "-")
                else answer.data.joinToString(" ") { "%02x".format(it) } + " at " + TIME.format(Date(answer.atMillis)),
                if (answer != null) true else null,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CallCard(
    state: LabState,
    onState: (LabState) -> Unit,
    values: TestValues,
    onValues: (TestValues) -> Unit,
    diagnostics: CanboxDiagnostics,
) {
    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Simulate a call", style = MaterialTheme.typography.titleMedium)
                Note("0x122 source, 0x173 call bit, number on 0x485 and name on 0x4F8, as the app sends them for each state.")
            }
            Switch(checked = state.isCallOn, onCheckedChange = { onState(state.copy(isCallOn = it)) })
        }
        Note(
            "Recorded on the bench, an outgoing call only: 74 dialing, 72 talking, 73 for 2 s after hanging up. " +
                "71 for a ringing call is only assumed. Try the codes while \"ringing\" and note which shows the call."
        )
        Chips {
            CallPhase.entries.forEach { phase ->
                FilterChip(selected = state.callPhase == phase, onClick = { onState(state.copy(callPhase = phase)) }, label = { Text(phase.title) })
            }
        }
        Text("Source code in 0x122 byte 0", style = MaterialTheme.typography.titleSmall)
        Chips {
            FilterChip(selected = state.callSource == null, onClick = { onState(state.copy(callSource = null)) }, label = { Text("As the app picks it") })
            FrameLab.CALL_SOURCES.forEach { (code, title) ->
                FilterChip(selected = state.callSource == code, onClick = { onState(state.copy(callSource = code)) }, label = { Text(title) })
            }
            HexField("Code", state.callSource ?: 0x71, 2) { onState(state.copy(callSource = it)) }
        }
        Chips {
            OutlinedTextField(values.callerName, { onValues(values.copy(callerName = it)) }, label = { Text("Caller name") }, singleLine = true, modifier = Modifier.width(220.dp))
            OutlinedTextField(values.callerNumber, { onValues(values.copy(callerNumber = it)) }, label = { Text("Caller number") }, singleLine = true, modifier = Modifier.width(220.dp))
        }
        if (state.isCallOn) {
            listOf(0x122, 0x173, 0x485, 0x4F8).forEach { id -> diagnostics.data[id]?.let { Hex("0x%03X".format(id), it) } }
        }
    }
}

private val TIME = SimpleDateFormat("HH:mm:ss", Locale.US)

private fun angleText(degrees: Double): String = when {
    degrees.isNaN() -> "-"
    degrees == 0.0 -> "ahead"
    degrees < 180 -> "${fmt(degrees)}° R"
    degrees == 180.0 -> "behind"
    else -> "${fmt(degrees)}° (${fmt(360 - degrees)}° L)"
}

private fun fmt(d: Double) = if (d % 1.0 == 0.0) d.toInt().toString() else d.toString()

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(content: @Composable () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
private fun Hex(label: String, data: ByteArray) {
    Text(
        "$label  " + data.joinToString(" ") { "%02x".format(it) },
        style = MaterialTheme.typography.bodyMedium,
        fontFamily = FontFamily.Monospace,
    )
}

@Composable
private fun Check(label: String, value: String, isGood: Boolean?) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Note(value, tone = if (isGood == true) StatusTone.ACTIVE else StatusTone.NEUTRAL)
    }
}

/** A number typed in; the text follows [value] when it changes from elsewhere (a preset). */
@Composable
private fun NumberInput(label: String, value: Int, max: Int, isHex: Boolean = false, onChange: (Int) -> Unit) {
    val shown = if (isHex) "%X".format(value) else value.toString()
    var text by remember(value) { mutableStateOf(shown) }
    OutlinedTextField(
        value = text,
        onValueChange = { entered ->
            text = entered.filter { if (isHex) it in "0123456789abcdefABCDEF" else it.isDigit() }.take(if (isHex) 4 else 6)
            text.toIntOrNull(if (isHex) 16 else 10)?.takeIf { it in 0..max }?.let(onChange)
        },
        label = { Text(label) },
        singleLine = true,
        prefix = if (isHex) ({ Text("0x") }) else null,
        keyboardOptions = KeyboardOptions(keyboardType = if (isHex) KeyboardType.Ascii else KeyboardType.Number),
        modifier = Modifier.width(140.dp),
    )
}

@Composable
private fun HexField(label: String, value: Int, digits: Int, onChange: (Int) -> Unit) =
    NumberInput(label, value, (1 shl (digits * 4)) - 1, isHex = true, onChange = onChange)

/** A number with - and + buttons. */
@Composable
private fun Stepper(label: String, value: Int, max: Int, isHex: Boolean = false, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { onChange(if (value <= 0) max else value - 1) }) { Text("-") }
        NumberInput(label, value, max, isHex, onChange)
        TextButton(onClick = { onChange(if (value >= max) 0 else value + 1) }) { Text("+") }
    }
}
