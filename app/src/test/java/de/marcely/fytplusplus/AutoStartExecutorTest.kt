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
import org.junit.Assert.assertFalse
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
}
