package de.marcely.fytplusplus.deepsleep

/** The firmware's wake lock, as far as [LockKeeper] needs it. */
internal interface HeldLock {
    val isHeld: Boolean
    fun acquire()
    fun release()
}

/** What the hook in com.syu.ms last reported through [DeepSleepHook.PROP_STATUS]. */
enum class HookState(val key: String) {
    /** Found the lock; it is held, as the firmware wants it. */
    READY("ready"),

    /** The unit is parked and the lock is released. */
    RELEASED("released"),

    /** This firmware has no such lock, or it can't be released. */
    NO_LOCK("nolock")
}

/** [releases] counts up while com.syu.ms lives, so that FYT++ sees afterwards whether it happened. */
data class HookStatus(val state: HookState, val releases: Int) {
    override fun toString() = "${state.key}:$releases"

    companion object {
        /** Null if the hook never reported: the module isn't loaded in com.syu.ms. */
        fun parse(raw: String?): HookStatus? {
            val parts = raw?.trim()?.split(':') ?: return null
            val state = HookState.entries.firstOrNull { it.key == parts[0] } ?: return null
            return HookStatus(state, parts.getOrNull(1)?.toIntOrNull() ?: 0)
        }
    }
}

/**
 * Gives the firmware's wake lock away while the unit is parked, and takes it back afterwards. Whatever
 * goes wrong, the firmware ends up holding its lock again. All calls come from one thread.
 */
internal class LockKeeper(
    private val lock: HeldLock,
    private val isEnabled: () -> Boolean,
    private val isParked: () -> Boolean,
    private val report: (HookStatus) -> Unit
) {
    private var releases = 0
    private var isReleased = false

    fun start() = report(HookStatus(HookState.READY, releases))

    /** The display has been off for a while. */
    fun onParked() {
        if (isReleased || !isEnabled() || !isParked() || !lock.isHeld) return
        lock.release()
        if (lock.isHeld) {
            // Acquired more than once: not the lock this was made for. Undo and leave it alone.
            lock.acquire()
            report(HookStatus(HookState.NO_LOCK, releases))
            return
        }
        isReleased = true
        releases++
        report(HookStatus(HookState.RELEASED, releases))
        // Somebody came back in this very moment; the wake-up may already have been handled.
        if (!isParked()) onAwake()
    }

    /** The display is on again. */
    fun onAwake() {
        if (!isReleased) return
        if (!lock.isHeld) lock.acquire()
        isReleased = false
        report(HookStatus(HookState.READY, releases))
    }
}
