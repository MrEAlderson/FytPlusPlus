package de.marcely.fytplusplus

import androidx.test.ext.junit.runners.AndroidJUnit4
import de.marcely.fytplusplus.ui.features.extradim.ExtraDimMode
import de.marcely.fytplusplus.ui.features.extradim.ExtraDimUiState
import de.marcely.fytplusplus.ui.features.wifi.WifiBluetoothUiState
import de.marcely.fytplusplus.ui.theme.AppThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class) // For the texts.
class FeatureStateTest {

    @Test
    fun defaults_areOff() {
        val wifi = WifiBluetoothUiState()
        assertFalse(wifi.isEnabled)
        assertEquals(emptyList<String>(), wifi.ssids)
        assertNull(wifi.addableSsid)
        assertEquals(ExtraDimMode.OFF, ExtraDimUiState().mode)
    }

    @Test
    fun currentNetwork_isAddableOnlyWhileConnectedAndNotListed() {
        val listed = WifiBluetoothUiState(ssids = listOf("Car"))
        assertNull(listed.addableSsid)
        assertNull(listed.copy(connectedSsid = "Car").addableSsid)
        assertEquals("Phone", listed.copy(connectedSsid = "Phone").addableSsid)
    }

    @Test
    fun extraDimMode_isDerivedFromBothSettings() {
        assertEquals(ExtraDimMode.OFF, ExtraDimMode.of(isResyncEnabled = false, persistSetting = "1\n"))
        assertEquals(ExtraDimMode.OFF, ExtraDimMode.of(isResyncEnabled = false, persistSetting = "null"))
        assertEquals(ExtraDimMode.BASIC, ExtraDimMode.of(isResyncEnabled = false, persistSetting = "0\n"))
        // Switched on with an older version, where both were independent.
        assertEquals(ExtraDimMode.ADVANCED, ExtraDimMode.of(isResyncEnabled = true, persistSetting = "1"))
        assertEquals(ExtraDimMode.ADVANCED, ExtraDimMode.of(isResyncEnabled = true, persistSetting = "0"))
    }

    @Test
    fun appThemeMode_valuesAndDisplayNames_areCorrect() {
        assertEquals("System default", AppThemeMode.SYSTEM.displayName)
        assertEquals("Light", AppThemeMode.LIGHT.displayName)
        assertEquals("Dark", AppThemeMode.DARK.displayName)
    }
}
