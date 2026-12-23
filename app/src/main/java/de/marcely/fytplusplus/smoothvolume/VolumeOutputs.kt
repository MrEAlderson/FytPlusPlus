package de.marcely.fytplusplus.smoothvolume

import kotlin.math.abs
import kotlin.math.roundToInt

/** Moves the added knob steps towards what the speed asks for, a little with every tick. */
internal class VolumeGlide {
    var target = 0f

    var steps = 0f
        private set

    val isMoving: Boolean get() = steps != target

    fun advance() {
        val left = target - steps
        steps = if (abs(left) <= STEPS_PER_TICK) target else steps + if (left > 0) STEPS_PER_TICK else -STEPS_PER_TICK
    }

    companion object {
        const val TICK_MS = 50L

        /** One knob step a second. */
        const val STEPS_PER_TICK = 0.05f
    }
}

/**
 * What the firmware's sound driver writes to the chip at every volume: two levels in dB, one for the main
 * output and one that is the same or louder. This adds [steps] knob steps to both, which may be a fraction.
 *
 * How many dB a step is comes from the driver's own table of the main output, so half a step is half way
 * to what the next step of the knob would give, and nothing gets louder than the knob could make it.
 *
 * @param table the main output's level for every volume in 0.1 dB, see [isTable]; read again every time
 */
internal class VolumeOutputs(private val table: () -> IntArray?) {
    /** What the firmware wants, without what is added. */
    private val wanted = arrayOfNulls<Double>(COUNT)
    private val written = arrayOfNulls<Double>(COUNT)
    private var changedAt = 0L

    /** Which of the two is the main output; null until [decide] could tell. */
    private var main: Int? = null

    var steps = 0f

    val isReady: Boolean get() = main != null

    fun wanted(output: Int): Double? = wanted[output]

    /** The firmware sets [output] to [db]. @return the level to set instead */
    fun onWrite(output: Int, db: Double, nowMs: Long): Double {
        if (wanted[output] != db) changedAt = nowMs
        wanted[output] = db
        return level(output, db).also { written[output] = it }
    }

    /** Whether [output] has to be written again, because the steps or the other output changed. */
    fun isDue(output: Int): Boolean {
        val db = wanted[output] ?: return false
        return level(output, db) != written[output]
    }

    /**
     * Finds the main output, the quieter one. Both are written one after the other, so this waits until
     * they have been left alone for a moment.
     */
    fun decide(nowMs: Long): Boolean {
        if (main != null) return true
        val (first, second) = wanted.map { it ?: return false }
        if (nowMs - changedAt < SETTLE_MS || first <= SILENT_DB || second <= SILENT_DB) return false
        main = if (first <= second) 0 else 1
        return true
    }

    private fun level(output: Int, db: Double): Double {
        val base = wanted[main ?: return db] ?: return db
        // Volume 0 and mute stay silent.
        if (steps <= 0f || db <= SILENT_DB || base <= SILENT_DB) return db
        val tenths = table()?.takeIf(::isTable) ?: return db
        return db + added(tenths, base * 10, steps) / 10.0
    }

    companion object {
        const val COUNT = 2
        const val SETTLE_MS = 300L
        private const val SILENT_DB = -140.0

        /** Rises with the volume, from silence at volume 0; in 0.1 dB. Other drivers keep register values there. */
        fun isTable(tenths: IntArray): Boolean = tenths.size >= 20 && tenths.first() <= -1400 && tenths.last() in -200..200 &&
            (1 until tenths.size).all { tenths[it] >= tenths[it - 1] }

        /** What [steps] more add to a level of [base], in whole 0.1 dB. */
        fun added(tenths: IntArray, base: Double, steps: Float): Int {
            val end = tenths.lastIndex
            if (base >= tenths[end]) return 0
            val below = tenths.indexOfLast { it <= base }
            if (below < 0) return 0
            val position = below + (base - tenths[below]) / (tenths[below + 1] - tenths[below])
            val raised = (position + steps).coerceAtMost(end.toDouble())
            val index = raised.toInt().coerceAtMost(end - 1)
            val level = tenths[index] + (tenths[index + 1] - tenths[index]) * (raised - index)
            return (level - base).roundToInt().coerceAtLeast(0)
        }
    }
}
