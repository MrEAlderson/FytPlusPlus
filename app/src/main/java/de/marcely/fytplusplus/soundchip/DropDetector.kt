package de.marcely.fytplusplus.soundchip

/**
 * Decides from the readings whether the chip really lost its settings. `com.syu.ms` needs one to two seconds
 * to set the chip up, during which it looks just the same, so only what lasts counts. All times are uptimes.
 */
class DropDetector {
    enum class Verdict {
        /** Nothing to tell yet. */
        UNCLEAR,
        HEALTHY,

        /** Something is off, but not for long enough: look again soon. */
        SUSPICIOUS,

        /** The drop is certain. Reported again for every further reading. */
        DROPPED
    }

    private var badSince = 0L
    private var badReadings = 0
    private var quietUntil = 0L

    /** The chip is about to be set up, by the firmware or by us: don't judge it until [until]. */
    fun settle(until: Long) {
        quietUntil = maxOf(quietUntil, until)
        badReadings = 0
    }

    fun onReading(health: ChipHealth, now: Long): Verdict {
        when (health) {
            ChipHealth.UNKNOWN -> return Verdict.UNCLEAR
            ChipHealth.RUNNING -> {
                badReadings = 0
                return Verdict.HEALTHY
            }
            ChipHealth.LOST, ChipHealth.SILENT -> Unit
        }
        if (now < quietUntil) return Verdict.UNCLEAR
        if (badReadings++ == 0) badSince = now
        // The firmware may be switching a chip on that doesn't answer yet.
        val patience = if (health == ChipHealth.SILENT) SILENT_MS else LOST_MS
        return if (badReadings >= MIN_READINGS && now - badSince >= patience) Verdict.DROPPED else Verdict.SUSPICIOUS
    }

    companion object {
        const val MIN_READINGS = 4
        const val LOST_MS = 4_000L
        const val SILENT_MS = 10_000L
    }
}

/**
 * Spaces out asking for root while it is missing: every try starts a new `su`, and a prompt that nobody answers
 * blocks the root shell for everything else.
 */
class AccessRetry {
    private var askedAt: Long? = null

    /** If so, it counts as asked. */
    fun mayAsk(now: Long): Boolean {
        val last = askedAt
        if (last != null && now - last < INTERVAL_MS) return false
        askedAt = now
        return true
    }

    companion object {
        const val INTERVAL_MS = 60_000L
    }
}

/** Keeps a chip that doesn't come back from being restarted over and over. */
class RepairBudget {
    private val repairs = ArrayDeque<Long>()

    fun mayRepair(now: Long): Boolean {
        while (repairs.isNotEmpty() && now - repairs.first() >= WINDOW_MS) repairs.removeFirst()
        return repairs.size < MAX_REPAIRS
    }

    fun onRepair(now: Long) = repairs.addLast(now)

    /** A new drive, or the user wants it again. */
    fun reset() = repairs.clear()

    companion object {
        const val MAX_REPAIRS = 3
        const val WINDOW_MS = 10 * 60_000L
    }
}
