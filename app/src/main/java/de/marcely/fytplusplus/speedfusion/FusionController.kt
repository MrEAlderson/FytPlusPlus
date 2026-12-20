package de.marcely.fytplusplus.speedfusion

import kotlin.math.abs

/**
 * Decides when to stand in for GPS. No Android in here: the engine feeds it and carries out what it says.
 *
 * While GPS works, nothing is touched. When it goes silent while the car drives, the estimate takes
 * its place. The real receiver can't be heard meanwhile, so the estimate steps aside now and then
 * ([Phase.CHECKING]) to see whether GPS is back.
 *
 * Not thread safe.
 */
class FusionController(private val output: Output, data: FusionData = FusionData()) {
    interface Output {
        /** Other apps get [fix] instead of GPS from now on, until [release]. */
        fun publish(fix: Fix)

        /** GPS again. Also called when nothing was published. */
        fun release()

        /** The statistics or the calibration changed. */
        fun save(data: FusionData)
    }

    enum class Phase { GPS, BRIDGING, CHECKING }

    var data = data
        private set
    var phase = Phase.GPS
        private set

    /** Whether estimates may replace GPS. Practice runs don't need it. */
    var allowed = false

    /** How long GPS gets, every so often in a gap, to show it is back; the receiver needs a moment for a position. */
    var handoverMs = DEFAULT_HANDOVER_MS

    /** The gyroscope proved to agree with GPS; only then are turns followed. */
    val followsTurns get() = turnScore >= TRUSTED_TURN_SCORE

    private var last: Fix? = null
    private var heading: Float? = null
    private var speedKmh = 0f
    private var speedAt = NEVER

    private var estimate: DeadReckoner? = null
    private var anchor: Fix? = null
    private var phaseSince = 0L
    private var checks = 0

    private var practice: DeadReckoner? = null
    private var practiceStart: Fix? = null

    /** Turns since the last [tick] and since the last GPS position. */
    private var pendingTurn = 0f
    private var turnSinceFix = 0f
    private var turnScore = 0
    private var samplesSinceSave = 0

    fun onSpeed(kmh: Float, nowMs: Long) {
        speedKmh = kmh
        speedAt = nowMs
    }

    /** Degrees turned clockwise, as the gyroscope saw it. */
    fun onTurn(degrees: Float) {
        pendingTurn += degrees
        turnSinceFix += degrees
    }

    /** A position of the real receiver. */
    fun onFix(fix: Fix) {
        if (fix.accuracy > USABLE_ACCURACY) return
        val previous = last
        // An old position handed out again says nothing about GPS being back.
        if (previous != null && fix.timeMs <= previous.timeMs) return
        estimate?.let { finishGap(it, fix) }
        checkTurns(previous, fix)
        calibrate(fix)
        last = fix
        // Below walking pace the receiver's direction is noise.
        if (fix.bearing != null && (fix.speed ?: 0f) > MIN_HEADING_SPEED) heading = fix.bearing
        practise(previous, fix)
    }

    /** Call about once a second. */
    fun tick(nowMs: Long) {
        val speed = speed(nowMs)
        val turn = if (followsTurns) pendingTurn else 0f
        pendingTurn = 0f
        if (speed != null) practice?.advance(nowMs, speed, turn) else stopPractice()

        val running = estimate
        if (running == null) {
            startGap(nowMs, speed)
            return
        }
        if (!allowed || speed == null || nowMs - (anchor?.timeMs ?: nowMs) > MAX_GAP_MS) {
            abandon()
            return
        }
        running.advance(nowMs, speed, turn)
        when (phase) {
            Phase.BRIDGING -> if (nowMs - phaseSince >= if (checks == 0) FIRST_CHECK_MS else CHECK_INTERVAL_MS) {
                phase = Phase.CHECKING
                phaseSince = nowMs
                checks++
                output.release()
            } else {
                output.publish(running.position(followsTurns))
            }
            Phase.CHECKING -> if (nowMs - phaseSince >= handoverMs) {
                phase = Phase.BRIDGING
                phaseSince = nowMs
                output.publish(running.position(followsTurns))
            }
            Phase.GPS -> Unit
        }
    }

    /** Back to GPS and forget where the car was, e.g. when the unit goes to sleep. */
    fun reset() {
        abandon()
        stopPractice()
        speedAt = NEVER
    }

    /** A gap bridged elsewhere (by the advanced mode in Android's location service), in meters. */
    fun recordGap(driven: Double, withSpeed: Double, without: Double) {
        data = data.copy(gaps = data.gaps.add(driven, withSpeed, without))
        output.save(data)
    }

    fun clearStatistics() {
        data = data.copy(gaps = Errors(), practice = Errors())
        output.save(data)
    }

    /** Meters per second, corrected; null when no speed has been heard for [SPEED_TIMEOUT_MS]. */
    fun speed(nowMs: Long): Float? =
        if (nowMs - speedAt > SPEED_TIMEOUT_MS) null else data.calibration.correct(speedKmh) / 3.6f

    private fun startGap(nowMs: Long, speed: Float?) {
        val from = last ?: return
        val direction = heading ?: return
        val silent = nowMs - from.timeMs
        // A position that is older than this says nothing about where a gap starts.
        if (!allowed || speed == null || silent !in GPS_TIMEOUT_MS..GAP_START_LIMIT_MS) return
        if (speed < MIN_MOVING_SPEED || data.calibration.quality == Calibration.Quality.POOR) return

        stopPractice()
        anchor = from
        estimate = DeadReckoner(from.copy(bearing = direction)).also {
            it.advance(nowMs, speed, if (followsTurns) turnSinceFix else 0f)
            phase = Phase.BRIDGING
            phaseSince = nowMs
            checks = 0
            output.publish(it.position(followsTurns))
        }
    }

    private fun finishGap(running: DeadReckoner, fix: Fix) {
        val from = anchor ?: return
        val without = Geo.distance(from, fix)
        // A car that hardly moved says nothing about the estimate.
        if (without >= MIN_JUDGED_METERS) {
            // Judged where the estimate was when GPS measured, not at the last tick.
            val off = Geo.distance(running.position(followsTurns, fix.timeMs), fix)
            data = data.copy(gaps = data.gaps.add(running.distance, off, without))
            output.save(data)
        }
        endGap()
    }

    private fun abandon() {
        if (estimate == null) {
            last = null
            return
        }
        // Only a new GPS position can start the next gap.
        last = null
        endGap()
    }

    private fun endGap() {
        estimate = null
        anchor = null
        phase = Phase.GPS
        output.release()
    }

    private fun checkTurns(previous: Fix?, fix: Fix) {
        val turned = turnSinceFix
        turnSinceFix = 0f
        val before = previous?.bearing ?: return
        val after = fix.bearing ?: return
        if (fix.timeMs - previous.timeMs > 2000 || (fix.speed ?: 0f) < MIN_HEADING_SPEED) return
        val actual = (after - before + 540) % 360 - 180
        if (abs(actual) < 8) return
        val agrees = turned * actual > 0 && abs(turned) / abs(actual) in 0.5f..1.6f
        turnScore = (turnScore + if (agrees) 1 else -2).coerceIn(0, 10)
    }

    private fun calibrate(fix: Fix) {
        val gps = (fix.speed ?: return) * 3.6f
        // Only while driving steadily enough that both are comparable, and with a sharp position.
        if (fix.accuracy > 15 || gps < 30 || speedKmh < 10 || fix.timeMs - speedAt !in -1500L..SPEED_TIMEOUT_MS) return
        val before = data.calibration.quality
        data = data.copy(calibration = data.calibration.add(speedKmh, gps))
        if (++samplesSinceSave >= 30 || before != data.calibration.quality) {
            samplesSinceSave = 0
            output.save(data)
        }
    }

    private fun practise(previous: Fix?, fix: Fix) {
        val gapBefore = previous == null || fix.timeMs - previous.timeMs > GPS_TIMEOUT_MS
        val speed = speed(fix.timeMs)
        if (gapBefore || speed == null) stopPractice()
        val running = practice
        val from = practiceStart
        if (running != null && from != null) {
            if (fix.timeMs - from.timeMs < PRACTICE_MS) return
            val without = Geo.distance(from, fix)
            if (without >= MIN_JUDGED_METERS) {
                val off = Geo.distance(running.position(followsTurns, fix.timeMs), fix)
                data = data.copy(practice = data.practice.add(running.distance, off, without))
                output.save(data)
            }
            stopPractice()
        }
        // Below this the receiver's direction is noise.
        if (speed != null && fix.bearing != null && (fix.speed ?: 0f) > MIN_HEADING_SPEED) {
            practiceStart = fix
            practice = DeadReckoner(fix)
        }
    }

    private fun stopPractice() {
        practice = null
        practiceStart = null
    }

    companion object {
        /** Meters; a position that is vaguer counts as no position. */
        const val USABLE_ACCURACY = 50f
        const val GPS_TIMEOUT_MS = 3000L
        const val GAP_START_LIMIT_MS = 10_000L
        /**
         * The canbox sends its speed frame when the speed changes, not periodically: at a steady speed
         * (a tunnel, a motorway) it can stay quiet for 15 s or more. The last value stays valid that long.
         */
        const val SPEED_TIMEOUT_MS = 30_000L
        const val FIRST_CHECK_MS = 15_000L
        const val CHECK_INTERVAL_MS = 20_000L
        const val DEFAULT_HANDOVER_MS = 3000L
        val HANDOVER_RANGE_MS = 1000L..10_000L
        /** Longer than this the estimate is worth nothing. */
        const val MAX_GAP_MS = 300_000L
        const val PRACTICE_MS = 30_000L
        private const val MIN_MOVING_SPEED = 5 / 3.6f
        private const val MIN_HEADING_SPEED = 3f
        private const val MIN_JUDGED_METERS = 50.0
        private const val TRUSTED_TURN_SCORE = 5
        private const val NEVER = Long.MIN_VALUE / 2
    }
}
