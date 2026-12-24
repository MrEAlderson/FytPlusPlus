package de.marcely.fytplusplus

import androidx.test.ext.junit.runners.AndroidJUnit4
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
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class) // For the texts.
class AppNavigationTest {

    @Test
    fun appTab_requiresAccessProperties_areCorrect() {
        assertFalse(AppTab.FEATURES.requiresAccess)
        assertTrue(AppTab.AUTO_START.requiresAccess)
        assertFalse(AppTab.SETTINGS.requiresAccess)
    }

    @Test
    fun appTab_titlesAndIcons_areDefined() {
        assertEquals("Features", AppTab.FEATURES.title)
        assertEquals("Auto start", AppTab.AUTO_START.title)
        assertEquals("Settings", AppTab.SETTINGS.title)
    }

    @Test
    fun tabNavigationGatingLogic_simulatedCorrectly() {
        var currentTab = AppTab.FEATURES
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
        attemptTabChange(AppTab.AUTO_START)
        assertEquals(AppTab.FEATURES, currentTab)
        assertEquals("Requires active Access mode (Root, Shizuku, or ADB)", snackbarMessageShown)

        // Grant access and attempt navigation again
        isAccessActive = true
        snackbarMessageShown = null
        attemptTabChange(AppTab.AUTO_START)

        assertEquals(AppTab.AUTO_START, currentTab)
        assertEquals(null, snackbarMessageShown)

        // Navigate to MISC tab without access requirement
        isAccessActive = false
        attemptTabChange(AppTab.SETTINGS)
        assertEquals(AppTab.SETTINGS, currentTab)
    }

    @Test
    fun back_fromStartTab_leavesApp() {
        assertEquals(AppTab.FEATURES, START_TAB)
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
