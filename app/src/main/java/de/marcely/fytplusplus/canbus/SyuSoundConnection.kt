package de.marcely.fytplusplus.canbus

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Reads the head unit's optical/SPDIF output mode from the FYT MCU service (com.syu.ms).
 *
 * The optical mode lives in the **Sound module (4)** under update code **90** — the same value the
 * stock Settings "Optical Type" dialog reads and writes (`setCmd(4, 90, n)` + reboot). Registering an
 * IModuleCallback for code 90 makes ms answer immediately with the current
 * value as `ints[0]`, and again whenever it changes (which only happens across a reboot, since
 * applying the setting reboots the unit). Values:
 * - 0 = normal (built-in DSP on, with sound effects),
 * - 1 = through the DSP but sound-effects off ("near-source"),
 * - 2 = [full bypass][MODE_FULL_BYPASS] ("bypassing the built-in DSP" entirely).
 *
 * See [SyuLink] for the connection itself.
 */
class SyuSoundConnection(context: Context) {
    private val _opticalMode = MutableStateFlow<Int?>(null)
    /** Current optical/SPDIF mode (0/1/2), or null until ms reports it (or if it can't be reached). */
    val opticalMode: StateFlow<Int?> = _opticalMode.asStateFlow()

    private val _ampVolumeFraction = MutableStateFlow<Float?>(null)
    /**
     * The head unit's main (MCU amp) volume as a 0..1 fraction, or null until ms reports it. The
     * absolute max isn't exposed by the protocol, so it auto-ranges from [DEFAULT_VOL_MAX] upward.
     */
    val ampVolumeFraction: StateFlow<Float?> = _ampVolumeFraction.asStateFlow()

    @Volatile
    private var observedVolMax = DEFAULT_VOL_MAX

    /** The volume range [ampVolumeFraction] is based on. */
    val volumeMax: Int get() = observedVolMax

    private val link = SyuLink(
        context, "SyuSound", mapOf(MODULE_SOUND to listOf(UPDATE_OPTICAL_TYPE, UPDATE_VOLUME))
    ) { _, code, ints, _ ->
        val value = ints?.firstOrNull()
        if (value != null) when (code) {
            UPDATE_OPTICAL_TYPE -> _opticalMode.value = value
            UPDATE_VOLUME -> if (value in 0..1000) {
                if (value > observedVolMax) observedVolMax = value
                _ampVolumeFraction.value = (value.toFloat() / observedVolMax).coerceIn(0f, 1f)
            }
        }
    }

    fun connect() {
        link.connect()
    }

    fun disconnect() = link.disconnect()

    companion object {
        private const val MODULE_SOUND = 4

        /** Sound-module update/command code for the optical output type. */
        const val UPDATE_OPTICAL_TYPE = 90

        /** Sound-module update code for the main (MCU amp) volume — `FinalSound.U_VOL`, confirmed in com.syu.*. */
        const val UPDATE_VOLUME = 2

        /** Starting assumption for the main-volume range (FYT units go to 36); auto-ranges upward. */
        private const val DEFAULT_VOL_MAX = 36

        /** Optical mode value for "bypass the built-in DSP entirely" — our effects don't reach optical. */
        const val MODE_FULL_BYPASS = 2
    }
}
