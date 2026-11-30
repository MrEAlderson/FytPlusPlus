package de.marcely.fytplusplus

import de.marcely.fytplusplus.ui.misc.ExtraDimMode
import de.marcely.fytplusplus.ui.misc.MiscUiState
import de.marcely.fytplusplus.ui.theme.AppThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MiscViewModelTest {

    @Test
    fun miscUiState_defaultThemeModeIsSystem() {
        val state = MiscUiState()
        assertEquals(AppThemeMode.SYSTEM, state.themeMode)
        assertFalse(state.isWifiWithBluetoothEnabled)
        assertEquals("", state.wifiWithBluetoothSsid)
        assertFalse(state.isCarLinkInstalled)
        assertFalse(state.isCarLinkDisabled)
        assertFalse(state.isCarLinkLoading)
        assertEquals(ExtraDimMode.OFF, state.extraDimMode)
        assertFalse(state.isAccessActive)
        assertEquals(null, state.carLinkMessage)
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
