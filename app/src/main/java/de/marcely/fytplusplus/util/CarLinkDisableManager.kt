package de.marcely.fytplusplus.util

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.util.Log
import de.marcely.fytplusplus.SystemProperties
import de.marcely.fytplusplus.events.EventCategory
import de.marcely.fytplusplus.events.EventLevel
import de.marcely.fytplusplus.events.EventLog
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.shell.shellQuote
import org.json.JSONArray

/**
 * Switches off FYT's CarLink (wireless Android Auto / CarPlay), so that it stops answering phones.
 *
 * Why `pm disable-user` alone is not enough:
 *  - It only blocks *new* starts of CarLink's components. Android's force-stop, which disabling
 *    implies, skips processes of `persistent` system apps. Such a process keeps running, still holds
 *    the Bluetooth module's serial port (/dev/auto_serial on units with FYT's own module) and still
 *    answers the phone, while its screens can no longer open: the phone stays at "connecting".
 *  - A FYT unit sleeps instead of rebooting, so that process can live on for weeks.
 *  - Android starts persistent apps at boot without checking whether they are disabled.
 *
 * So: ask CarLink to drop the phone, disable it, stop it, kill what is left, and look again. If it
 * still comes back, the package is uninstalled for the user (data and the system APK stay; undone
 * with `install-existing`): Android never starts a package that is not installed for the user.
 */
object CarLinkDisableManager {
    private const val TAG = "CarLinkDisableManager"

    const val PROP_DISABLE_APPS = "persist.lsec.disable_apps"
    const val CARLINK_PACKAGE = "com.syu.carlink"

    /** Exported CarLink service action that releases the connected phone. */
    private const val ACTION_DISCONNECT = "com.syu.carlink.disconnect"

    /** How long a killed persistent process gets to come back before it is looked for again. */
    private const val RESPAWN_WAIT_MS = 2_500L

    data class Status(
        /** On the device, even if uninstalled for the user. */
        val isPresent: Boolean,
        /** Uninstalled for the user (the strongest way of disabling it). */
        val isRemoved: Boolean,
        val isPackageDisabled: Boolean,
        val isInDisableApps: Boolean,
        /** Null = unknown (no shell access). */
        val isRunning: Boolean?
    ) {
        /** Its components can't be started. Says nothing about a process that is still running. */
        val isDisabled: Boolean get() = isRemoved || isPackageDisabled
    }

    data class Result(val isSuccess: Boolean, val message: String, val status: Status)

    private val lock = Any()

    // ------------------------------------------------------------------ pure helpers (unit tested)

    /** Parses the property value. Empty = empty list; null = unexpected format (must not be modified). */
    fun parseList(raw: String): List<String>? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        return try {
            val array = JSONArray(trimmed)
            val result = ArrayList<String>(array.length())
            for (i in 0 until array.length()) {
                val entry = array.get(i) as? String ?: return null
                result.add(entry)
            }
            result
        } catch (_: Exception) {
            null
        }
    }

    /** Serializes in compact JSON format, e.g. `["com.syu.carlink"]`. */
    fun serializeList(packages: List<String>): String =
        packages.joinToString(separator = ",", prefix = "[", postfix = "]") { "\"$it\"" }

    /** Adds or removes [packageName] while keeping every other entry and its order. */
    fun withPackage(list: List<String>, packageName: String, disable: Boolean): List<String> =
        if (disable) {
            if (packageName in list) list else list + packageName
        } else {
            list.filter { it != packageName }
        }

    /** PIDs of CarLink's processes (`com.syu.carlink` and `com.syu.carlink:name`) in `ps -A -o PID,NAME`. */
    internal fun parsePids(psOutput: String): List<Int> = psOutput.lines().mapNotNull { line ->
        val parts = line.trim().split(Regex("\\s+"), limit = 2)
        val name = parts.getOrNull(1) ?: return@mapNotNull null
        if (name == CARLINK_PACKAGE || name.startsWith("$CARLINK_PACKAGE:")) parts[0].toIntOrNull() else null
    }

    /** True if `pm list packages` output contains exactly CarLink. */
    internal fun listsCarLink(output: String): Boolean =
        output.lines().any { it.trim() == "package:$CARLINK_PACKAGE" }

    // ------------------------------------------------------------------ device access

    /**
     * Reads the property. Returns null when the value is unknown or cannot be accessed.
     */
    fun readProperty(): String? {
        val direct = SystemProperties.get(PROP_DISABLE_APPS)
        if (!direct.isNullOrEmpty()) return direct
        if (!SUExecutor.isAccessActive.value) return null
        val result = SUExecutor.execute("getprop $PROP_DISABLE_APPS")
        return if (result.isSuccess) result.stdout.trim() else null
    }

    /** Null = could not be read. */
    private fun runningPids(): List<Int>? {
        if (!SUExecutor.isAccessActive.value) return null
        val result = SUExecutor.execute("ps -A -o PID,NAME")
        return if (result.isSuccess) parsePids(result.stdout) else null
    }

    private fun applicationInfo(context: Context): ApplicationInfo? = try {
        @Suppress("DEPRECATION")
        context.packageManager.getApplicationInfo(
            CARLINK_PACKAGE,
            PackageManager.MATCH_DISABLED_COMPONENTS or PackageManager.MATCH_UNINSTALLED_PACKAGES
        )
    } catch (_: Exception) {
        null
    }

    /** Blocking (shell I/O); call from a background thread. */
    fun readStatus(context: Context): Status {
        val info = applicationInfo(context)
        var isInstalled = info != null && (info.flags and ApplicationInfo.FLAG_INSTALLED) != 0
        var isPresent = info != null
        if (!isInstalled && SUExecutor.isAccessActive.value) {
            // An app that is uninstalled for the user can be invisible to FYT++; the shell sees it.
            val installed = SUExecutor.execute("pm list packages --user 0 $CARLINK_PACKAGE")
            val known = SUExecutor.execute("pm list packages -u --user 0 $CARLINK_PACKAGE")
            if (installed.isSuccess) isInstalled = listsCarLink(installed.stdout)
            if (known.isSuccess) isPresent = isInstalled || listsCarLink(known.stdout)
        }
        val isPackageDisabled = isInstalled && try {
            when (context.packageManager.getApplicationEnabledSetting(CARLINK_PACKAGE)) {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED -> true
                else -> false
            }
        } catch (_: Exception) {
            false
        }
        return Status(
            isPresent = isPresent,
            isRemoved = isPresent && !isInstalled,
            isPackageDisabled = isPackageDisabled,
            isInDisableApps = parseList(readProperty().orEmpty())?.contains(CARLINK_PACKAGE) == true,
            isRunning = runningPids()?.isNotEmpty()
        )
    }

    /**
     * Adds or removes [CARLINK_PACKAGE] in [PROP_DISABLE_APPS] (needs root, otherwise it just fails).
     * If the resulting list is empty, removes the complete system property.
     */
    private fun updateProperty(disabled: Boolean): Boolean {
        // Unknown is not empty: writing then would drop other entries.
        val raw = readProperty() ?: return false
        val current = parseList(raw)
        if (current == null) {
            Log.w(TAG, "$PROP_DISABLE_APPS has an unexpected format ($raw); not modified.")
            return false
        }
        val updated = withPackage(current, CARLINK_PACKAGE, disabled)
        if (updated == current) return true

        val value = if (updated.isEmpty()) "" else serializeList(updated)
        if (value.length > SleepCleanupExemption.MAX_PROP_VALUE_LENGTH) {
            Log.w(TAG, "$PROP_DISABLE_APPS would exceed the property limit; not modified.")
            return false
        }
        val result = SUExecutor.execute("setprop $PROP_DISABLE_APPS ${shellQuote(value)}", asRootUser = true)
        if (!result.isSuccess) {
            Log.w(TAG, "Failed to update $PROP_DISABLE_APPS: exit=${result.exitCode} ${result.stderr}")
        }
        return result.isSuccess
    }

    /** Disables or enables CarLink and reports what was really achieved. Blocking, takes a few seconds. */
    fun setDisabled(context: Context, disabled: Boolean): Result = synchronized(lock) {
        if (!SUExecutor.isAccessActive.value) {
            return Result(false, "Active shell access (Root, Shizuku, or ADB) is required to modify CarLink.", readStatus(context))
        }
        if (disabled) disable(context) else enable(context)
    }

    private fun enable(context: Context): Result {
        val before = readStatus(context)
        if (before.isRemoved) SUExecutor.execute("cmd package install-existing --user 0 $CARLINK_PACKAGE")
        val result = SUExecutor.execute("pm enable --user 0 $CARLINK_PACKAGE")
        updateProperty(false)
        val status = readStatus(context)
        return if (!status.isDisabled) {
            Result(true, "CarLink is enabled. Restart the unit if it doesn't work right away.", status)
        } else {
            Result(false, "CarLink could not be enabled: ${result.stderr.ifBlank { "exit code ${result.exitCode}" }}", status)
        }
    }

    private fun disable(context: Context): Result {
        // While it can still react: let it drop the phone properly.
        val release = SUExecutor.execute("am start-service --user 0 -a $ACTION_DISCONNECT -p $CARLINK_PACKAGE")
        if (release.isSuccess) sleep(500)

        if (!readStatus(context).isDisabled) {
            val result = SUExecutor.execute("pm disable-user --user 0 $CARLINK_PACKAGE")
            if (!result.isSuccess) SUExecutor.execute("pm disable --user 0 $CARLINK_PACKAGE")
        }
        updateProperty(true)
        SUExecutor.execute("am force-stop --user 0 $CARLINK_PACKAGE")

        var status = readStatus(context)
        // Never killed once it is uninstalled for the user: Android would try to restart the
        // persistent process of a package it can no longer find.
        if (status.isRunning == true && !status.isRemoved) {
            val pids = runningPids().orEmpty()
            if (pids.isNotEmpty()) {
                Log.i(TAG, "CarLink survived the force-stop (persistent); killing $pids.")
                SUExecutor.execute("kill -9 ${pids.joinToString(" ")}", asRootUser = true)
                sleep(RESPAWN_WAIT_MS)
            }
            if (runningPids()?.isNotEmpty() == true) {
                Log.i(TAG, "CarLink came back; uninstalling it for the user.")
                val removal = SUExecutor.execute("pm uninstall -k --user 0 $CARLINK_PACKAGE")
                if (!removal.isSuccess) Log.w(TAG, "Uninstall failed: ${removal.stdout} ${removal.stderr}")
            }
            status = readStatus(context)
        }

        return when {
            !status.isDisabled && status.isPresent ->
                Result(false, "CarLink could not be disabled. The firmware refused it; try Root access.", status)
            status.isRunning == true ->
                Result(false, "CarLink is switched off, but its process is still running and can keep answering your phone. Restart the unit once (a real reboot, not just ACC off).", status)
            status.isRunning == null ->
                Result(false, "CarLink is switched off, but FYT++ could not check whether its process is still running.", status)
            else -> Result(true, "CarLink is switched off and not running.", status)
        }
    }

    /**
     * Keeps CarLink off if the user chose so and it came back (firmware update, reset by the firmware,
     * persistent start at boot). Called on cold start, boot and ACC ON; does nothing otherwise.
     */
    fun ensureRequestedState(context: Context) {
        if (PreferenceManager.getInstance(context).isCarLinkDisableRequested != true) return
        if (!SUExecutor.isAccessActive.value) return
        val status = readStatus(context)
        if (!status.isPresent) return
        // Already uninstalled but still running: only a restart helps, nothing to repeat here.
        val isFine = status.isRemoved || (status.isPackageDisabled && status.isRunning != true)
        if (isFine) return
        val result = setDisabled(context, true)
        EventLog.add(
            EventCategory.CARLINK,
            if (result.isSuccess) EventLevel.INFO else EventLevel.WARNING,
            if (result.isSuccess) "CarLink was active again; switched off" else "CarLink is active again",
            result.message
        )
    }

    private fun sleep(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }
}
