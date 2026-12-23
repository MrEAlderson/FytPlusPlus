package de.marcely.fytplusplus.ui.audio

import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * How much volume is added at which speed: nothing up to [startKmh], [maxSteps] knob steps from
 * [endKmh] on, and a curve in between.
 *
 * @param bend -1 (rises early) over 0 (evenly) to 1 (rises late)
 */
data class SpeedCurve(
    val startKmh: Int = 40,
    val endKmh: Int = 130,
    val maxSteps: Int = 6,
    val bend: Float = 0f
) {
    /** Knob steps at [speedKmh], not rounded. */
    fun stepsAt(speedKmh: Float): Float {
        if (speedKmh <= startKmh) return 0f
        if (speedKmh >= endKmh) return maxSteps.toFloat()
        val along = (speedKmh - startKmh) / (endKmh - startKmh)
        return maxSteps * along.pow(exponent())
    }

    private fun exponent() = 2f.pow(bend * BEND_RANGE)

    /** Keeps every value inside what the graph shows and the points in order. */
    fun normalized(): SpeedCurve {
        val start = startKmh.coerceIn(0, MAX_KMH - MIN_SPAN_KMH)
        return SpeedCurve(
            start,
            endKmh.coerceIn(start + MIN_SPAN_KMH, MAX_KMH),
            maxSteps.coerceIn(1, MAX_STEPS),
            bend.coerceIn(-1f, 1f)
        )
    }

    /** The same curve bent so that half way between the speeds it adds [steps]. */
    fun bentThrough(steps: Float): SpeedCurve {
        val share = (steps / maxSteps).coerceIn(0.01f, 0.99f)
        val exponent = ln(share) / ln(0.5f)
        return copy(bend = (ln(exponent) / ln(2f) / BEND_RANGE).coerceIn(-1f, 1f))
    }

    companion object {
        const val MAX_KMH = 200
        const val MAX_STEPS = 15
        const val MIN_SPAN_KMH = 20
        private const val BEND_RANGE = 1.6f
    }
}

/**
 * Decides which volume to set, one knob step at a time. It only ever moves the volume by what the
 * speed changes, so turning the knob while driving is kept.
 *
 * @param applied the steps that are in the volume right now because of the speed
 */
class SpeedVolumeStepper(applied: Int = 0) {
    var applied = applied
        private set

    /** The head unit's volume as last reported. */
    var volume: Int? = null
        private set

    var isMuted = false

    /** What the speed asks for. */
    private var wanted = applied

    /** Steps up still to be taken. Not simply wanted - applied: the user may have turned down. */
    private var rise = 0

    /** The volume that was asked for and not reported back yet. */
    private var requested: Int? = null

    fun onSpeed(curve: SpeedCurve, speedKmh: Int) {
        val exact = curve.stepsAt(speedKmh.toFloat())
        // Some hysteresis, so that a speed wavering around a step does not toggle the volume.
        if (exact > 0f && kotlin.math.abs(exact - wanted) < HYSTERESIS_STEPS) return
        val next = exact.roundToInt()
        rise = (rise + next - wanted).coerceAtLeast(0)
        wanted = next
    }

    /** Something else does the rising: takes the steps back out and adds none, until the next [onSpeed]. */
    fun release() {
        wanted = 0
        rise = 0
    }

    fun onVolume(value: Int) {
        val expected = requested
        requested = null
        val before = volume
        volume = value
        if (expected != null && before != null && value == expected) {
            val step = expected - before
            applied += step
            if (step > 0) rise = (rise - 1).coerceAtLeast(0)
        } else {
            // Turned by someone else. What is left of ours never takes the volume below 1.
            applied = applied.coerceAtMost((value - 1).coerceAtLeast(0))
        }
    }

    /** The volume to set now, or null if there is nothing to do. */
    fun next(): Int? {
        val current = volume ?: return null
        // The head unit did not take the last one (the volume is at its end).
        if (requested != null) {
            requested = null
            rise = 0
            return null
        }
        // Setting a volume would unmute.
        if (isMuted || current == 0) return null
        val target = when {
            applied > wanted -> current - 1
            rise > 0 -> current + 1
            else -> return null
        }
        requested = target
        return target
    }

    private companion object {
        const val HYSTERESIS_STEPS = 0.7f
    }
}
