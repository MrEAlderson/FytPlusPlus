package de.marcely.fytplusplus.battery

/**
 * Tells whether the engine is running, as far as the unit can know. There is no signal for exactly that: some
 * canboxes report the engine speed, and every unit knows how fast the car drives. So without the engine speed, a
 * car that stands still doesn't count as running.
 *
 * Both are only reported when they change, so the last value is the current one.
 */
internal class EngineWatch {
    private var isDriving = false
    private var isTurning = false
    private var engineSpeedAt = 0L

    /** When it was last known to be running, null if never. */
    private var runningAt: Long? = null

    @Synchronized
    fun onSpeed(kmh: Int, now: Long) {
        noteUntil(now)
        // Slower than that can be GPS noise.
        isDriving = kmh in 5..300
    }

    @Synchronized
    fun onEngineSpeed(rpm: Int, now: Long) {
        noteUntil(now)
        isTurning = rpm in 300..10_000
        engineSpeedAt = now
    }

    /** Also true for a moment afterwards, so that a short stop doesn't count. */
    @Synchronized
    fun isRunning(now: Long): Boolean {
        noteUntil(now)
        return runningAt.let { it != null && now - it <= HOLD_MS }
    }

    private fun noteUntil(now: Long) {
        if (isDriving) runningAt = now
        // An engine never turns this evenly: the canbox went silent with the car.
        if (isTurning) runningAt = maxOf(runningAt ?: 0L, minOf(now, engineSpeedAt + STALE_MS))
    }

    companion object {
        /** Much shorter than what [LowVoltageDetector] looks at, or it would warn right after the engine stopped. */
        const val HOLD_MS = 10_000L
        const val STALE_MS = 60_000L
    }
}
