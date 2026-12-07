package de.marcely.fytplusplus.util

import android.content.Context
import android.content.SharedPreferences
import de.marcely.fytplusplus.shell.AccessMode

/**
 * Manages persistent storage of application configurations including active access mode,
 * ADB connection endpoint (host and port), preferred launcher preferences, and auto-start configurations.
 */
class PreferenceManager(context: Context?) {
    // Written concurrently from receivers, ViewModels and SUExecutor (IO threads). A plain HashMap
    // can corrupt under concurrent puts; synchronizedMap keeps null-value support (ConcurrentHashMap doesn't).
    private val memoryStore: MutableMap<String, Any?> = java.util.Collections.synchronizedMap(HashMap())

    private val prefs: SharedPreferences? = try {
        val appContext = try { context?.applicationContext } catch (_: Exception) { context }
        appContext?.getSharedPreferences("fyt_plus_plus_prefs", Context.MODE_PRIVATE)
    } catch (_: Exception) {
        null
    }

    var activeAccessMode: AccessMode?
        get() {
            val name = if (prefs != null) prefs.getString("active_access_mode", null) else memoryStore["active_access_mode"] as? String
            return name?.let { try { AccessMode.valueOf(it) } catch (_: Exception) { null } }
        }
        set(value) {
            try {
                prefs?.edit()?.putString("active_access_mode", value?.name)?.apply()
            } catch (_: Exception) {}
            memoryStore["active_access_mode"] = value?.name
        }

    var adbHost: String
        get() = (if (prefs != null) prefs.getString("adb_host", "127.0.0.1") else memoryStore["adb_host"] as? String) ?: "127.0.0.1"
        set(value) {
            try {
                prefs?.edit()?.putString("adb_host", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["adb_host"] = value
        }

    var adbPort: Int
        get() = (if (prefs != null) prefs.getInt("adb_port", 5555) else memoryStore["adb_port"] as? Int) ?: 5555
        set(value) {
            try {
                prefs?.edit()?.putInt("adb_port", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["adb_port"] = value
        }

    var preferredLauncherComponent: String?
        get() = if (prefs != null) prefs.getString("preferred_launcher_component", null) else memoryStore["preferred_launcher_component"] as? String
        set(value) {
            try {
                prefs?.edit()?.putString("preferred_launcher_component", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["preferred_launcher_component"] = value
        }

    var autoStartItemsJson: String
        get() = (if (prefs != null) prefs.getString("auto_start_items_json", "[]") else memoryStore["auto_start_items_json"] as? String) ?: "[]"
        set(value) {
            try {
                prefs?.edit()?.putString("auto_start_items_json", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["auto_start_items_json"] = value
        }

    /** Experimental: start auto-start apps on an invisible virtual display first. Off by default. */
    var isAutoStartHiddenDisplayEnabled: Boolean
        get() = (if (prefs != null) prefs.getBoolean("auto_start_hidden_display_enabled", false) else memoryStore["auto_start_hidden_display_enabled"] as? Boolean) ?: false
        set(value) {
            try {
                prefs?.edit()?.putBoolean("auto_start_hidden_display_enabled", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["auto_start_hidden_display_enabled"] = value
        }

    /** Processes of auto-start apps known to have been started properly (see AppHealth). */
    var autoStartHealthJson: String
        get() = (if (prefs != null) prefs.getString("auto_start_health_json", "{}") else memoryStore["auto_start_health_json"] as? String) ?: "{}"
        set(value) {
            try {
                prefs?.edit()?.putString("auto_start_health_json", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["auto_start_health_json"] = value
        }

    /** The car was seen off since the last handled wake-up (see MissedAccOnDetector). */
    var isCarOffSeen: Boolean
        get() = (if (prefs != null) prefs.getBoolean("car_off_seen", false) else memoryStore["car_off_seen"] as? Boolean) ?: false
        set(value) {
            try {
                prefs?.edit()?.putBoolean("car_off_seen", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["car_off_seen"] = value
        }

    /** elapsedRealtime of the last wake-up or periodic check with the car on; 0 = none. */
    var lastCarOnCheckElapsed: Long
        get() = (if (prefs != null) prefs.getLong("last_car_on_check_elapsed", 0L) else memoryStore["last_car_on_check_elapsed"] as? Long) ?: 0L
        set(value) {
            try {
                prefs?.edit()?.putLong("last_car_on_check_elapsed", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["last_car_on_check_elapsed"] = value
        }

    var isAutoStartPeriodicEnabled: Boolean
        get() = (if (prefs != null) prefs.getBoolean("auto_start_periodic_enabled", false) else memoryStore["auto_start_periodic_enabled"] as? Boolean) ?: false
        set(value) {
            try {
                prefs?.edit()?.putBoolean("auto_start_periodic_enabled", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["auto_start_periodic_enabled"] = value
        }

    var autoStartPeriodicIntervalSeconds: Int
        get() = (if (prefs != null) prefs.getInt("auto_start_periodic_interval_seconds", 30) else memoryStore["auto_start_periodic_interval_seconds"] as? Int) ?: 30
        set(value) {
            try {
                prefs?.edit()?.putInt("auto_start_periodic_interval_seconds", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["auto_start_periodic_interval_seconds"] = value
        }

    var appThemeMode: de.marcely.fytplusplus.ui.theme.AppThemeMode
        get() {
            val name = if (prefs != null) prefs.getString("app_theme_mode", de.marcely.fytplusplus.ui.theme.AppThemeMode.SYSTEM.name) else memoryStore["app_theme_mode"] as? String
            return name?.let { try { de.marcely.fytplusplus.ui.theme.AppThemeMode.valueOf(it) } catch (_: Exception) { de.marcely.fytplusplus.ui.theme.AppThemeMode.SYSTEM } } ?: de.marcely.fytplusplus.ui.theme.AppThemeMode.SYSTEM
        }
        set(value) {
            try {
                prefs?.edit()?.putString("app_theme_mode", value.name)?.apply()
            } catch (_: Exception) {}
            memoryStore["app_theme_mode"] = value.name
        }

    var isWifiWithBluetoothEnabled: Boolean
        get() = (if (prefs != null) prefs.getBoolean("wifi_with_bluetooth_enabled", false) else memoryStore["wifi_with_bluetooth_enabled"] as? Boolean) ?: false
        set(value) {
            try {
                prefs?.edit()?.putBoolean("wifi_with_bluetooth_enabled", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["wifi_with_bluetooth_enabled"] = value
        }

    /**
     * The user's opt-in for the sleep-cleanup exemption (what they asked for). The UI never shows
     * this as the switch state; it shows the actual property, see [SleepCleanupExemption.readStatus].
     * Used to re-apply the exemption if the firmware drops it.
     */
    var isKeepAliveDuringSleepRequested: Boolean
        get() = (if (prefs != null) prefs.getBoolean("keep_alive_during_sleep_requested", false) else memoryStore["keep_alive_during_sleep_requested"] as? Boolean) ?: false
        set(value) {
            try {
                // commit(): written synchronously so a power cut right after toggling cannot lose it.
                prefs?.edit()?.putBoolean("keep_alive_during_sleep_requested", value)?.commit()
            } catch (_: Exception) {}
            memoryStore["keep_alive_during_sleep_requested"] = value
        }

    /** Hotspots for "Wi-Fi with Bluetooth", in the order they were added; trimmed, no blanks or duplicates. */
    var wifiWithBluetoothSsids: List<String>
        get() {
            // Stored one per line. Until the list is first saved, take over the single SSID of older versions.
            val stored = readString("wifi_with_bluetooth_ssids") ?: readString("wifi_with_bluetooth_ssid")
            return normalizeSsids(stored.orEmpty().split('\n'))
        }
        set(value) {
            val joined = normalizeSsids(value).joinToString("\n")
            try {
                prefs?.edit()?.putString("wifi_with_bluetooth_ssids", joined)?.apply()
            } catch (_: Exception) {}
            memoryStore["wifi_with_bluetooth_ssids"] = joined
        }

    /** Ask GitHub for a newer release when the user opens the app. */
    var isUpdateCheckOnOpenEnabled: Boolean
        get() = (if (prefs != null) prefs.getBoolean("update_check_on_open_enabled", true) else memoryStore["update_check_on_open_enabled"] as? Boolean) ?: true
        set(value) {
            try {
                prefs?.edit()?.putBoolean("update_check_on_open_enabled", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["update_check_on_open_enabled"] = value
        }

    /** Wall-clock time (ms) an update was installed from the open app, which then reopens; 0 = none. */
    var updateRelaunchRequestedAt: Long
        get() = (if (prefs != null) prefs.getLong("update_relaunch_requested_at", 0L) else memoryStore["update_relaunch_requested_at"] as? Long) ?: 0L
        set(value) {
            try {
                // commit(): the process is killed by the installation that follows.
                prefs?.edit()?.putLong("update_relaunch_requested_at", value)?.commit()
            } catch (_: Exception) {}
            memoryStore["update_relaunch_requested_at"] = value
        }

    /** The assistant button fix (see AssistantButton). */
    var isAssistantButtonFixEnabled: Boolean
        get() = (if (prefs != null) prefs.getBoolean("assistant_button_fix_enabled", false) else memoryStore["assistant_button_fix_enabled"] as? Boolean) ?: false
        set(value) {
            try {
                prefs?.edit()?.putBoolean("assistant_button_fix_enabled", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["assistant_button_fix_enabled"] = value
        }

    /** Package of the app the assistant button opens; null = not chosen yet. */
    var assistantPackage: String?
        get() = readString("assistant_package")
        set(value) {
            try {
                prefs?.edit()?.putString("assistant_package", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["assistant_package"] = value
        }

    /** Part of the assistant button fix: no flash around the screen, by not letting the assistant read it. */
    var isAssistantScreenFlashHidden: Boolean
        get() = (if (prefs != null) prefs.getBoolean("assistant_screen_flash_hidden", true) else memoryStore["assistant_screen_flash_hidden"] as? Boolean) ?: true
        set(value) {
            try {
                prefs?.edit()?.putBoolean("assistant_screen_flash_hidden", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["assistant_screen_flash_hidden"] = value
        }

    /** FYT++ switched the assistant's screen reading off, so it has to switch it back on again. */
    var isScreenReadingSwitchedOff: Boolean
        get() = (if (prefs != null) prefs.getBoolean("screen_reading_switched_off", false) else memoryStore["screen_reading_switched_off"] as? Boolean) ?: false
        set(value) {
            try {
                prefs?.edit()?.putBoolean("screen_reading_switched_off", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["screen_reading_switched_off"] = value
        }

    private fun readString(key: String): String? =
        if (prefs != null) prefs.getString(key, null) else memoryStore[key] as? String

    private fun normalizeSsids(ssids: List<String>): List<String> =
        ssids.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /** Outcome of the last Wi-Fi fast-connect attempt, shown in the Misc tab. */
    var wifiFastConnectLastStatus: String?
        get() = if (prefs != null) prefs.getString("wifi_fast_connect_last_status", null) else memoryStore["wifi_fast_connect_last_status"] as? String
        set(value) {
            try {
                prefs?.edit()?.putString("wifi_fast_connect_last_status", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["wifi_fast_connect_last_status"] = value
        }

    /** Wall-clock time (ms) of [wifiFastConnectLastStatus]; 0 = never. */
    var wifiFastConnectLastAt: Long
        get() = (if (prefs != null) prefs.getLong("wifi_fast_connect_last_at", 0L) else memoryStore["wifi_fast_connect_last_at"] as? Long) ?: 0L
        set(value) {
            try {
                prefs?.edit()?.putLong("wifi_fast_connect_last_at", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["wifi_fast_connect_last_at"] = value
        }

    /** Re-apply Extra Dim to the display after ACC ON / boot (see ExtraDimResync). */
    var isExtraDimResyncEnabled: Boolean
        get() = (if (prefs != null) prefs.getBoolean("extra_dim_resync_enabled", false) else memoryStore["extra_dim_resync_enabled"] as? Boolean) ?: false
        set(value) {
            try {
                prefs?.edit()?.putBoolean("extra_dim_resync_enabled", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["extra_dim_resync_enabled"] = value
        }

    /** Extra Dim state recorded at ACC OFF (ExtraDimResync.SLEEP_STATE_*); -1 = none since the last re-apply. */
    var extraDimStateAtSleep: Int
        get() = (if (prefs != null) prefs.getInt("extra_dim_state_at_sleep", -1) else memoryStore["extra_dim_state_at_sleep"] as? Int) ?: -1
        set(value) {
            try {
                // commit(): written right before the unit suspends, and the process may be killed in sleep.
                prefs?.edit()?.putInt("extra_dim_state_at_sleep", value)?.commit()
            } catch (_: Exception) {}
            memoryStore["extra_dim_state_at_sleep"] = value
        }

    /** Outcome of the last Extra Dim re-apply, shown in the Misc tab. */
    var extraDimResyncLastStatus: String?
        get() = if (prefs != null) prefs.getString("extra_dim_resync_last_status", null) else memoryStore["extra_dim_resync_last_status"] as? String
        set(value) {
            try {
                prefs?.edit()?.putString("extra_dim_resync_last_status", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["extra_dim_resync_last_status"] = value
        }

    /** Wall-clock time (ms) of [extraDimResyncLastStatus]; 0 = never. */
    var extraDimResyncLastAt: Long
        get() = (if (prefs != null) prefs.getLong("extra_dim_resync_last_at", 0L) else memoryStore["extra_dim_resync_last_at"] as? Long) ?: 0L
        set(value) {
            try {
                prefs?.edit()?.putLong("extra_dim_resync_last_at", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["extra_dim_resync_last_at"] = value
        }

    companion object {
        @Volatile
        private var instance: PreferenceManager? = null

        /** Tests only: drops the process-wide instance so each test starts with fresh preferences. */
        @androidx.annotation.VisibleForTesting
        fun resetForTesting() {
            instance = null
        }

        fun getInstance(context: Context?): PreferenceManager {
            if (context == null) {
                return instance ?: PreferenceManager(null)
            }
            return instance ?: synchronized(this) {
                val appContext = try { context.applicationContext } catch (_: Exception) { context }
                instance ?: PreferenceManager(appContext).also { instance = it }
            }
        }
    }
}
