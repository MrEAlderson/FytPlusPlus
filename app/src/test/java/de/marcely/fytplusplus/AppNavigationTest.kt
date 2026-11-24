package de.marcely.fytplusplus

import de.marcely.fytplusplus.ui.autostart.AddDialogSelection
import de.marcely.fytplusplus.ui.autostart.AutoStartType
import de.marcely.fytplusplus.ui.autostart.addDialogBackStep
import de.marcely.fytplusplus.ui.navigation.AppTab
import de.marcely.fytplusplus.ui.navigation.START_TAB
import de.marcely.fytplusplus.ui.navigation.backDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test
    fun back_fromStartTab_leavesApp() {
        assertEquals(AppTab.ACCESS, START_TAB)
        assertNull(START_TAB.backDestination())
    }

    @Test
    fun back_fromOtherTabs_returnsToStartTab() {
        AppTab.entries.filter { it != START_TAB }.forEach { tab ->
            assertEquals(tab.name, START_TAB, tab.backDestination())
        }
    }

    @Test
    fun addDialogBack_componentSummary_returnsToComponentList() {
        assertEquals(
            AddDialogSelection("pkg", null, "q"),
            addDialogBackStep(AutoStartType.SERVICE, "pkg", "pkg.Svc", "q"),
        )
    }

    @Test
    fun addDialogBack_componentList_returnsToAppList_keepingSearch() {
        assertEquals(
            AddDialogSelection(null, null, "q"),
            addDialogBackStep(AutoStartType.ACTIVITY, "pkg", null, "q"),
        )
    }

    @Test
    fun addDialogBack_appSummary_returnsToAppList() {
        assertEquals(
            AddDialogSelection(null, null, ""),
            addDialogBackStep(AutoStartType.APP, "pkg", null, ""),
        )
    }

    @Test
    fun addDialogBack_appListWithSearch_clearsSearch() {
        assertEquals(
            AddDialogSelection(null, null, ""),
            addDialogBackStep(AutoStartType.APP, null, null, "maps"),
        )
    }

    @Test
    fun addDialogBack_firstStepUntouched_closesDialog() {
        assertNull(addDialogBackStep(AutoStartType.APP, null, null, ""))
    }
}
