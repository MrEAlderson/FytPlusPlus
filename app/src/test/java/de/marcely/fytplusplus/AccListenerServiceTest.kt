package de.marcely.fytplusplus

import android.app.Application
import android.app.Service
import androidx.test.core.app.ApplicationProvider
import de.marcely.fytplusplus.util.AccListenerService
import de.marcely.fytplusplus.util.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class AccListenerServiceTest {
    private lateinit var app: Application
    private lateinit var prefs: PreferenceManager

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        PreferenceManager.resetForTesting()
        prefs = PreferenceManager.getInstance(app)
        // Drop whatever the application's own start did.
        while (shadowOf(app).nextStartedService != null) Unit
    }

    @Test
    fun `not started while nothing depends on car events`() {
        AccListenerService.sync(app)

        assertNull(shadowOf(app).nextStartedService)
    }

    @Test
    fun `started for a feature that depends on car events`() {
        prefs.isWifiWithBluetoothEnabled = true

        AccListenerService.sync(app)

        assertEquals(
            AccListenerService::class.java.name,
            shadowOf(app).nextStartedService?.component?.className
        )
    }

    @Test
    fun `started for watching the sound chip`() {
        prefs.isSoundChipMonitorEnabled = true

        AccListenerService.sync(app)

        assertEquals(
            AccListenerService::class.java.name,
            shadowOf(app).nextStartedService?.component?.className
        )
    }

    @Test
    fun `started for the low battery warning`() {
        prefs.isLowBatteryWarningEnabled = true

        AccListenerService.sync(app)

        assertEquals(
            AccListenerService::class.java.name,
            shadowOf(app).nextStartedService?.component?.className
        )
    }

    @Test
    fun `started for an audio effect, which would be dropped with the process`() {
        prefs.isLoudnessEnabled = true

        AccListenerService.sync(app)

        assertEquals(
            AccListenerService::class.java.name,
            shadowOf(app).nextStartedService?.component?.className
        )
    }

    @Test
    fun `runs in the foreground and is restarted by the system`() {
        prefs.isExtraDimResyncEnabled = true
        val controller = Robolectric.buildService(AccListenerService::class.java).create()

        val result = controller.get().onStartCommand(null, 0, 1)

        assertEquals(Service.START_STICKY, result)
        assertNotNull(shadowOf(controller.get()).lastForegroundNotification)
    }

    @Test
    fun `a restart after the features were switched off stops again`() {
        val controller = Robolectric.buildService(AccListenerService::class.java).create()

        val result = controller.get().onStartCommand(null, 0, 1)

        assertEquals(Service.START_NOT_STICKY, result)
    }
}
