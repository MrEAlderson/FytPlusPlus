package de.marcely.fytplusplus.speedfusion

import kotlin.math.abs

/** How far the estimates were off, summed over several of them. */
data class Errors(
    val count: Int = 0,
    /** Meters driven while estimating. */
    val distance: Double = 0.0,
    /** Meters between the estimate and GPS. */
    val withSpeed: Double = 0.0,
    /** Meters between the last GPS position and GPS: what the map would have shown without. */
    val without: Double = 0.0,
) {
    fun add(distance: Double, withSpeed: Double, without: Double) =
        Errors(count + 1, this.distance + distance, this.withSpeed + withSpeed, this.without + without)

    val averageWith get() = if (count == 0) 0.0 else withSpeed / count
    val averageWithout get() = if (count == 0) 0.0 else without / count

    /** Percent closer to the truth than without; negative if the estimates made it worse. */
    val improvement: Int? get() = if (without <= 0) null else ((without - withSpeed) * 100 / without).toInt()
}

/** How well the canbox's speed matches GPS, learned while both are there. */
data class Calibration(
    val samples: Int = 0,
    /** GPS speed divided by canbox speed. */
    val factor: Float = 1f,
    /** Average difference in km/h after applying [factor]. */
    val error: Float = 0f,
) {
    enum class Quality { LEARNING, GOOD, POOR }

    val quality: Quality
        get() = when {
            samples < MIN_SAMPLES -> Quality.LEARNING
            factor !in PLAUSIBLE || error > MAX_ERROR -> Quality.POOR
            else -> Quality.GOOD
        }

    /** The canbox speed, corrected by what was learned. */
    fun correct(kmh: Float): Float = if (quality == Quality.GOOD) kmh * factor else kmh

    /** One moment with both speeds in km/h, taken while driving. */
    fun add(canbox: Float, gps: Float): Calibration {
        // Recent samples keep some weight, so a fixed problem is noticed.
        val weight = 1f / (samples + 1).coerceAtMost(MEMORY)
        val ratio = (gps / canbox).coerceIn(0.3f, 3f)
        val newFactor = factor + (ratio - factor) * weight
        val newError = error + (abs(canbox * newFactor - gps) - error) * weight
        return Calibration(samples + 1, newFactor, newError)
    }

    private companion object {
        const val MIN_SAMPLES = 60
        const val MEMORY = 600
        const val MAX_ERROR = 5f
        val PLAUSIBLE = 0.85f..1.15f
    }
}

/** Everything that is kept across restarts. */
data class FusionData(
    /** Real GPS gaps that were bridged. */
    val gaps: Errors = Errors(),
    /** Estimates checked against a working GPS, without touching what apps see. */
    val practice: Errors = Errors(),
    val calibration: Calibration = Calibration(),
) {
    fun serialize(): String = listOf(
        gaps.count, gaps.distance, gaps.withSpeed, gaps.without,
        practice.count, practice.distance, practice.withSpeed, practice.without,
        calibration.samples, calibration.factor, calibration.error,
    ).joinToString(";")

    companion object {
        fun parse(text: String?): FusionData {
            val v = text?.split(';')?.mapNotNull { it.toDoubleOrNull() } ?: return FusionData()
            if (v.size != 11) return FusionData()
            return FusionData(
                Errors(v[0].toInt(), v[1], v[2], v[3]),
                Errors(v[4].toInt(), v[5], v[6], v[7]),
                Calibration(v[8].toInt(), v[9].toFloat(), v[10].toFloat()),
            )
        }
    }
}
