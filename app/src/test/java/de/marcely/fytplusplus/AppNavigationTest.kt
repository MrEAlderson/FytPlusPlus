package de.marcely.fytplusplus

import de.marcely.fytplusplus.ui.navigation.AppTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppNavigationTest {

    @Test
    fun appTab_requiresAccessProperties_areCorrect() {
        assertFalse(AppTab.ACCESS.requiresAccess)
        assertTrue(AppTab.DEFAULT_LAUNCHER.requiresAccess)
        assertFalse(AppTab.MISC.requiresAccess)
    }

    @Test
    fun appTab_titlesAndIcons_areDefined() {
        assertEquals("Access", AppTab.ACCESS.title)
        assertEquals("Launcher", AppTab.DEFAULT_LAUNCHER.title)
        assertEquals("Misc", AppTab.MISC.title)
    }

    @Test
    fun tabNavigationGatingLogic_simulatedCorrectly() {
        var currentTab = AppTab.ACCESS
        var isAccessActive = false
        var snackbarMessageShown: String? = null

        fun attemptTabChange(targetTab: AppTab) {
            if (targetTab.requiresAccess && !isAccessActive) {
                snackbarMessageShown = "Requires active Access mode (Root, Shizuku, or ADB)"
            } else {
                currentTab = targetTab
            }
        }

        // Attempt navigation when access is inactive
        attemptTabChange(AppTab.DEFAULT_LAUNCHER)
        assertEquals(AppTab.ACCESS, currentTab)
        assertEquals("Requires active Access mode (Root, Shizuku, or ADB)", snackbarMessageShown)

        // Grant access and attempt navigation again
        isAccessActive = true
        snackbarMessageShown = null
        attemptTabChange(AppTab.DEFAULT_LAUNCHER)

        assertEquals(AppTab.DEFAULT_LAUNCHER, currentTab)
        assertEquals(null, snackbarMessageShown)

        // Navigate to MISC tab without access requirement
        isAccessActive = false
        attemptTabChange(AppTab.MISC)
        assertEquals(AppTab.MISC, currentTab)
    }
}
