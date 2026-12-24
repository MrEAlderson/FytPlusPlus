package de.marcely.fytplusplus.ui.features.androidauto

import android.content.Context
import android.util.Log
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.str
import java.io.File

/**
 * Fix for the stuck "Connecting to Android Auto" notification on the FYT 7870.
 *
 * The QCC Bluetooth module advertises the wireless Android Auto service from its own signed
 * firmware, so the phone keeps trying to open a wireless AA session even when CarLink is frozen
 * or disabled, and shows a never-ending "Connecting..." notification. There is no host-side
 * switch to stop the module advertising it, and the firmware is signed, so it can't be patched
 * non-destructively.
 *
 * Instead of stopping the advertisement, this takes CarLink's place on the module's AT channel
 * ([DEV_PATH]) and, the moment a wireless AA link comes up, answers the phone's handshake with a
 * rejection message so the phone gives up the attempt *without* a Bluetooth reconnection. The
 * actual work is a tiny root shell daemon ([R.raw.aa_reject]) that outlives the app and keeps
 * running while the car sleeps; this object only writes it out, launches it detached, and stops it.
 *
 * Limitations (surfaced in the Features screen):
 *  - Needs Root (it opens a kernel device and freezes a system app).
 *  - Only one process may read the AT channel, so CarLink is frozen while this is active. A plain
 *    disable auto-re-enables on this firmware, so it is force-stopped + disabled + suspended, and a
 *    watchdog re-freezes it if the firmware starts it again. This also disables wired/USB Android
 *    Auto. Switching the feature off fully restores CarLink.
 *  - The phone may briefly retry. Nothing is written to firmware, so it is always reversible.
 */
object AndroidAutoReject {
    private const val TAG = "AndroidAutoReject"

    /** The module's AT command channel, shared with (normally owned by) CarLink. */
    const val DEV_PATH = "/dev/auto_serial"

    private const val SCRIPT_NAME = "aa_reject.sh"
    private const val PID_NAME = "aa_reject.pid"
    private const val LOG_NAME = "aa_reject.log"

    sealed interface Result {
        /** The daemon is running (enable) or confirmed stopped (disable). */
        data class Ok(val isActive: Boolean) : Result
        data class Failure(val message: String) : Result
    }

    private fun scriptFile(context: Context) = File(context.filesDir, SCRIPT_NAME)
    private fun pidFile(context: Context) = File(context.filesDir, PID_NAME)
    private fun logFile(context: Context) = File(context.filesDir, LOG_NAME)

    /**
     * The last [lines] lines of the daemon's activity log (what it saw and what it answered), or
     * null if there is none yet. The daemon runs as root, so it is read via the shell. Blocking.
     */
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
     * Starts the daemon ([enabled] true) or stops it. Blocking; call off the main thread.
     * Requires active Root/Shizuku/ADB access with a working `su`. The mode (respond vs capture)
     * is read from [PreferenceManager.isAndroidAutoRejectCaptureMode].
     */
    fun apply(context: Context, enabled: Boolean): Result {
        if (!SUExecutor.isAccessActive.value) {
            return Result.Failure(str(R.string.android_auto_reject_needs_root_settings_access_open, DEV_PATH))
        }
        return if (enabled) start(context) else stop(context)
    }

    /** Stops and starts again, e.g. after switching between respond and capture mode. Blocking. */
    fun restart(context: Context): Result {
        if (!SUExecutor.isAccessActive.value) {
            return Result.Failure(str(R.string.android_auto_reject_needs_root_settings_access_open, DEV_PATH))
        }
        stop(context)
        return start(context)
    }

    /**
     * Relaunches the daemon if the user opted in but it isn't running (e.g. it was killed in sleep,
     * or the unit rebooted). No-op otherwise. Blocking; safe to call on every boot/ACC-ON/resume.
     */
    fun ensureRunning(context: Context) {
        val prefs = PreferenceManager.getInstance(context)
        if (!prefs.isAndroidAutoRejectEnabled) return
        if (!SUExecutor.isAccessActive.value) return
        if (isActive(context)) return
        Log.i(TAG, "Responder is enabled but not running; relaunching.")
        start(context)
    }

    private fun start(context: Context): Result {
        val script = try {
            writeScript(context)
        } catch (e: Exception) {
            Log.e(TAG, "Could not write the responder script", e)
            return Result.Failure(str(R.string.android_auto_reject_could_not_write_responder_script, e.message ?: e.javaClass.simpleName))
        }

        val dir = context.filesDir.absolutePath
        // Capture mode only logs the phone's handshake; respond mode also refuses it.
        val action = if (PreferenceManager.getInstance(context).isAndroidAutoRejectCaptureMode) "capture" else "start"
        // setsid + background + detached stdio: the daemon reparents to init and survives both this
        // command returning and the app process being killed (sleep cleanup). The launching command
        // itself returns at once, well within the shell timeout.
        val launch = "setsid sh $script $dir $action </dev/null >/dev/null 2>&1 &"
        val result = SUExecutor.execute(launch, asRootUser = true)
        if (!result.isSuccess) {
            return Result.Failure(str(R.string.android_auto_reject_could_not_start_responder_exit, result.exitCode))
        }

        // The daemon writes its PID file right after launch; give it a moment, then confirm.
        repeat(10) {
            if (isActive(context)) return Result.Ok(true)
            try { Thread.sleep(150) } catch (_: InterruptedException) {}
        }
        // Launched but not yet confirmed: still report success so the UI reflects the intent; the
        // boot/ACC-ON re-apply and the next status read will correct a genuine failure.
        Log.w(TAG, "Responder launched but PID file not seen yet")
        return Result.Ok(true)
    }

    private fun stop(context: Context): Result {
        val script = scriptFile(context)
        val dir = context.filesDir.absolutePath
        // Use the on-disk script if present; fall back to an inline stop so CarLink is always restored.
        val cmd = if (script.exists()) {
            "sh ${script.absolutePath} $dir stop"
        } else {
            // Fallback if the script is somehow gone: kill daemon + watchdog and fully restore CarLink.
            val pid = pidFile(context).absolutePath
            val watch = File(context.filesDir, "aa_reject.watch.pid").absolutePath
            "for f in $watch $pid; do if [ -f \$f ]; then kill \"\$(cat \$f)\" 2>/dev/null; rm -f \$f; fi; done; " +
                "pm unsuspend --user 0 com.syu.carlink >/dev/null 2>&1; pm enable com.syu.carlink >/dev/null 2>&1"
        }
        val result = SUExecutor.execute(cmd, asRootUser = true)
        if (!result.isSuccess && isActive(context)) {
            return Result.Failure(str(R.string.android_auto_reject_could_not_stop_responder_exit, result.exitCode))
        }
        return Result.Ok(false)
    }

    /** Copies the bundled daemon from res/raw to the app's files dir, overwriting any older copy. */
    private fun writeScript(context: Context): String {
        val file = scriptFile(context)
        // Strip CRs: the unit's shell can't parse a script saved with Windows line endings.
        val text = context.resources.openRawResource(R.raw.aa_reject).bufferedReader().use { it.readText() }
        file.writeText(text.replace("\r", ""))
        return file.absolutePath
    }
}
