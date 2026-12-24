package de.marcely.fytplusplus.ui.autostart

import androidx.annotation.StringRes
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.util.str
import org.json.JSONObject

/** Why an auto-start item is launched. [note] is shown in the event history. */
enum class LaunchReason(@param:StringRes private val noteRes: Int?, val wasKilled: Boolean) {
    /** Activities and services: always (re)started, there is nothing to check. */
    CONFIGURED(null, false),
    NOT_RUNNING(null, false),
    KILLED(R.string.app_health_had_been_closed, true),
    RESTARTED(R.string.app_health_had_been_killed_only_process, true),
    IDLE(R.string.app_health_only_background_process_was_running, false),
    WORK_STOPPED(R.string.app_health_background_service_or_overlay_had, true);

    val note: String? get() = noteRes?.let { str(it) }
}

/**
 * Decides whether an auto-start app is really working, not just "has a process".
 *
 * A process alone proves nothing: when the firmware kills an app, Android soon starts a new, empty
 * process for it (a sync job, a push message, a widget update, a sticky service). `pidof` then finds
 * it and the app used to count as running, although its overlay and services were gone.
 *
 * So the process that was started properly is remembered (boot, pid and kernel start time, which
 * together identify exactly one process). Any other process means the app was killed in between.
 * `oom_score_adj` tells what the process is doing: Android keeps apps with a foreground service or
 * an overlay window at 200-250 and puts those doing nothing at 900 and above.
 */
internal object AppHealth {

    data class ProcessSnapshot(
        /** Identifies the process within this boot; null if its details could not be read. */
        val token: String?,
        /** Null if it could not be read. */
        val oomAdj: Int?
    )

    /** What is remembered about an app's process that is known to have been started properly. */
    data class Record(
        val boot: Int,
        val token: String,
        /** It had a foreground service or overlay at some point. */
        val hadBackgroundWork: Boolean = false,
        /** Consecutive checks that found that work gone. */
        val lostChecks: Int = 0,
        /** Already relaunched for that reason: at most once per process, never in a loop. */
        val relaunchedForLoss: Boolean = false
    )

    /**
     * [record] is what to remember from now on (null = nothing). [isUndecided]: the process is only
     * briefly important (starting up, handling a broadcast), so it can't be judged right now.
     */
    data class Verdict(val launch: LaunchReason?, val record: Record?, val isUndecided: Boolean = false)

    private const val ADJ_VISIBLE_MAX = 199
    private const val ADJ_BACKGROUND_WORK_MAX = 250
    private const val ADJ_CACHED_MIN = 900
    private const val LOST_CHECKS_BEFORE_RELAUNCH = 2

    private val PACKAGE_NAME = Regex("^[A-Za-z0-9_.]+$")

    /** Prints "pid <pid>", the stat line and oom_score_adj of the app's main process, if it runs. */
    fun snapshotCommand(packageName: String): String? {
        if (!PACKAGE_NAME.matches(packageName)) return null
        return "for p in \$(pidof $packageName); do echo \"pid \$p\"; " +
            "cat /proc/\$p/stat /proc/\$p/oom_score_adj; done 2>/dev/null; true"
    }

    /** Null = not running (a zombie counts as not running). */
    fun parseSnapshot(output: String): ProcessSnapshot? {
        val lines = output.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val start = lines.indexOfFirst { it.startsWith("pid ") }
        if (start < 0) return null
        val pid = lines[start].removePrefix("pid ").trim()
        val section = lines.drop(start + 1).takeWhile { !it.startsWith("pid ") }
        // "1234 (name) S 1 ...": the name may contain spaces and brackets, so split after the last ')'.
        val stat = section.firstOrNull { it.startsWith("$pid (") && it.contains(')') }
            ?.substringAfterLast(')')?.trim()?.split(' ')
        if (stat?.firstOrNull() == "Z") return null
        val startTime = stat?.getOrNull(19)?.toLongOrNull()
        val adj = section.lastOrNull()?.toIntOrNull()
        return ProcessSnapshot(startTime?.let { "$pid:$it" }, adj)
    }

    /**
     * @param snapshot the app's current process, null if it has none
     * @param record what is remembered, null if nothing
     * @param isInFront whether the user is looking at the app right now (only called if needed)
     */
    fun evaluate(snapshot: ProcessSnapshot?, record: Record?, boot: Int, isInFront: () -> Boolean): Verdict {
        val known = record?.takeIf { it.boot == boot }
        if (snapshot == null) {
            return Verdict(if (known != null) LaunchReason.KILLED else LaunchReason.NOT_RUNNING, null)
        }
        // Details unreadable: all that is known is that a process exists, so leave it alone.
        val token = snapshot.token ?: return Verdict(null, known)
        val adj = snapshot.oomAdj
        if (known != null && known.token == token) return evaluateKnownProcess(known, adj)

        // A process that FYT++ did not see being started properly.
        val trusted = Record(boot, token)
        return when {
            // The user opened it.
            adj != null && adj <= ADJ_VISIBLE_MAX && isInFront() -> Verdict(null, trusted)
            adj != null && adj <= ADJ_VISIBLE_MAX -> Verdict(null, known, isUndecided = true)
            known != null -> Verdict(LaunchReason.RESTARTED, known)
            adj == null -> Verdict(null, trusted)
            adj <= ADJ_BACKGROUND_WORK_MAX -> Verdict(null, trusted.copy(hadBackgroundWork = true))
            else -> Verdict(LaunchReason.IDLE, null)
        }
    }

    private fun evaluateKnownProcess(known: Record, adj: Int?): Verdict = when {
        adj == null -> Verdict(null, known)
        adj in (ADJ_VISIBLE_MAX + 1)..ADJ_BACKGROUND_WORK_MAX ->
            Verdict(null, known.copy(hadBackgroundWork = true, lostChecks = 0))
        adj >= ADJ_CACHED_MIN && known.hadBackgroundWork && !known.relaunchedForLoss -> {
            val lost = known.lostChecks + 1
            Verdict(
                if (lost >= LOST_CHECKS_BEFORE_RELAUNCH) LaunchReason.WORK_STOPPED else null,
                known.copy(lostChecks = lost)
            )
        }
        else -> Verdict(null, known.copy(lostChecks = 0))
    }

    /** What to remember right after FYT++ has launched the app; null if it is not running. */
    fun recordAfterLaunch(snapshot: ProcessSnapshot?, before: Record?, reason: LaunchReason, boot: Int): Record? {
        val token = snapshot?.token ?: return null
        val sameProcess = before != null && before.boot == boot && before.token == token
        return Record(
            boot = boot,
            token = token,
            relaunchedForLoss = sameProcess && (before!!.relaunchedForLoss || reason == LaunchReason.WORK_STOPPED)
        )
    }

    // ------------------------------------------------------------------ persistence

    fun parseRecords(json: String): Map<String, Record> = try {
        val root = JSONObject(json)
        root.keys().asSequence().associateWith { pkg ->
            val o = root.getJSONObject(pkg)
            Record(
                boot = o.getInt(str(R.string.common_boot)),
                token = o.getString("token"),
                hadBackgroundWork = o.optBoolean("work"),
                lostChecks = o.optInt("lost"),
                relaunchedForLoss = o.optBoolean("relaunched")
            )
        }
    } catch (_: Exception) {
        emptyMap()
    }

    fun serializeRecords(records: Map<String, Record>): String {
        val root = JSONObject()
        records.forEach { (pkg, record) ->
            root.put(pkg, JSONObject().apply {
                put("boot", record.boot)
                put("token", record.token)
                put("work", record.hadBackgroundWork)
                put("lost", record.lostChecks)
                put("relaunched", record.relaunchedForLoss)
            })
        }
        return root.toString()
    }
}
