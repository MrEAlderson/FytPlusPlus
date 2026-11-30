package de.marcely.fytplusplus.util

import android.content.Context
import android.util.Log
import de.marcely.fytplusplus.SystemProperties
import de.marcely.fytplusplus.events.EventCategory
import de.marcely.fytplusplus.events.EventLevel
import de.marcely.fytplusplus.events.EventLog
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.shell.shellQuote
import org.json.JSONArray

/**
 * FYT/DUDU firmwares clean up apps when the unit goes to sleep (`persist.lsec.cleanup_when_sleep=true`).
 * `persist.lsec.appid_ignore` holds a JSON array of package names exempt from that cleanup
 * (stock value on a DUDU7: `["com.dudu.autoui"]`).
 *
 * A force-stopped app gets no broadcasts (ACC ON, BOOT_COMPLETED, BT) and loses its alarms until it
 * is opened by hand, so being on this list keeps FYT++'s automatic features working across sleep.
 *
 * The displayed state is always read back from the property itself, never from the app's own
 * settings. Writing needs root: `persist.*` props cannot be set by the shell uid.
 */
object SleepCleanupExemption {
    private const val TAG = "SleepCleanupExemption"

    const val PROP_EXEMPT_LIST = "persist.lsec.appid_ignore"
    const val PROP_CLEANUP_ENABLED = "persist.lsec.cleanup_when_sleep"

    /** Android limits the value of a non-`ro.` property to PROP_VALUE_MAX - 1 = 91 bytes. */
    const val MAX_PROP_VALUE_LENGTH = 91

    private val PACKAGE_NAME = Regex("^[A-Za-z0-9_.]+$")

    data class Status(
        /** The firmware has the sleep-cleanup mechanism (either property is set). Null = unknown. */
        val isAvailable: Boolean?,
        /** Value of persist.lsec.cleanup_when_sleep. Null = unknown / unset. */
        val isCleanupEnabled: Boolean?,
        /** Whether the package is in the exemption list. Null = could not be read or parsed. */
        val isExempt: Boolean?,
        val rawList: String?
    )

    sealed class ChangeResult {
        abstract val status: Status

        data class Success(override val status: Status) : ChangeResult()
        data class Failure(val message: String, override val status: Status) : ChangeResult()
    }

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

    /** Serializes in the firmware's own compact format, e.g. `["com.dudu.autoui","de.marcely.fytplusplus"]`. */
    fun serializeList(packages: List<String>): String =
        packages.joinToString(separator = ",", prefix = "[", postfix = "]") { "\"$it\"" }

    /** Adds or removes [packageName] while keeping every other entry and its order. */
    fun withPackage(list: List<String>, packageName: String, exempt: Boolean): List<String> =
        if (exempt) {
            if (packageName in list) list else list + packageName
        } else {
            list.filter { it != packageName }
        }

    // ------------------------------------------------------------------ device access

    /**
     * Reads a property. Returns null when the value is unknown: apps may be denied reading vendor
     * properties (SELinux), in which case an empty result cannot be told apart from "unset" unless
     * the shell (with an active access mode) confirms it.
     */
    private fun readProperty(name: String): String? {
        val direct = SystemProperties.get(name)
        if (!direct.isNullOrEmpty()) return direct
        if (!SUExecutor.isAccessActive.value) return null
        val result = SUExecutor.execute("getprop $name")
        return if (result.isSuccess) result.stdout.trim() else null
    }

    fun readStatus(packageName: String): Status {
        val cleanupRaw = readProperty(PROP_CLEANUP_ENABLED)
        val listRaw = readProperty(PROP_EXEMPT_LIST)

        val isAvailable = when {
            !cleanupRaw.isNullOrEmpty() || !listRaw.isNullOrEmpty() -> true
            cleanupRaw == null || listRaw == null -> null
            else -> false
        }
        val isCleanupEnabled = cleanupRaw?.takeIf { it.isNotEmpty() }?.let { it == "true" || it == "1" }
        val isExempt = listRaw?.let { parseList(it) }?.contains(packageName)
        return Status(isAvailable, isCleanupEnabled, isExempt, listRaw)
    }

    /**
     * Adds/removes [packageName] in the exemption list and verifies the result by reading it back.
     * Blocking (shell I/O); call from a background thread.
     */
    fun setExempt(packageName: String, exempt: Boolean): ChangeResult {
        if (SUExecutor.activeMode.value == null) {
            return ChangeResult.Failure("Select an access mode (Root) first.", readStatus(packageName))
        }

        // Read fresh from the shell so entries added by the firmware in the meantime are kept.
        val read = SUExecutor.execute("getprop $PROP_EXEMPT_LIST")
        if (!read.isSuccess) {
            return ChangeResult.Failure(
                "Could not read $PROP_EXEMPT_LIST: ${read.stderr.ifEmpty { "exit code ${read.exitCode}" }}",
                readStatus(packageName)
            )
        }
        val current = parseList(read.stdout)
        if (current == null || current.any { !PACKAGE_NAME.matches(it) }) {
            return ChangeResult.Failure(
                "$PROP_EXEMPT_LIST has an unexpected format (${read.stdout.trim()}); not modified.",
                readStatus(packageName)
            )
        }

        val updated = withPackage(current, packageName, exempt)
        if (updated != current) {
            val value = serializeList(updated)
            if (value.length > MAX_PROP_VALUE_LENGTH) {
                return ChangeResult.Failure(
                    "The exemption list would exceed Android's $MAX_PROP_VALUE_LENGTH-character property limit; not modified.",
                    readStatus(packageName)
                )
            }
            val write = SUExecutor.execute("setprop $PROP_EXEMPT_LIST ${shellQuote(value)}", asRootUser = true)
            if (!write.isSuccess) {
                Log.w(TAG, "setprop failed: exit=${write.exitCode} ${write.stderr}")
            }
        }

        val status = readStatus(packageName)
        return if (status.isExempt == exempt) {
            ChangeResult.Success(status)
        } else {
            ChangeResult.Failure(
                "The firmware did not accept the change. Writing $PROP_EXEMPT_LIST requires root (Magisk).",
                status
            )
        }
    }

    /**
     * Re-applies the user's opt-in if the entry went missing (firmware update, DUDU settings
     * rewriting the list, ...). Called on cold start, BOOT_COMPLETED and ACC ON. Does nothing
     * unless the user opted in, and never removes an entry on its own.
     */
    fun ensureRequestedState(context: Context) {
        val prefs = PreferenceManager.getInstance(context)
        if (!prefs.isKeepAliveDuringSleepRequested) return
        if (!SUExecutor.isAccessActive.value) return
        val status = readStatus(context.packageName)
        if (status.isAvailable == false || status.isExempt != false) return
        when (val result = setExempt(context.packageName, true)) {
            is ChangeResult.Success -> {
                Log.i(TAG, "Re-applied sleep cleanup exemption.")
                EventLog.add(
                    EventCategory.SYSTEM, EventLevel.INFO, "Sleep protection restored",
                    "FYT++ was missing from the firmware's sleep cleanup exemptions and was added again."
                )
            }
            is ChangeResult.Failure -> Log.w(TAG, "Could not re-apply sleep cleanup exemption: ${result.message}")
        }
    }
}
