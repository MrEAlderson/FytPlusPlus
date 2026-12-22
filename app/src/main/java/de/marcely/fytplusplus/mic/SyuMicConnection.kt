package de.marcely.fytplusplus.mic

import android.content.Context
import de.marcely.fytplusplus.canbus.SyuLink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Reads and switches the head unit's front/back microphone through the FYT MCU service (com.syu.ms).
 *
 * This is what the stock Settings "Back MIC switch" does (General > Personal settings, hidden when
 * `persist.fyt.settingversion` is 2): it sends **command 172** to the **main module (0)** and ms
 * drives an MCU IO line that selects the microphone input. Registering for update code 172 makes ms
 * answer with the current value, and again after every change. Values (as ms stores them):
 * - 1 = front microphone (the default),
 * - 0 = back microphone (the extra input on the unit's back).
 *
 * On a UIS7870 (platform 6318) ms confirms and stores the change, but recordings sound the same in both
 * positions: the audio HAL always records both mics, one per channel (see [MicMeter]).
 *
 * ms only reacts on some boards (the platform list is in `u0/i.java e3()`); on any other it never
 * answers, so [isBackMic] stays null. See [SyuLink] for the
 * connection itself.
 */
class SyuMicConnection(context: Context) {
    private val _isBackMic = MutableStateFlow<Boolean?>(null)
    /** True = back microphone, false = front; null until ms reports it (or if it never does). */
    val isBackMic: StateFlow<Boolean?> = _isBackMic.asStateFlow()

    private val _isConnected = MutableStateFlow(false)
    /** Whether the ms service could be reached. */
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val link = SyuLink(
        context, "SyuMic", mapOf(MODULE_MAIN to listOf(UPDATE_MIC)),
        onStatus = { status, _ -> _isConnected.value = status == SyuLink.Status.CONNECTED },
    ) { _, code, ints, _ ->
        if (code == UPDATE_MIC && ints != null && ints.isNotEmpty()) _isBackMic.value = ints[0] <= 0
    }

    fun connect() {
        link.connect()
    }

    fun disconnect() = link.disconnect()

    /** Switches the microphone. Returns false if ms isn't reachable. The new state arrives via [isBackMic]. */
    fun setBackMic(back: Boolean): Boolean = link.send(MODULE_MAIN, UPDATE_MIC, if (back) 0 else 1)

    companion object {
        private const val MODULE_MAIN = 0

        /** Front/back microphone switch: both the command and the update code. */
        const val UPDATE_MIC = 172
    }
}
