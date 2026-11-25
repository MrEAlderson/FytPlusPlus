package de.marcely.fytplusplus

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.junit.Before

import de.marcely.fytplusplus.ui.autostart.AutoStartExecutor
import de.marcely.fytplusplus.ui.autostart.AutoStartItem
import de.marcely.fytplusplus.ui.autostart.AutoStartType
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

@RunWith(RobolectricTestRunner::class)
class AutoStartExecutorTest {

    private val fakeApplication: Application = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        PreferenceManager.resetForTesting()
    }

    @Test
    fun launchItem_skipsAppWhenConfiguredAppsOnlyEnabled() = runTest {
        val prefs = PreferenceManager.getInstance(fakeApplication)
        prefs.isBroadcastBootOnAccEnabled = true
        prefs.isBroadcastBootOnAccConfiguredAppsOnly = true

        val appItem = AutoStartItem(
            id = "test_app",
            type = AutoStartType.APP,
            packageName = "com.example.app",
            appName = "Test App",
            componentName = "com.example.app"
        )

        val launched = AutoStartExecutor.launchItem(fakeApplication, appItem)
        assertFalse(launched)
    }

    @Test
    fun shouldLaunchItem_returnsFalseWhenConfiguredAppsOnlyEnabled() = runTest {
        val prefs = PreferenceManager.getInstance(fakeApplication)
        prefs.isBroadcastBootOnAccEnabled = true
        prefs.isBroadcastBootOnAccConfiguredAppsOnly = true

        val appItem = AutoStartItem(
            id = "test_app",
            type = AutoStartType.APP,
            packageName = "com.example.app",
            appName = "Test App",
            componentName = "com.example.app",
            requireWifi = true
        )

        val shouldLaunch = AutoStartExecutor.shouldLaunchItem(fakeApplication, appItem)
        assertFalse(shouldLaunch)
    }

    // Filtered `dumpsys window displays` with the main display and a hidden launch display.
    private val twoDisplayDump = """
        Display: mDisplayId=0 (organized) rootTasks=2
            mFocusedApp=ActivityRecord{1a2b u0 com.maps.app/.MapActivity t12}
            mCurrentFocus=Window{3c4d u0 com.maps.app/com.maps.app.MapActivity}
        Display: mDisplayId=7 rootTasks=1
            mFocusedApp=ActivityRecord{5e6f u0 com.slow.app/.SplashActivity t13}
            mCurrentFocus=Window{7a8b u0 com.slow.app/com.slow.app.SplashActivity}
    """.trimIndent()

    @Test
    fun parseForeground_usesMainDisplayWhenSeveralExist() {
        val app = AutoStartExecutor.parseForegroundFromDumpsysWindow(twoDisplayDump)
        assertEquals("com.maps.app", app?.packageName)
        assertEquals("com.maps.app.MapActivity", app?.className)
    }

    @Test
    fun parseForeground_readsRequestedDisplay() {
        val app = AutoStartExecutor.parseForegroundFromDumpsysWindow(twoDisplayDump, displayId = 7)
        assertEquals("com.slow.app", app?.packageName)
    }

    @Test
    fun parseForeground_mainDisplayListedLast() {
        val dump = """
            Display: mDisplayId=7 rootTasks=1
                mFocusedApp=ActivityRecord{5e6f u0 com.slow.app/.SplashActivity t13}
            Display: mDisplayId=0 rootTasks=2
                mFocusedApp=ActivityRecord{1a2b u0 com.maps.app/.MapActivity t12}
        """.trimIndent()
        assertEquals("com.maps.app", AutoStartExecutor.parseForegroundFromDumpsysWindow(dump)?.packageName)
    }

    @Test
    fun parseForeground_withoutDisplayHeaders() {
        val dump = "  mCurrentFocus=Window{3c4d u0 com.maps.app/com.maps.app.MapActivity}"
        assertEquals("com.maps.app", AutoStartExecutor.parseForegroundFromDumpsysWindow(dump)?.packageName)
        assertNull(AutoStartExecutor.parseForegroundFromDumpsysWindow("", displayId = 7))
    }
}
