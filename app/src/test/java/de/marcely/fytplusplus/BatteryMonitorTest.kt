package de.marcely.fytplusplus

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import de.marcely.fytplusplus.battery.BatteryMonitor
import de.marcely.fytplusplus.util.DeviceState
import de.marcely.fytplusplus.util.PreferenceManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** When [BatteryMonitor] runs: it must never use the battery it watches. */
@RunWith(RobolectricTestRunner::class)
class BatteryMonitorTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    private val isRunning get() = BatteryMonitor.state.value.isRunning
    private val connections get() = shadowOf(app).boundServiceConnections.size

    @Before
    fun setUp() {
        PreferenceManager.resetForTesting()
        DeviceState.resetForTesting()
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName("com.syu.ms", "Toolkit"), Binder())
        setDisplay(true)
        PreferenceManager.getInstance(app).isLowBatteryWarningEnabled = true
        BatteryMonitor.update(app)
    }

    /** The monitor outlives a test. */
    @After
    fun tearDown() {
        PreferenceManager.getInstance(app).isLowBatteryWarningEnabled = false
        BatteryMonitor.update(app)
        DeviceState.resetForTesting()
    }

    private fun setDisplay(isOn: Boolean) {
        shadowOf(app.getSystemService(Context.POWER_SERVICE) as PowerManager).setIsInteractive(isOn)
        app.sendBroadcast(Intent(if (isOn) Intent.ACTION_SCREEN_ON else Intent.ACTION_SCREEN_OFF))
        shadowOf(app.mainLooper).idle()
    }

    @Test
    fun `nothing is left while the display is off`() {
        assertTrue(isRunning)
        assertEquals(ALL, connections)

        setDisplay(false)
        assertFalse(isRunning)
        assertEquals(0, connections)

        setDisplay(true)
        assertTrue(isRunning)
        assertEquals(ALL, connections)
    }

    @Test
    fun `stops with ACC OFF, although the display is still on`() {
        DeviceState.onAccOff()
        BatteryMonitor.update(app)
        assertFalse(isRunning)
        assertEquals(0, connections)

        DeviceState.onAccOn()
        BatteryMonitor.update(app)
        assertTrue(isRunning)
    }

    @Test
    fun `asking again and again neither starts nor binds it twice`() {
        repeat(5) { BatteryMonitor.update(app) }
        assertEquals(ALL, connections)
    }

    @Test
    fun `runs for the open page, too`() {
        PreferenceManager.getInstance(app).isLowBatteryWarningEnabled = false
        BatteryMonitor.update(app)
        assertFalse(isRunning)

        BatteryMonitor.setPageOpen(app, true)
        assertTrue(isRunning)
        BatteryMonitor.setPageOpen(app, false)
        assertFalse(isRunning)
        assertEquals(0, connections)
    }

    private companion object {
        /** One for the voltage, one for the side of the driver. */
        const val ALL = 2
    }
}
