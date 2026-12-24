package de.marcely.fytplusplus.ui.audio

import androidx.annotation.StringRes
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.speedfusion.FusionController
import de.marcely.fytplusplus.util.str
import kotlin.math.abs
import kotlin.math.max

enum class SpeedSource { CAR, GPS }

/** Which speed the user wants to go by. */
enum class SpeedMode(@param:StringRes private val titleRes: Int) {
    /** The car's if the canbox reports a plausible one, else GPS. */
    AUTO(R.string.common_automatic),
    GPS(R.string.speed_picker_gps),

    /** The car's, whatever it is; without one, nothing is added. */
    CAN(R.string.speed_picker_can);

    val title: String get() = str(titleRes)
}

/**
 * Chooses between the car's own speed and the one from GPS, as [mode] says. In [SpeedMode.AUTO], the car's is better: it reacts at once and goes on in
 * tunnels. But not every canbox reports one, and the firmware has a reader of its own for each of them,
 * so it only counts once it was above 0, and no longer when GPS keeps contradicting it.
 *
 * Not thread safe.
 */
internal class SpeedPicker(var mode: SpeedMode = SpeedMode.AUTO) {
    data class Pick(val kmh: Float, val source: SpeedSource)

    private var gps: Int? = null
    private var car: Float? = null
    private var carAt = 0L

    /** The canbox reported a speed above 0. One without a speed reports 0 all the time. */
    private var isCarProven = false

    /** GPS updates in a row that speak against the current [isCarOff]. */
    private var objections = 0

    /** The car's speed doesn't fit GPS, e.g. because it is in mph. */
    private var isCarOff = false

    val isCarIgnored: Boolean get() = isCarOff && mode == SpeedMode.AUTO

    fun onGps(kmh: Int, nowMs: Long) {
        gps = kmh
        // In a tunnel, GPS gets stuck and then reports 0. Neither says anything about the car's speed.
        val known = carSpeed(nowMs, FRESH_MS)
        if (kmh < DRIVING_KMH || known == null) return
        val fits = abs(known - kmh) <= max(TOLERANCE_KMH, kmh * TOLERANCE)
        objections = if (fits == isCarOff) objections + 1 else 0
        if (objections >= OBJECTIONS) {
            isCarOff = !isCarOff
            objections = 0
        }
    }

    /** @param kmh null if the canbox says that it doesn't know */
    fun onCar(kmh: Float?, nowMs: Long) {
        car = kmh
        carAt = nowMs
        if (kmh != null && kmh > 0) isCarProven = true
    }

    /** Another canbox was set up. */
    fun forgetCar() {
        car = null
        isCarProven = false
        isCarOff = false
        objections = 0
    }

    /** Null if the wanted source has no speed. */
    fun pick(nowMs: Long): Pick? = when (mode) {
        SpeedMode.AUTO -> pickBest(nowMs)
        SpeedMode.GPS -> gpsPick()
        SpeedMode.CAN -> car?.takeIf { nowMs - carAt <= FusionController.SPEED_TIMEOUT_MS }?.let { Pick(it, SpeedSource.CAR) }
    }

    private fun pickBest(nowMs: Long): Pick? {
        // The last one still counts for a while when the canbox goes silent, unless GPS sees the car drive.
        val maxAge = if ((gps ?: 0) >= DRIVING_KMH) FRESH_MS else FusionController.SPEED_TIMEOUT_MS
        val known = carSpeed(nowMs, maxAge)
        return if (known != null && !isCarOff) Pick(known, SpeedSource.CAR) else gpsPick()
    }

    private fun gpsPick(): Pick? = gps?.let { Pick(it.toFloat(), SpeedSource.GPS) }

    private fun carSpeed(nowMs: Long, maxAgeMs: Long): Float? =
        car?.takeIf { isCarProven && nowMs - carAt <= maxAgeMs }

    private companion object {
        const val DRIVING_KMH = 20
        const val FRESH_MS = 3_000L
        const val TOLERANCE_KMH = 10f
        const val TOLERANCE = 0.25f

        /** GPS updates once a second at most, and lags behind when braking hard. */
        const val OBJECTIONS = 8
    }
}
