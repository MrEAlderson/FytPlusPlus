package de.marcely.fytplusplus

import de.marcely.fytplusplus.shell.AccessMode
import de.marcely.fytplusplus.ui.theme.AppThemeMode
import de.marcely.fytplusplus.util.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreferenceManagerTest {

    @Test
    fun preferenceManager_handlesNullContextGracefully() {
        val prefs = PreferenceManager(null)
        assertNull(prefs.activeAccessMode)
        assertEquals("127.0.0.1", prefs.adbHost)
        assertEquals(5555, prefs.adbPort)
        assertNull(prefs.preferredLauncherComponent)
        assertEquals("[]", prefs.autoStartItemsJson)
        assertFalse(prefs.isAutoStartPeriodicEnabled)
        assertEquals(30, prefs.autoStartPeriodicIntervalSeconds)
        assertEquals(AppThemeMode.SYSTEM, prefs.appThemeMode)
        assertFalse(prefs.isWifiWithBluetoothEnabled)
        assertEquals(emptyList<String>(), prefs.wifiWithBluetoothSsids)
    }

    @Test
    fun preferenceManager_accessModeGetterSetter_worksWithNull() {
        val prefs = PreferenceManager(null)
        prefs.activeAccessMode = AccessMode.ROOT
        assertEquals(AccessMode.ROOT, prefs.activeAccessMode)
    }

    @Test
    fun preferenceManager_appThemeModeGetterSetter_worksWithNull() {
        val prefs = PreferenceManager(null)
        prefs.appThemeMode = AppThemeMode.DARK
        assertEquals(AppThemeMode.DARK, prefs.appThemeMode)
        prefs.appThemeMode = AppThemeMode.LIGHT
        assertEquals(AppThemeMode.LIGHT, prefs.appThemeMode)
    }

    @Test
    fun preferenceManager_wifiWithBluetooth_gettersSettersWorkWithNull() {
        val prefs = PreferenceManager(null)
        prefs.isWifiWithBluetoothEnabled = true
        assertTrue(prefs.isWifiWithBluetoothEnabled)

        prefs.wifiWithBluetoothSsids = listOf(" MyCarHotspot ", "", "Phone", "MyCarHotspot")
        assertEquals(listOf("MyCarHotspot", "Phone"), prefs.wifiWithBluetoothSsids)
    }
}
