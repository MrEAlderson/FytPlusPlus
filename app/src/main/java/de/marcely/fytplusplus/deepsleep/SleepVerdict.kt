package de.marcely.fytplusplus.deepsleep

/** Everything that is known about how the unit sleeps. */
internal data class SleepFacts(
    val isOn: Boolean,
    /** Wall clock (ms) of switching it on; only what happened since then says whether it helps. */
    val onSince: Long,
    /** Null: the module isn't loaded in com.syu.ms. */
    val hook: HookStatus?,
    /** Null: not known, the shell didn't answer. */
    val locks: LockSnapshot?,
    /** Newest first. */
    val records: List<SleepRecord>,
    /** It switched itself off. */
    val isTripped: Boolean
)

internal enum class SleepVerdict {
    // Switched off: is there a problem at all?
    /** The lock is held, but the unit wasn't seen parked yet. */
    PROBLEM_LIKELY,
    /** The lock is held, and the unit stayed awake when it was parked. */
    PROBLEM_CONFIRMED,
    /** It stayed awake, but not because of this lock. */
    OTHER_CAUSE,
    NO_PROBLEM,
    UNKNOWN,
    TRIPPED,

    // Switched on: does it help?
    MODULE_INACTIVE,
    UNSUPPORTED,
    /** Everything is set up; it has to be parked once. */
    WAITING,
    HELPED,
    HELPED_PARTLY,
    NOT_HELPING,
    /** Parked since, but the lock wasn't released. */
    NOT_RELEASED;

    companion object {
        /** Asleep for this share of the time counts as sleeping. */
        const val GOOD_SHARE = 0.8f

        /** Less than this is not worth calling sleep. */
        const val POOR_SHARE = 0.2f

        fun of(facts: SleepFacts): SleepVerdict {
            val measured = facts.records.filter { !it.isRestart }
            if (facts.isOn) {
                if (facts.hook == null) return MODULE_INACTIVE
                if (facts.hook.state == HookState.NO_LOCK) return UNSUPPORTED
                val last = measured.firstOrNull { it.endedAt >= facts.onSince } ?: return WAITING
                return when {
                    last.share >= GOOD_SHARE -> HELPED
                    !last.wasReleased -> NOT_RELEASED
                    last.share >= POOR_SHARE -> HELPED_PARTLY
                    else -> NOT_HELPING
                }
            }
            if (facts.isTripped) return TRIPPED
            // How it sleeps by itself, without help.
            val last = measured.firstOrNull { !it.wasReleased }
            if (last != null && last.share >= GOOD_SHARE) return NO_PROBLEM
            val locks = facts.locks ?: return UNKNOWN
            return when {
                locks.firmwareHeldMs != null -> if (last != null) PROBLEM_CONFIRMED else PROBLEM_LIKELY
                last != null -> OTHER_CAUSE
                else -> NO_PROBLEM
            }
        }
    }
}

/** Whether a start of the unit while it was parked is held against the feature. */
internal enum class RestartCause {
    /** The unit's power controller cuts the power after 3 days. */
    POWER_CUT,
    /** Within hours of parking: it may not have woken up again. */
    SUSPICIOUS,
    /** In between; units also do that without this feature. */
    UNCLEAR;

    companion object {
        /** The power controller counts to 72 h, with a clock that is a few percent off. */
        private const val POWER_CUT_MS = 70 * 3_600_000L
        private const val SUSPICIOUS_MS = 24 * 3_600_000L

        fun of(parkedMs: Long): RestartCause = when {
            parkedMs >= POWER_CUT_MS -> POWER_CUT
            parkedMs < SUSPICIOUS_MS -> SUSPICIOUS
            else -> UNCLEAR
        }
    }
}
