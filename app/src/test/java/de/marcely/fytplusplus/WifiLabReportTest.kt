package de.marcely.fytplusplus

import de.marcely.fytplusplus.ui.features.wifi.lab.ConnectTrial
import de.marcely.fytplusplus.ui.features.wifi.lab.ScanTrial
import de.marcely.fytplusplus.ui.features.wifi.lab.WifiLabData
import de.marcely.fytplusplus.ui.features.wifi.lab.WifiLabParse
import de.marcely.fytplusplus.ui.features.wifi.lab.WifiLabReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiLabReportTest {

    private val output = """
        BSSID              Frequency      RSSI           Age(sec)     SSID                                 Flags
        aa:bb:cc:dd:ee:01       2437    -45(0:-45/1:-47)   3.201    "MyHotspot"                       [WPA2-PSK-CCMP][ESS]
        aa:bb:cc:dd:ee:02       5180    -70      40.000    "Neighbor Net"                    [ESS]
    """.trimIndent()

    @Test
    fun parsesRowsAndBands() {
        val rows = WifiLabParse.scanRows(output)
        assertEquals(2, rows.size)
        assertTrue(rows[0].is24Ghz)
        assertTrue(rows[1].is5Ghz)
        assertEquals(3.201, rows[0].ageSeconds!!, 0.0001)
    }

    @Test
    fun findsTargetByName() {
        val rows = WifiLabParse.scanRows(output)
        assertEquals(2437, WifiLabParse.findRow(rows, "MyHotspot")?.frequency)
        assertNull(WifiLabParse.findRow(rows, "Other"))
        assertNull(WifiLabParse.findRow(rows, "My"))
    }

    @Test
    fun masksHardwareAddresses() {
        val masked = WifiLabParse.maskAddresses("bssid aa:bb:cc:dd:ee:01 and AA:BB:CC:DD:EE:02")
        assertFalse(masked.contains("aa:bb", ignoreCase = true))
        assertTrue(masked.contains("xx:xx:xx:xx:xx:xx"))
    }

    @Test
    fun medianOfEvenAndOdd() {
        assertEquals(3L, WifiLabParse.median(listOf(5, 1, 3)))
        assertEquals(25L, WifiLabParse.median(listOf(10, 20, 30, 40)))
        assertNull(WifiLabParse.median(emptyList()))
    }

    @Test
    fun reportSummarisesTrials() {
        val data = WifiLabData(
            targetSsid = "MyHotspot",
            scanTrials = listOf(
                ScanTrial(1, 3000, 12, 8, 4, true, 2437, -45),
                ScanTrial(2, null, 0, 0, 0, null, null, null, "throttled")
            ),
            connectTrials = listOf(
                ConnectTrial("STOCK", 1, 2500, 20000, 24000, 0),
                ConnectTrial("DRIVEN", 1, 2400, 9000, 12000, 4)
            )
        )
        val text = WifiLabReport.build(data)
        assertTrue(text.contains("median 3000"))
        assertTrue(text.contains("STOCK: 1 runs, joined 1, median 24000 ms"))
        assertTrue(text.contains("DRIVEN #1: wifi on 2400 ms"))
        assertTrue(text.contains("throttled"))
        assertNotNull(data.targetSsid)
    }

    @Test
    fun emptyDataIsEmpty() {
        assertTrue(WifiLabData().isEmpty)
        assertFalse(WifiLabData(capabilities = "x").isEmpty)
    }
}
