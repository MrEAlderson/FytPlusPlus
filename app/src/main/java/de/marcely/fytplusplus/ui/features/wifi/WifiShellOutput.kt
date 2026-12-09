package de.marcely.fytplusplus.ui.features.wifi

/**
 * Parsers for `cmd wifi` output (Android 13 / packages/modules/Wifi). Kept free of Android
 * dependencies so they can be unit tested with captured output.
 */
internal object WifiShellOutput {

    data class SavedNetwork(val networkId: Int, val ssid: String, val security: String)

    /** `12  MyHotspot   wpa2-psk` — id, SSID (padded to 32, may contain spaces), security type. */
    private val SAVED_NETWORK_ROW = Regex("""^\s*(\d+)\s+(.*\S)\s+(\S+)\s*$""")

    /**
     * `  aa:bb:cc:dd:ee:ff   2437   -45(0:-45/1:-47)   3.201    "MyHotspot"   [WPA2-PSK-CCMP][ESS]`
     * BSSID, frequency, RSSI (optionally followed by per-chain info), age in seconds, then the SSID
     * (quoted on Android 13, unquoted on older builds) and the capability flags.
     */
    private val SCAN_RESULT_ROW = Regex(
        """^\s*([0-9a-fA-F]{2}(?::[0-9a-fA-F]{2}){5})\s+(\d+)\s+(-?\d+)(?:\([^)]*\))?\s+(\S+)\s+(.*)$"""
    )

    /** Android's `%1.32s`: the SSID column is cut at 32 characters (quotes included on Android 13). */
    private const val SSID_COLUMN_WIDTH = 32

    private val CONNECTED_ROW = Regex("""^\s*Wifi is connected to "(.+)"\s*$""")

    /** The SSID in `cmd wifi status`, or null if not connected (or the output can't be interpreted). */
    fun parseConnectedSsid(output: String): String? =
        output.lineSequence().firstNotNullOfOrNull { CONNECTED_ROW.matchEntire(it)?.groupValues?.get(1) }

    /**
     * Parses `cmd wifi list-networks`. Returns null if the output can't be interpreted (error,
     * unknown format), so callers never act on a guess. An explicit "No networks" is an empty list.
     */
    fun parseSavedNetworks(output: String): List<SavedNetwork>? {
        val text = output.trim()
        if (text.isEmpty() || looksLikeError(text)) return null
        if (text.equals("No networks", ignoreCase = true)) return emptyList()
        val networks = text.lineSequence().mapNotNull { line ->
            val match = SAVED_NETWORK_ROW.matchEntire(line) ?: return@mapNotNull null
            val id = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
            SavedNetwork(id, stripQuotes(match.groupValues[2]), match.groupValues[3])
        }.toList()
        // A non-empty answer without a single row means a format we don't know.
        return networks.ifEmpty { null }
    }

    /** The saved network matching [ssid] (exact match preferred, otherwise case-insensitive). */
    fun findSavedNetwork(networks: List<SavedNetwork>, ssid: String): SavedNetwork? =
        networks.firstOrNull { it.ssid == ssid } ?: networks.firstOrNull { it.ssid.equals(ssid, ignoreCase = true) }

    /**
     * Whether `cmd wifi list-scan-results` contains [ssid] seen within [maxAgeSeconds].
     * Returns null if the output can't be interpreted.
     */
    fun isSsidInScanResults(output: String, ssid: String, maxAgeSeconds: Double): Boolean? {
        val text = output.trim()
        if (text.isEmpty() || looksLikeError(text)) return null
        if (text.equals("No scan results", ignoreCase = true)) return false

        var parsedRows = 0
        for (line in text.lineSequence()) {
            val match = SCAN_RESULT_ROW.matchEntire(line) ?: continue
            parsedRows++
            if (!isFresh(match.groupValues[4], maxAgeSeconds)) continue
            if (ssidColumnMatches(match.groupValues[5], ssid)) return true
        }
        if (parsedRows > 0) return false
        // Unknown row format: fall back to a plain text search for the quoted SSID.
        return text.contains("\"$ssid\"", ignoreCase = true)
    }

    private fun isFresh(ageColumn: String, maxAgeSeconds: Double): Boolean {
        if (ageColumn.startsWith(">")) return false // ">1000.0"
        val age = ageColumn.toDoubleOrNull() ?: return true // "___?___": unknown, don't discard
        return age <= maxAgeSeconds
    }

    private fun ssidColumnMatches(rest: String, ssid: String): Boolean {
        val candidates = linkedSetOf("\"$ssid\"", ssid)
        val quoted = "\"$ssid\""
        if (quoted.length > SSID_COLUMN_WIDTH) candidates += quoted.take(SSID_COLUMN_WIDTH)
        return candidates.any { candidate ->
            rest.startsWith(candidate, ignoreCase = true) &&
                (rest.length == candidate.length || rest[candidate.length].isWhitespace())
        }
    }

    private fun stripQuotes(value: String): String =
        if (value.length >= 2 && value.startsWith('"') && value.endsWith('"')) value.substring(1, value.length - 1) else value

    /** `cmd` prints exceptions (e.g. SecurityException for non-root callers) instead of failing cleanly. */
    fun looksLikeError(text: String): Boolean =
        text.contains("Exception", ignoreCase = false) ||
            text.startsWith("Error", ignoreCase = true) ||
            text.contains("Unknown command", ignoreCase = true) ||
            text.contains("Can't find service", ignoreCase = true)
}
