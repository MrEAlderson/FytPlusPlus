package de.marcely.fytplusplus

import de.marcely.fytplusplus.ui.features.wifi.WifiShellOutput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class WifiShellOutputTest {

    // ---------------------------------------------------------------- cmd wifi list-scan-results

    private val scanHeader =
        "    BSSID              Frequency      RSSI           Age(sec)     SSID                                 Flags"

    /** Same layout as Android 13 ScanResultUtil.dumpScanResults. */
    private fun scanRow(bssid: String, freq: Int, rssi: Int, rssiInfo: String, age: String, ssid: String, flags: String) =
        String.format(Locale.US, "  %17s  %9d  %5d%-16s %7s    %-32s  %s", bssid, freq, rssi, rssiInfo, age, String.format("%1.32s", ssid), flags)

    private val scanOutput = listOf(
        scanHeader,
        scanRow("aa:bb:cc:dd:ee:01", 2437, -45, "(0:-45/1:-47)", "3.201", "\"MyHotspot\"", "[WPA2-PSK-CCMP][RSN-PSK-CCMP][ESS]"),
        scanRow("aa:bb:cc:dd:ee:02", 5180, -70, "", "40.000", "\"Neighbor Net\"", "[WPA2-PSK-CCMP][ESS]"),
        scanRow("aa:bb:cc:dd:ee:03", 2412, -60, "", "1.000", "\"My Car Hotspot\"", "[RSN-SAE+PSK-CCMP][ESS]"),
        scanRow("aa:bb:cc:dd:ee:04", 2462, -80, "", ">1000.0", "\"OldNet\"", "[ESS]")
    ).joinToString("\n")

    @Test
    fun scanResults_findsQuotedSsid() {
        assertEquals(true, WifiShellOutput.isSsidInScanResults(scanOutput, "MyHotspot", 15.0))
    }

    @Test
    fun scanResults_findsSsidWithSpaces() {
        assertEquals(true, WifiShellOutput.isSsidInScanResults(scanOutput, "My Car Hotspot", 15.0))
    }

    @Test
    fun scanResults_doesNotMatchPrefixOfAnotherSsid() {
        assertEquals(false, WifiShellOutput.isSsidInScanResults(scanOutput, "My", 15.0))
        assertEquals(false, WifiShellOutput.isSsidInScanResults(scanOutput, "MyHot", 15.0))
    }

    @Test
    fun scanResults_ignoresStaleEntries() {
        // Seen 40 s ago (or > 1000 s ago): cached result, the hotspot may be gone.
        assertEquals(false, WifiShellOutput.isSsidInScanResults(scanOutput, "Neighbor Net", 15.0))
        assertEquals(false, WifiShellOutput.isSsidInScanResults(scanOutput, "OldNet", 15.0))
        assertEquals(true, WifiShellOutput.isSsidInScanResults(scanOutput, "Neighbor Net", 60.0))
    }

    @Test
    fun scanResults_isCaseInsensitive() {
        assertEquals(true, WifiShellOutput.isSsidInScanResults(scanOutput, "myhotspot", 15.0))
    }

    @Test
    fun scanResults_acceptsUnquotedSsidOfOlderBuilds() {
        val output = scanHeader + "\n" +
            scanRow("aa:bb:cc:dd:ee:01", 2437, -45, "", "2.000", "MyHotspot", "[WPA2-PSK-CCMP][ESS]")
        assertEquals(true, WifiShellOutput.isSsidInScanResults(output, "MyHotspot", 15.0))
    }

    @Test
    fun scanResults_matchesSsidTruncatedByTheColumnWidth() {
        val longSsid = "A".repeat(31) // quoted it is 33 chars; Android prints only 32
        val output = scanHeader + "\n" +
            scanRow("aa:bb:cc:dd:ee:01", 2437, -45, "", "2.000", "\"$longSsid\"", "[ESS]")
        assertEquals(true, WifiShellOutput.isSsidInScanResults(output, longSsid, 15.0))
    }

    @Test
    fun scanResults_noResultsAndErrors() {
        assertEquals(false, WifiShellOutput.isSsidInScanResults("No scan results", "MyHotspot", 15.0))
        assertNull(WifiShellOutput.isSsidInScanResults("", "MyHotspot", 15.0))
        assertNull(
            WifiShellOutput.isSsidInScanResults(
                "Exception occurred while executing 'list-scan-results':\njava.lang.SecurityException: denied",
                "MyHotspot",
                15.0
            )
        )
    }

    // ---------------------------------------------------------------- cmd wifi list-networks

    /** Same layout as Android 13 WifiShellCommand list-networks. */
    private fun networkRow(id: Int, ssid: String, security: String) =
        String.format(Locale.US, "%-12d %-32s %-4s", id, ssid, security)

    private val networksOutput = listOf(
        "Network Id      SSID                             Security type",
        networkRow(0, "Home", "wpa2-psk"),
        networkRow(3, "My Car Hotspot", "wpa2-psk/sae^"),
        networkRow(12, "MyHotspot", "sae")
    ).joinToString("\n")

    @Test
    fun savedNetworks_parsesRows() {
        val networks = WifiShellOutput.parseSavedNetworks(networksOutput)
        assertNotNull(networks)
        assertEquals(3, networks!!.size)
        assertEquals(WifiShellOutput.SavedNetwork(3, "My Car Hotspot", "wpa2-psk/sae^"), networks[1])
        assertEquals(WifiShellOutput.SavedNetwork(12, "MyHotspot", "sae"), networks[2])
    }

    @Test
    fun savedNetworks_findPrefersExactThenIgnoresCase() {
        val networks = WifiShellOutput.parseSavedNetworks(networksOutput)!!
        assertEquals(12, WifiShellOutput.findSavedNetwork(networks, "MyHotspot")?.networkId)
        assertEquals("MyHotspot", WifiShellOutput.findSavedNetwork(networks, "myhotspot")?.ssid)
        assertNull(WifiShellOutput.findSavedNetwork(networks, "My"))
    }

    @Test
    fun savedNetworks_noNetworksIsEmptyNotUnknown() {
        assertTrue(WifiShellOutput.parseSavedNetworks("No networks")!!.isEmpty())
    }

    @Test
    fun savedNetworks_unknownOutputIsNull() {
        // Never conclude "not saved" from output we can't read.
        assertNull(WifiShellOutput.parseSavedNetworks(""))
        assertNull(WifiShellOutput.parseSavedNetworks("Unknown command: list-networks"))
        assertNull(WifiShellOutput.parseSavedNetworks("Network Id      SSID                             Security type\nsomething else"))
        assertNull(WifiShellOutput.parseSavedNetworks("java.lang.SecurityException: uid 2000 is not allowed"))
    }

    @Test
    fun looksLikeError_detectsCmdFailures() {
        assertTrue(WifiShellOutput.looksLikeError("Exception occurred while executing 'start-scan':"))
        assertTrue(WifiShellOutput.looksLikeError("Error: no service"))
        assertFalse(WifiShellOutput.looksLikeError(""))
    }

    @Test
    fun status_readsTheConnectedSsid() {
        val output = "Wifi is enabled\nWifi scanning is only available when wifi is enabled\n" +
            "Wifi is connected to \"My Car Hotspot\"\nWifiInfo: SSID: \"My Car Hotspot\", BSSID: aa:bb:cc:dd:ee:ff"
        assertEquals("My Car Hotspot", WifiShellOutput.parseConnectedSsid(output))
        assertNull(WifiShellOutput.parseConnectedSsid("Wifi is enabled\nWifi is not connected"))
    }
}
