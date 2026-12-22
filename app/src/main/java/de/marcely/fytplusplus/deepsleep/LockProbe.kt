package de.marcely.fytplusplus.deepsleep

import de.marcely.fytplusplus.shell.SUExecutor

/**
 * The wake locks Android lists in `dumpsys power`.
 *
 * @param firmwareHeldMs how long com.syu.ms has been holding its lock (awake time), null if it doesn't
 * @param others the names of the other locks that keep the processor awake
 */
internal data class LockSnapshot(val firmwareHeldMs: Long?, val others: List<String>)

internal object LockProbe {
    private const val SEPARATOR = "--pid--"

    /** `PARTIAL_WAKE_LOCK  'WAKE_LOCK' ACQ=-1d23h6m3s12ms LONG (uid=1000 pid=2451)` */
    private val LOCK = Regex("""^\s*PARTIAL_WAKE_LOCK\s+'(.*)'(.*)\(uid=(\d+)(?: pid=(\d+))?.*\)\s*$""")
    private val HELD_FOR = Regex("""ACQ=-(\S+)""")
    private val PART = Regex("""(\d+)(ms|d|h|m|s)""")

    /** Blocking. Null if the shell couldn't answer. */
    fun read(): LockSnapshot? {
        val result = SUExecutor.execute("dumpsys power | grep PARTIAL_WAKE_LOCK; echo $SEPARATOR; pidof com.syu.ms")
        return if (SEPARATOR in result.stdout) parse(result.stdout) else null
    }

    fun parse(output: String): LockSnapshot {
        val pids = output.substringAfter(SEPARATOR, "").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        var heldMs: Long? = null
        val others = ArrayList<String>()
        output.substringBefore(SEPARATOR).lineSequence().forEach { line ->
            val (tag, flags, _, pid) = LOCK.find(line)?.destructured ?: return@forEach
            if (" DISABLED" in flags) return@forEach
            if (tag == "WAKE_LOCK" && pid in pids) {
                heldMs = HELD_FOR.find(flags)?.let { parseDuration(it.groupValues[1]) } ?: 0L
            } else {
                others += tag
            }
        }
        return LockSnapshot(heldMs, others.distinct())
    }

    /** Android's own format, e.g. `1d23h6m3s12ms`. */
    fun parseDuration(text: String): Long = PART.findAll(text).sumOf { part ->
        part.groupValues[1].toLong() * when (part.groupValues[2]) {
            "d" -> 86_400_000L
            "h" -> 3_600_000L
            "m" -> 60_000L
            "s" -> 1_000L
            else -> 1L
        }
    }
}
