package de.marcely.fytplusplus.canbus

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Taps the frames the canbox sends to the head unit, through the FYT MCU service (com.syu.ms).
 *
 * How it works (from the decompiled com.syu.ms):
 * - com.syu.ms exports `com.syu.ms.toolkit` (no permission). Its binder is `com.syu.ipc.IRemoteToolkit`;
 *   transaction 1 (int moduleId) returns a `com.syu.ipc.IRemoteModule`. Module 7 is the canbus module.
 * - Registering a `com.syu.ipc.IModuleCallback` for update code [UPDATE_RAW_FRAME] (1019) turns on ms's
 *   raw forwarding: every canbox frame the MCU delivers (MCU packet type 0xE3) is then also sent to the
 *   callback as ints `[len, cmd, data...]`. ms never turns that forwarding off again until it restarts.
 * - Registering for [UPDATE_CANBUS_ID] (1000) answers right away with the canbus ID set in the head unit
 *   (car << 16 | protocol), and again whenever it changes.
 * - [UPDATE_CUR_SPEED] (1031, `U_CUR_SPEED`) is the car's speed in km/h as the profile's own reader in
 *   ms decodes it; also answered right away, then sent only when it changes.
 *
 * Only the canbox → head unit direction is visible. What the head unit sends to the canbox is not echoed.
 */
class SyuCanbusConnection(
    context: Context,
    private val onFrame: (IntArray) -> Unit,
    /** If set, the car's speed ([UPDATE_CUR_SPEED]) is asked for too. */
    private val onSpeed: ((Int) -> Unit)? = null,
) {
    enum class State { DISCONNECTED, CONNECTING, CONNECTED, NOT_AVAILABLE, FAILED }

    private val _state = MutableStateFlow(State.DISCONNECTED)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _canbusId = MutableStateFlow<Int?>(null)
    /** The canbus ID selected in the head unit's settings; null until com.syu.ms reported it. */
    val canbusId: StateFlow<Int?> = _canbusId.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val link = SyuLink(
        context, "SyuCanbus",
        mapOf(MODULE_CANBUS to listOfNotNull(UPDATE_CANBUS_ID, UPDATE_RAW_FRAME, UPDATE_CUR_SPEED.takeIf { onSpeed != null })),
        onStatus = { status, error ->
            if (status != SyuLink.Status.CONNECTING) _error.value = error
            _state.value = when (status) {
                SyuLink.Status.DISCONNECTED -> State.DISCONNECTED
                SyuLink.Status.CONNECTING -> State.CONNECTING
                SyuLink.Status.CONNECTED -> State.CONNECTED
                SyuLink.Status.NOT_AVAILABLE -> State.NOT_AVAILABLE
                SyuLink.Status.FAILED -> State.FAILED
            }
        },
    ) { _, code, ints, _ ->
        // Floats and strings follow; not used for raw frames.
        // A chunk can be a single byte: the tail of a split frame (see FrameAssembler).
        // Registering answers once with [0] (the current "value"); the assembler drops that.
        if (ints != null && ints.isNotEmpty()) when (code) {
            UPDATE_RAW_FRAME -> onFrame(IntArray(ints.size) { ints[it] and 0xFF })
            UPDATE_CANBUS_ID -> _canbusId.value = ints[0]
            UPDATE_CUR_SPEED -> onSpeed?.invoke(ints[0])
        }
    }

    fun connect() {
        link.connect()
    }

    fun disconnect() = link.disconnect()

    companion object {
        const val MS_PACKAGE = SyuLink.MS_PACKAGE
        private const val MODULE_CANBUS = 7
        const val UPDATE_RAW_FRAME = 1019
        const val UPDATE_CANBUS_ID = 1000
        const val UPDATE_CUR_SPEED = 1031
    }
}
