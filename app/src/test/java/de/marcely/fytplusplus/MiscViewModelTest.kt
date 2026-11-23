package de.marcely.fytplusplus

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
        assertFalse(state.isExtraDimFixEnabled)
        assertFalse(state.isAccessActive)
        assertEquals(null, state.actionMessage)
    }

    @Test
    fun appThemeMode_valuesAndDisplayNames_areCorrect() {
        assertEquals("System default", AppThemeMode.SYSTEM.displayName)
        assertEquals("Light", AppThemeMode.LIGHT.displayName)
        assertEquals("Dark", AppThemeMode.DARK.displayName)
    }
}
