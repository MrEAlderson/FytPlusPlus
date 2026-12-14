package de.marcely.fytplusplus.speedfusion

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The advanced mode's filter. It runs inside Android's location service (see [hook.GnssHook]) and sees
 * every position of the real receiver, which keeps running.
 *
 * - While GPS works: a Kalman filter carries the last position on with the canbox speed and the
 *   gyroscope, and pulls it towards each new GPS position by how accurate each is. Only once the
 *   gyroscope has proven to agree with GPS: without turns the prediction would cut every bend.
 * - When GPS falls silent (or only gives vague positions) while driving: [tick] hands out estimates until
 *   the next good position, which takes over at once.
 *
 * No Android in here. Not thread safe.
 */
class GnssFusion {
    enum class Mode { PASS, BLEND, ESTIMATE }

    /** A bridged gap, judged by the GPS position that ended it. Meters. */
    data class Gap(val driven: Double, val withSpeed: Double, val without: Double)

    /** [fix] = what apps get instead; null = the GPS position unchanged. */
    data class Result(val fix: Fix?, val gap: Gap? = null)

    var mode = Mode.PASS
        private set

    // From the app.
    private var speed = 0f
    private var yawRate = 0f
    private var followsTurns = false
    private var allowed = false
    private var motionAt = NEVER

    // The estimate.
    private var hasEstimate = false
    private var latitude = 0.0
    private var longitude = 0.0
    private var heading = 0.0
    /** Square meters. */
    private var variance = 0.0
    private var estimateAt = 0L

    private var lastGood: Fix? = null
    private var gapStart: Fix? = null
    private var gapDriven = 0.0

    /**
     * @param speed meters per second, already corrected
     * @param yawRate degrees per second, clockwise
     * @param allowed whether the user wants it and the canbox speed can be trusted
     */
    fun onMotion(speed: Float, yawRate: Float, followsTurns: Boolean, allowed: Boolean, nowMs: Long) {
        this.speed = speed
        this.yawRate = yawRate
        this.followsTurns = followsTurns
        this.allowed = allowed
        motionAt = nowMs
    }

    /** Whether the app is still there and wants this. */
    fun isActive(nowMs: Long) = allowed && nowMs - motionAt <= MOTION_TIMEOUT_MS

    /** A position of the real receiver, as it arrives. */
    fun onFix(fix: Fix, nowMs: Long): Result {
        if (!isActive(nowMs)) {
            stop()
            if (fix.accuracy <= USABLE_ACCURACY) lastGood = fix
            return Result(null)
        }
        if (fix.accuracy > USABLE_ACCURACY) {
            // Vague: while bridging the estimate is better; otherwise GPS stays as it is.
            if (mode != Mode.ESTIMATE || !hasEstimate) return Result(null)
            predict(fix.timeMs)
            return Result(estimate(fix.timeMs))
        }

        predict(fix.timeMs)
        var gap: Gap? = null
        val start = gapStart
        if (mode == Mode.ESTIMATE && start != null && hasEstimate) {
            val without = Geo.distance(start, fix)
            if (without >= MIN_JUDGED_METERS) gap = Gap(gapDriven, Geo.distance(estimate(fix.timeMs), fix), without)
        }
        gapStart = null
        lastGood = fix

        val r = fix.accuracy.toDouble() * fix.accuracy
        val far = hasEstimate && Geo.distance(estimate(fix.timeMs), fix) > 3 * sqrt(variance + r) + 15
        // A canbox speed that disagrees with GPS right now would drag every position behind or ahead.
        val disagrees = fix.speed?.let { abs(it - speed) > maxOf(MAX_SPEED_DIFFERENCE, it * 0.15f) } ?: false
        if (!hasEstimate || far || disagrees || !followsTurns) {
            // Nothing to blend with, an estimate gone wrong, or one that would cut bends.
            reset(fix)
            mode = Mode.PASS
            return Result(null, gap)
        }
        val gain = variance / (variance + r)
        latitude += gain * (fix.latitude - latitude)
        longitude += gain * (fix.longitude - longitude)
        variance *= 1 - gain
        steer(fix)
        mode = Mode.BLEND
        return Result(estimate(fix.timeMs).copy(speed = fix.speed, altitude = fix.altitude), gap)
    }

    /** Call about once a second; the estimate to hand out, if GPS fell silent. */
    fun tick(nowMs: Long): Fix? {
        if (!isActive(nowMs)) {
            stop()
            return null
        }
        val last = lastGood ?: return null
        if (mode != Mode.ESTIMATE) {
            if (!hasEstimate || nowMs - last.timeMs < GAP_START_MS || speed < MIN_MOVING_SPEED) return null
            mode = Mode.ESTIMATE
            gapStart = last
            gapDriven = 0.0
        }
        if (nowMs - (gapStart?.timeMs ?: nowMs) > MAX_GAP_MS) {
            stop()
            return null
        }
        predict(nowMs)
        return estimate(nowMs)
    }

    private fun stop() {
        hasEstimate = false
        gapStart = null
        mode = Mode.PASS
    }

    private fun reset(fix: Fix) {
        hasEstimate = true
        latitude = fix.latitude
        longitude = fix.longitude
        variance = fix.accuracy.toDouble() * fix.accuracy
        estimateAt = fix.timeMs
        steer(fix)
    }

    /** Below walking pace the receiver's direction is noise. */
    private fun steer(fix: Fix) {
        val bearing = fix.bearing ?: return
        if ((fix.speed ?: 0f) > MIN_HEADING_SPEED) heading = bearing.toDouble()
    }

    /** Carries the estimate to [toMs]; a little backwards too, for a position that arrives late. */
    private fun predict(toMs: Long) {
        if (!hasEstimate) return
        val seconds = (toMs - estimateAt) / 1000.0
        if (seconds == 0.0) return
        val turn = if (followsTurns) yawRate * seconds else 0.0
        val meters = speed * seconds
        val (lat, lon) = Geo.move(latitude, longitude, heading + turn / 2, meters)
        latitude = lat
        longitude = lon
        heading = (heading + turn + 360) % 360
        // Uncertainty grows with the distance, more where turns are guessed.
        val sigma = sqrt(variance) + abs(meters) * if (followsTurns) 0.03 else 0.08
        variance = sigma * sigma + PROCESS_NOISE * abs(seconds)
        if (mode == Mode.ESTIMATE && meters > 0) gapDriven += meters
        estimateAt = toMs
    }

    private fun estimate(atMs: Long) = Fix(
        latitude = latitude,
        longitude = longitude,
        accuracy = sqrt(variance).toFloat().coerceAtLeast(1f),
        timeMs = atMs,
        speed = speed,
        bearing = heading.toFloat(),
        altitude = lastGood?.altitude,
    )

    companion object {
        const val USABLE_ACCURACY = 50f
        const val MOTION_TIMEOUT_MS = 3000L
        /** One missed position of a 1 Hz receiver is no gap yet. */
        const val GAP_START_MS = 2000L
        const val MAX_GAP_MS = 300_000L
        private const val MIN_MOVING_SPEED = 5 / 3.6f
        private const val MIN_HEADING_SPEED = 3f
        private const val MIN_JUDGED_METERS = 50.0
        /** Meters per second. */
        private const val MAX_SPEED_DIFFERENCE = 2f
        /** Square meters per second: wobble the speed and heading don't explain. */
        private const val PROCESS_NOISE = 0.5
        private const val NEVER = Long.MIN_VALUE / 2
    }
}
