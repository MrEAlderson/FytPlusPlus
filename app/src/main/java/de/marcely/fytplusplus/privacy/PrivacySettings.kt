package de.marcely.fytplusplus.privacy

import android.content.Context
import androidx.annotation.StringRes
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.util.str

/** How the GNSS assistance daemon (vendor.unicore_service) gets its data. */
enum class AgnssMode(@param:StringRes private val titleRes: Int) {
    /** The firmware's provider, untouched. */
    STOCK(R.string.common_stock),

    /** The daemon is stopped: no downloads at all. */
    OFF(R.string.common_off),

    /** The daemon is answered by FYT++ with data from a public station. */
    OWN(R.string.common_own_provider);

    val title: String get() = str(titleRes)
}

/** Which server Android asks to see whether a network has internet. */
enum class ProbeMode(@param:StringRes private val titleRes: Int) {
    /** The firmware's choice, a Huawei server, next to Google's. */
    STOCK(R.string.privacy_stock_huawei_plus_google),

    /** Google's server only, as on most Android devices. */
    GOOGLE(R.string.common_google_only);

    val title: String get() = str(titleRes)
}

/** Who can reach the DUDU File Manager's file sharing web server (no password, port 4571). */
enum class FileServerMode(@param:StringRes private val titleRes: Int) {
    /** Anyone on the same network, as the firmware ships it. */
    STOCK(R.string.common_stock),

    /** Only apps on the unit itself. */
    BLOCK(R.string.common_block);

    val title: String get() = str(titleRes)
}

/** The Privacy feature's choices; its own file so it doesn't touch the other settings. */
class PrivacySettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("privacy", Context.MODE_PRIVATE)

    var agnssMode: AgnssMode
        get() = AgnssMode.entries.firstOrNull { it.name == prefs.getString(KEY_AGNSS_MODE, null) } ?: AgnssMode.STOCK
        set(value) = prefs.edit().putString(KEY_AGNSS_MODE, value.name).apply()

    /** ISO 3166 alpha-3 code of the chosen country, [StationCatalog.WORLDWIDE], or null for automatic. */
    var agnssCountry: String?
        get() = prefs.getString(KEY_AGNSS_COUNTRY, null)
        set(value) = prefs.edit().putString(KEY_AGNSS_COUNTRY, value).apply()

    var probeMode: ProbeMode
        get() = ProbeMode.entries.firstOrNull { it.name == prefs.getString(KEY_PROBE_MODE, null) } ?: ProbeMode.STOCK
        set(value) = prefs.edit().putString(KEY_PROBE_MODE, value.name).apply()

    var fileServerMode: FileServerMode
        get() = FileServerMode.entries.firstOrNull { it.name == prefs.getString(KEY_FILE_SERVER, null) } ?: FileServerMode.STOCK
        set(value) = prefs.edit().putString(KEY_FILE_SERVER, value.name).apply()

    /** The port the redirect pointed at last; reused so the boot script's rule matches. */
    var lastPort: Int
        get() = prefs.getInt(KEY_PORT, 0)
        set(value) = prefs.edit().putInt(KEY_PORT, value).apply()

    /** The connectivity check property before FYT++ changed it ("" = unset), null if never changed. */
    var probeOriginal: String?
        get() = prefs.getString(KEY_PROBE_ORIGINAL, null)
        set(value) = prefs.edit().putString(KEY_PROBE_ORIGINAL, value).apply()

    val isAllStock: Boolean
        get() = agnssMode == AgnssMode.STOCK && probeMode == ProbeMode.STOCK && fileServerMode == FileServerMode.STOCK

    private companion object {
        const val KEY_AGNSS_MODE = "agnss_mode"
        const val KEY_AGNSS_COUNTRY = "agnss_country"
        const val KEY_PROBE_MODE = "probe_mode"
        const val KEY_PORT = "agnss_port"
        const val KEY_PROBE_ORIGINAL = "probe_original"
        const val KEY_FILE_SERVER = "file_server_mode"
    }
}
