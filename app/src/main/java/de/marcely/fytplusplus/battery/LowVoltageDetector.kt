package de.marcely.fytplusplus.battery

/** Decides when to warn: once per drive, not before the unit was on for a minute, and never because of a short dip. */
internal class LowVoltageDetector {
    private val recent = ArrayDeque<Int>()
    private var hasWarned = false

    /** Every start of the car is judged anew. */
    fun onNewDrive() {
        hasWarned = false
        recent.clear()
    }

    /** Measuring was interrupted, e.g. because the display was off for a moment. */
    fun onInterrupted() = recent.clear()

    /**
     * @param tenths the current voltage, null if it isn't known or doesn't count
     * @param onForMs how long the unit has been on
     * @return the voltage to warn about now, otherwise null
     */
    fun onSample(tenths: Int?, onForMs: Long, limit: Int): Int? {
        if (tenths == null) {
            recent.clear()
            return null
        }
        recent.addLast(tenths)
        if (recent.size > SAMPLES) recent.removeFirst()
        if (hasWarned || onForMs < MIN_ON_MS || recent.size < SAMPLES) return null
        val voltage = CarBattery.median(recent)
        if (voltage >= limit) return null
        hasWarned = true
        return voltage
    }

    companion object {
        const val SAMPLE_INTERVAL_MS = 5_000L
        const val MIN_ON_MS = 60_000L

        /** Half a minute. */
        const val SAMPLES = 6
    }
}
