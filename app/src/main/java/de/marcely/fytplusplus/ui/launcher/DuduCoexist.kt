package de.marcely.fytplusplus.ui.launcher

import android.content.Context
import android.util.Log
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.str
import java.io.File

/**
 * Experimental "DUDU coexistence" method for keeping a custom launcher while the stock DUDU
 * launcher ([DUDU_PKG]) stays usable.
 *
 * Making a custom launcher the system HOME (`persist.lsec.launcher`) trips DUDU's anti-replacement
 * watchdog (`com.dudu.autoui.manage.console.impl.duduos.c0`): once it is no longer the resolved
 * HOME it unbinds its MCU/base bridge (so "system info" goes blank), shells
 * `pm set-home-activity com.dudu.autoui` on every tick, and sibling handlers `System.exit(0)` — so
 * its Settings render all-white.
 *
 * Instead of demoting DUDU, this keeps DUDU registered as HOME (watchdog satisfied → bridge stays
 * bound, no self-exit) and runs a tiny detached root daemon ([R.raw.dudu_coexist]) that overlays
 * the chosen launcher ([PreferenceManager.preferredLauncherComponent]) and, whenever DUDU's
 * `LauncherActivity` comes to the front (a HOME press), pops the chosen launcher back in front of
 * it. Only DUDU's launcher activity is bounced, so its Settings / system-info activities stay
 * reachable.
 *
 * Limitations (surfaced in the Features screen):
 *  - Needs Root (sets a persist.* property and force-launches apps from the background).
 *  - A launcher must be chosen in the launcher details first ([PreferenceManager.preferredLauncherComponent]).
 *  - The HOME-press redirect is poll-based (~1 s), so DUDU's launcher may flash briefly before the
 *    chosen launcher comes back on top.
 *  - Reversible: the only persistent change is the HOME assignment, restored by the launcher details'
 *    "Reset Default Launcher".
 */
object DuduCoexist {
    private const val TAG = "DuduCoexist"

    const val DUDU_PKG = "com.dudu.autoui"

    private const val SCRIPT_NAME = "dudu_coexist.sh"
    private const val PID_NAME = "dudu_coexist.pid"
    private const val LOG_NAME = "dudu_coexist.log"

    sealed interface Result {
        /** The daemon is running (enable) or confirmed stopped (disable). */
        data class Ok(val isActive: Boolean) : Result
        data class Failure(val message: String) : Result
    }

    private fun scriptFile(context: Context) = File(context.filesDir, SCRIPT_NAME)
    private fun pidFile(context: Context) = File(context.filesDir, PID_NAME)
    private fun logFile(context: Context) = File(context.filesDir, LOG_NAME)

    /** The launcher the daemon overlays, or null if none has been chosen yet. */
    fun overlayTarget(context: Context): String? =
        PreferenceManager.getInstance(context).preferredLauncherComponent?.takeIf { it.isNotBlank() }

    /** The last [lines] lines of the daemon's log, or null if there is none yet. Blocking. */
    fun readLog(context: Context, lines: Int = 12): String? {
        val log = logFile(context).absolutePath
        val result = SUExecutor.execute("if [ -f $log ]; then tail -n $lines $log; fi", asRootUser = true)
        return result.stdout.trim().takeIf { it.isNotEmpty() }
    }

    /**
     * True if the daemon's PID file names a live process that really is the daemon. Reads via the
     * shell (root owns the file). The command line is checked too: PIDs are reused after a reboot,
     * so a stale PID file can name an unrelated process.
     */
    fun isActive(context: Context): Boolean {
        val pid = pidFile(context).absolutePath
        val cmd = "p=\$(cat $pid 2>/dev/null); if [ -n \"\$p\" ] && kill -0 \"\$p\" 2>/dev/null && " +
            "tr '\\0' ' ' < \"/proc/\$p/cmdline\" 2>/dev/null | grep -q '$SCRIPT_NAME'; then echo RUNNING; fi"
        return SUExecutor.execute(cmd, asRootUser = true).stdout.contains("RUNNING")
    }

    /**
     * Starts the coexistence daemon ([enabled] true) or stops it. Blocking; call off the main
     * thread. Requires active Root/Shizuku/ADB access with a working `su`, and a chosen launcher.
     */
    fun apply(context: Context, enabled: Boolean): Result {
        if (!enabled) return stop(context)
        if (!SUExecutor.isAccessActive.value) {
            return Result.Failure(str(R.string.dudu_coexist_needs_root_settings_access_keep))
        }
        val target = overlayTarget(context)
            ?: return Result.Failure(str(R.string.common_pick_launcher_use_first))
        return start(context, target)
    }

    /**
     * Relaunches the daemon if the user opted in but it isn't running (killed in sleep, or the unit
     * rebooted). No-op otherwise. Blocking; safe to call on every boot / ACC-ON / resume.
     */
    fun ensureRunning(context: Context) {
        val prefs = PreferenceManager.getInstance(context)
        if (!prefs.isDuduCoexistEnabled) return
        if (!SUExecutor.isAccessActive.value) return
        if (isActive(context)) return
        val target = overlayTarget(context) ?: return
        Log.i(TAG, "Coexistence is enabled but not running; relaunching.")
        start(context, target)
    }

    private fun start(context: Context, target: String): Result {
        val script = try {
            writeScript(context)
        } catch (e: Exception) {
            Log.e(TAG, "Could not write the coexistence script", e)
            return Result.Failure(str(R.string.dudu_coexist_could_not_write_coexistence_script, e.message ?: e.javaClass.simpleName))
        }

        val dir = context.filesDir.absolutePath
        // A fresh target may differ from a daemon already running: stop it first so the new overlay
        // target takes effect.
        if (isActive(context)) stop(context)

        // setsid + background + detached stdio: the daemon reparents to init and survives both this
        // command returning and the app process being killed (sleep cleanup).
        val launch = "setsid sh '$script' '$dir' '$target' start </dev/null >/dev/null 2>&1 &"
        val result = SUExecutor.execute(launch, asRootUser = true)
        if (!result.isSuccess) {
            return Result.Failure(str(R.string.dudu_coexist_could_not_start_coexistence_exit, result.exitCode))
        }

        repeat(10) {
            if (isActive(context)) return Result.Ok(true)
            try { Thread.sleep(150) } catch (_: InterruptedException) {}
        }
        // Launched but not yet confirmed: report success so the UI reflects the intent; the next
        // status read / boot re-apply corrects a genuine failure.
        Log.w(TAG, "Coexistence launched but PID file not seen yet")
        return Result.Ok(true)
    }

    private fun stop(context: Context): Result {
        val script = scriptFile(context)
        val dir = context.filesDir.absolutePath
        val cmd = if (script.exists()) {
            "sh '${script.absolutePath}' '$dir' '' stop"
        } else {
            // Fallback if the script is somehow gone: kill the daemon by its PID file.
            val pid = pidFile(context).absolutePath
            "if [ -f $pid ]; then kill \"\$(cat $pid)\" 2>/dev/null; rm -f $pid; fi"
        }
        val result = SUExecutor.execute(cmd, asRootUser = true)
        if (!result.isSuccess && isActive(context)) {
            return Result.Failure(str(R.string.dudu_coexist_could_not_stop_coexistence_exit, result.exitCode))
        }
        return Result.Ok(false)
    }

    /** Copies the bundled daemon from res/raw to the app's files dir, overwriting any older copy. */
    private fun writeScript(context: Context): String {
        val file = scriptFile(context)
        // Strip CRs: the unit's shell can't parse a script saved with Windows line endings.
        val text = context.resources.openRawResource(R.raw.dudu_coexist).bufferedReader().use { it.readText() }
        file.writeText(text.replace("\r", ""))
        return file.absolutePath
    }
}
