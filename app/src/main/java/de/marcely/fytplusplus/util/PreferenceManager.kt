package de.marcely.fytplusplus.util

import de.marcely.fytplusplus.ui.audio.AudioDefaults
import de.marcely.fytplusplus.ui.audio.DeEsserMethod
import de.marcely.fytplusplus.ui.audio.LevelerMethod
import de.marcely.fytplusplus.ui.audio.SpeedCurve
import kotlin.math.roundToInt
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

    /**
     * Experimental "DUDU coexistence" method (see [de.marcely.fytplusplus.ui.launcher.DuduCoexist]).
     * Instead of demoting the stock DUDU launcher (which trips its anti-replacement watchdog and
     * leaves its settings all-white / system-info blank), keep DUDU as the registered HOME and run a
     * root daemon that overlays [preferredLauncherComponent] and redirects HOME presses to it.
     * Re-applied on every cold start / wake if opted in. Off by default. The UI shows the daemon's
     * real state, not this flag.
     */
    var isDuduCoexistEnabled: Boolean
        get() = (if (prefs != null) prefs.getBoolean("dudu_coexist_enabled", false) else memoryStore["dudu_coexist_enabled"] as? Boolean) ?: false
        set(value) {
            try {
                prefs?.edit()?.putBoolean("dudu_coexist_enabled", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["dudu_coexist_enabled"] = value
        }

    /**
     * Experimental audio DSP: the car-tuned de-esser (see [de.marcely.fytplusplus.ui.audio.AudioDsp]).
     * A split-band compressor on the ~5–12 kHz sibilance range, attached to the global output mix.
     * Off by default. The UI shows whether the effect actually attached, not this flag.
     */
    var isDeEsserEnabled: Boolean
        get() = (if (prefs != null) prefs.getBoolean("de_esser_enabled", false) else memoryStore["de_esser_enabled"] as? Boolean) ?: false
        set(value) {
            try {
                prefs?.edit()?.putBoolean("de_esser_enabled", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["de_esser_enabled"] = value
        }

    /** De-esser strength 0..100 (sensitivity): higher lowers the threshold and raises the ratio. */
    var deEsserStrength: Int
        get() = (if (prefs != null) prefs.getInt("de_esser_strength", AudioDefaults.DEESS_SIMPLE_STRENGTH) else memoryStore["de_esser_strength"] as? Int) ?: AudioDefaults.DEESS_SIMPLE_STRENGTH
        set(value) {
            val v = value.coerceIn(0, 100)
            try {
                prefs?.edit()?.putInt("de_esser_strength", v)?.apply()
            } catch (_: Exception) {}
            memoryStore["de_esser_strength"] = v
        }

    /**
     * Adaptive leveler: a gentle broadband compressor + makeup gain that evens out loud/quiet
     * passages for the noisy cabin. Off by default. Shares the one [de.marcely.fytplusplus.ui.audio.AudioDsp]
     * effect with the de-esser and loudness compensation.
     */
    var isLevelerEnabled: Boolean
        get() = (if (prefs != null) prefs.getBoolean("leveler_enabled", false) else memoryStore["leveler_enabled"] as? Boolean) ?: false
        set(value) {
            try {
                prefs?.edit()?.putBoolean("leveler_enabled", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["leveler_enabled"] = value
        }

    var levelerMethod: LevelerMethod
        get() {
            val name = (if (prefs != null) prefs.getString("leveler_method", null) else memoryStore["leveler_method"] as? String)
            return LevelerMethod.entries.firstOrNull { it.name == name } ?: LevelerMethod.SIMPLE
        }
        set(value) {
            try {
                prefs?.edit()?.putString("leveler_method", value.name)?.apply()
            } catch (_: Exception) {}
            memoryStore["leveler_method"] = value.name
        }

    /** The adaptive de-esser's strength; separate, as it starts lower than the simple one's. */
    var deEsserAdaptiveStrength: Int
        get() = readInt("de_esser_adaptive_strength", AudioDefaults.DEESS_ADAPTIVE_STRENGTH)
        set(value) = writeInt("de_esser_adaptive_strength", value.coerceIn(0, 100))

    // The controls of the look-ahead leveler.
    var levelerEvening: Int
        get() = readInt("leveler_evening", AudioDefaults.LEVELER_EVENING)
        set(value) = writeInt("leveler_evening", value.coerceIn(0, 100))

    /** The loudness aimed at, as dB below full scale. */
    var levelerTargetDb: Int
        get() = readInt("leveler_target_db", AudioDefaults.LEVELER_TARGET_DB)
        set(value) = writeInt("leveler_target_db", value.coerceIn(8, 24))

    var levelerMaxBoostDb: Int
        get() = readInt("leveler_max_boost_db", AudioDefaults.LEVELER_MAX_BOOST_DB)
        set(value) = writeInt("leveler_max_boost_db", value.coerceIn(0, 15))

    var levelerReactionSec: Int
        get() = readInt("leveler_reaction_sec", AudioDefaults.LEVELER_REACTION_SEC)
        set(value) = writeInt("leveler_reaction_sec", value.coerceIn(1, 10))

    private fun readInt(key: String, default: Int): Int =
        (if (prefs != null) prefs.getInt(key, default) else memoryStore[key] as? Int) ?: default

    private fun writeInt(key: String, value: Int) {
        try {
            prefs?.edit()?.putInt(key, value)?.apply()
        } catch (_: Exception) {}
        memoryStore[key] = value
    }

    /** Leveler strength 0..100: higher lowers the threshold, raises the ratio and adds more makeup. */
    var levelerStrength: Int
        get() = (if (prefs != null) prefs.getInt("leveler_strength", AudioDefaults.LEVELER_AMOUNT.strength) else memoryStore["leveler_strength"] as? Int) ?: AudioDefaults.LEVELER_AMOUNT.strength
        set(value) {
            val v = value.coerceIn(0, 100)
            try {
                prefs?.edit()?.putInt("leveler_strength", v)?.apply()
            } catch (_: Exception) {}
            memoryStore["leveler_strength"] = v
        }

    /**
     * Loudness compensation: a volume-linked bass + treble shelf boost that keeps music full at low
     * volume (and fades to flat as you turn up). Off by default. Shares the one AudioDsp effect.
     */
    var isLoudnessEnabled: Boolean
        get() = (if (prefs != null) prefs.getBoolean("loudness_enabled", false) else memoryStore["loudness_enabled"] as? Boolean) ?: false
        set(value) {
            try {
                prefs?.edit()?.putBoolean("loudness_enabled", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["loudness_enabled"] = value
        }

    /** Loudness strength 0..100: scales the maximum bass/treble boost applied at low volume. */
    var loudnessStrength: Int
        get() = (if (prefs != null) prefs.getInt("loudness_strength", 50) else memoryStore["loudness_strength"] as? Int) ?: 50
        set(value) {
            val v = value.coerceIn(0, 100)
            try {
                prefs?.edit()?.putInt("loudness_strength", v)?.apply()
            } catch (_: Exception) {}
            memoryStore["loudness_strength"] = v
        }

    /** The volume (percent of maximum) from which on loudness compensation boosts nothing. */
    var loudnessNormalVolume: Int
        get() = (if (prefs != null) prefs.getInt("loudness_normal_volume", 50) else memoryStore["loudness_normal_volume"] as? Int) ?: 50
        set(value) {
            val v = value.coerceIn(10, 100)
            try {
                prefs?.edit()?.putInt("loudness_normal_volume", v)?.apply()
            } catch (_: Exception) {}
            memoryStore["loudness_normal_volume"] = v
        }

    var isSpeedVolumeEnabled: Boolean
        get() = (if (prefs != null) prefs.getBoolean("speed_volume_enabled", false) else memoryStore["speed_volume_enabled"] as? Boolean) ?: false
        set(value) {
            try {
                prefs?.edit()?.putBoolean("speed_volume_enabled", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["speed_volume_enabled"] = value
        }

    var speedCurve: SpeedCurve
        get() = SpeedCurve(
            speedStartKmh, speedEndKmh, speedMaxSteps, speedBendPercent / 100f
        ).normalized()
        set(value) {
            val curve = value.normalized()
            speedStartKmh = curve.startKmh
            speedEndKmh = curve.endKmh
            speedMaxSteps = curve.maxSteps
            speedBendPercent = (curve.bend * 100).roundToInt()
        }

    private var speedStartKmh: Int
        get() = (if (prefs != null) prefs.getInt("speed_start_kmh", 40) else memoryStore["speed_start_kmh"] as? Int) ?: 40
        set(value) {
            try {
                prefs?.edit()?.putInt("speed_start_kmh", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["speed_start_kmh"] = value
        }

    private var speedEndKmh: Int
        get() = (if (prefs != null) prefs.getInt("speed_end_kmh", 130) else memoryStore["speed_end_kmh"] as? Int) ?: 130
        set(value) {
            try {
                prefs?.edit()?.putInt("speed_end_kmh", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["speed_end_kmh"] = value
        }

    private var speedMaxSteps: Int
        get() = (if (prefs != null) prefs.getInt("speed_max_steps", 6) else memoryStore["speed_max_steps"] as? Int) ?: 6
        set(value) {
            try {
                prefs?.edit()?.putInt("speed_max_steps", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["speed_max_steps"] = value
        }

    private var speedBendPercent: Int
        get() = (if (prefs != null) prefs.getInt("speed_bend_percent", 0) else memoryStore["speed_bend_percent"] as? Int) ?: 0
        set(value) {
            try {
                prefs?.edit()?.putInt("speed_bend_percent", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["speed_bend_percent"] = value
        }

    /** Volume steps added for the speed that have not been taken out again. */
    var speedVolumeAdded: Int
        get() = (if (prefs != null) prefs.getInt("speed_volume_added", 0) else memoryStore["speed_volume_added"] as? Int) ?: 0
        set(value) {
            try {
                prefs?.edit()?.putInt("speed_volume_added", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["speed_volume_added"] = value
        }

    /** The boot [speedVolumeAdded] belongs to. */
    var speedVolumeBoot: Int
        get() = (if (prefs != null) prefs.getInt("speed_volume_boot", 0) else memoryStore["speed_volume_boot"] as? Int) ?: 0
        set(value) {
            try {
                prefs?.edit()?.putInt("speed_volume_boot", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["speed_volume_boot"] = value
        }

    /** The firmware's own compensation level before it was switched off, 0 if it was not. */
    var speedVolumeStockLevel: Int
        get() = (if (prefs != null) prefs.getInt("speed_volume_stock_level", 0) else memoryStore["speed_volume_stock_level"] as? Int) ?: 0
        set(value) {
            try {
                prefs?.edit()?.putInt("speed_volume_stock_level", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["speed_volume_stock_level"] = value
        }

    /** True if any of the shared-engine audio processors (de-esser / leveler / loudness) is on. */
    val isAnyAudioDspEnabled: Boolean
        get() = isDeEsserEnabled || isLevelerEnabled || isLoudnessEnabled

    var deEsserMethod: DeEsserMethod
        get() {
            val name = (if (prefs != null) prefs.getString("de_esser_method", null) else memoryStore["de_esser_method"] as? String)
            return DeEsserMethod.entries.firstOrNull { it.name == name } ?: DeEsserMethod.SIMPLE
        }
        set(value) {
            try {
                prefs?.edit()?.putString("de_esser_method", value.name)?.apply()
            } catch (_: Exception) {}
            memoryStore["de_esser_method"] = value.name
        }

    /** DeBess's controls in percent, see [DeEsserMethod.DEBESS]. A lower depth cuts more. */
    var deBessIntensity: Int
        get() = getPercent("de_bess_intensity", AudioDefaults.DEBESS_INTENSITY)
        set(value) = putPercent("de_bess_intensity", value.coerceIn(0, 100))

    var deBessSharpness: Int
        get() = getPercent("de_bess_sharpness", AudioDefaults.DEBESS_SHARPNESS)
        set(value) = putPercent("de_bess_sharpness", value.coerceIn(5, 100))

    var deBessDepth: Int
        get() = getPercent("de_bess_depth", AudioDefaults.DEBESS_DEPTH)
        set(value) = putPercent("de_bess_depth", value.coerceIn(0, 100))

    var deBessFilter: Int
        get() = getPercent("de_bess_filter", AudioDefaults.DEBESS_FILTER)
        set(value) = putPercent("de_bess_filter", value.coerceIn(1, 100))

    private fun getPercent(key: String, default: Int): Int =
        (if (prefs != null) prefs.getInt(key, default) else memoryStore[key] as? Int) ?: default

    private fun putPercent(key: String, value: Int) {
        try {
            prefs?.edit()?.putInt(key, value)?.apply()
        } catch (_: Exception) {}
        memoryStore[key] = value
    }

    /** The most [DeEsserMethod.ADAPTIVE] takes away, in dB. */
    var deEsserMaxCutDb: Int
        get() = (if (prefs != null) prefs.getInt("de_esser_max_cut_db", AudioDefaults.DEESS_MAX_CUT_DB) else memoryStore["de_esser_max_cut_db"] as? Int) ?: AudioDefaults.DEESS_MAX_CUT_DB
        set(value) {
            val v = value.coerceIn(3, 30)
            try {
                prefs?.edit()?.putInt("de_esser_max_cut_db", v)?.apply()
            } catch (_: Exception) {}
            memoryStore["de_esser_max_cut_db"] = v
        }

    /** De-esser sibilance band low edge (Hz). Below this is left untouched. Default 5000. */
    var deEsserLowHz: Int
        get() = (if (prefs != null) prefs.getInt("de_esser_low_hz", AudioDefaults.DEESS_LOW_HZ) else memoryStore["de_esser_low_hz"] as? Int) ?: AudioDefaults.DEESS_LOW_HZ
        set(value) {
            val v = value.coerceIn(2000, 13000)
            try {
                prefs?.edit()?.putInt("de_esser_low_hz", v)?.apply()
            } catch (_: Exception) {}
            memoryStore["de_esser_low_hz"] = v
        }

    /** De-esser sibilance band high edge (Hz). Above this (cymbal "air") is left untouched. Default 12000. */
    var deEsserHighHz: Int
        get() = (if (prefs != null) prefs.getInt("de_esser_high_hz", AudioDefaults.DEESS_HIGH_HZ) else memoryStore["de_esser_high_hz"] as? Int) ?: AudioDefaults.DEESS_HIGH_HZ
        set(value) {
            val v = value.coerceIn(3000, 14000)
            try {
                prefs?.edit()?.putInt("de_esser_high_hz", v)?.apply()
            } catch (_: Exception) {}
            memoryStore["de_esser_high_hz"] = v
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

    /** How FYT++ gets through the firmware's force-stop at sleep. */
    var sleepProtection: SleepProtection
        get() = SleepProtection.entries.firstOrNull { it.name == readString("sleep_protection") }
            ?: SleepProtection.KEYBOARD
        set(value) {
            try {
                prefs?.edit()?.putString("sleep_protection", value.name)?.apply()
            } catch (_: Exception) {}
            memoryStore["sleep_protection"] = value.name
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

    /**
     * The user's opt-in for the experimental Android Auto rejection responder
     * (see [de.marcely.fytplusplus.ui.features.androidauto.AndroidAutoReject]). Re-applied on every cold start so
     * the root daemon comes back after a reboot. The UI shows the daemon's real state, not this flag.
     */
    var isAndroidAutoRejectEnabled: Boolean
        get() = (if (prefs != null) prefs.getBoolean("android_auto_reject_enabled", false) else memoryStore["android_auto_reject_enabled"] as? Boolean) ?: false
        set(value) {
            try {
                prefs?.edit()?.putBoolean("android_auto_reject_enabled", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["android_auto_reject_enabled"] = value
        }

    /**
     * Capture (diagnostic) mode for the responder: freeze CarLink and only LOG the phone's AA
     * handshake, without answering. Lets a real session be recorded to tune the rejection.
     */
    var isAndroidAutoRejectCaptureMode: Boolean
        get() = (if (prefs != null) prefs.getBoolean("android_auto_reject_capture_mode", false) else memoryStore["android_auto_reject_capture_mode"] as? Boolean) ?: false
        set(value) {
            try {
                prefs?.edit()?.putBoolean("android_auto_reject_capture_mode", value)?.apply()
            } catch (_: Exception) {}
            memoryStore["android_auto_reject_capture_mode"] = value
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

    /** Outcome of the last Wi-Fi fast-connect attempt, shown in the Features screen. */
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

    /** Outcome of the last Extra Dim re-apply, shown in the Features screen. */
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
