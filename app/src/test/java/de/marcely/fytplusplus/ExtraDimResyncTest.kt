package de.marcely.fytplusplus

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.ui.autostart.AutoStartReceiver
import de.marcely.fytplusplus.ui.features.extradim.ExtraDimResync
import de.marcely.fytplusplus.ui.features.extradim.ExtraDimResync.ServiceState
import de.marcely.fytplusplus.ui.features.extradim.ExtraDimResync.SettingValue
import de.marcely.fytplusplus.ui.features.extradim.ExtraDimResync.Trigger
import de.marcely.fytplusplus.util.DeviceState
import de.marcely.fytplusplus.util.PreferenceManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ExtraDimResyncTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val powerManager get() = app.getSystemService(Context.POWER_SERVICE) as PowerManager

    @Before
    fun setUp() {
        PreferenceManager.resetForTesting()
        DeviceState.resetForTesting()
        SUExecutor.resetForTesting()
        shadowOf(powerManager).setIsInteractive(true)
    }

    @After
    fun tearDown() {
        DeviceState.resetForTesting()
    }

    // ---------------------------------------------------------------- dumpsys color_display

    /** Same structure as Android 13 ColorDisplayService.dumpInternal(). */
    private fun dump(rbcSection: String) = listOf(
        "COLOR DISPLAY MANAGER dumpsys (color_display)",
        "Night display:",
        "    Activated: true",
        "    Color temp: 2850",
        "Global saturation:",
        "    Activated: false",
        "Display white balance:",
        "    Not available",
        "Reduce bright colors:",
        rbcSection,
        "Color mode: 0"
    ).joinToString("\n")

    @Test
    fun serviceDump_readsOnlyTheReduceBrightColorsSection() {
        // Night display says "Activated: true"; that must not leak into Extra Dim.
        val state = ExtraDimResync.parseServiceDump(dump("    Activated: false\n    mStrength = 45"))
        assertEquals(ServiceState(isAvailable = true, isActivated = false, strength = 45), state)
    }

    @Test
    fun serviceDump_activated() {
        val state = ExtraDimResync.parseServiceDump(dump("    Activated: true\n    mStrength = 100"))
        assertEquals(ServiceState(isAvailable = true, isActivated = true, strength = 100), state)
    }

    @Test
    fun serviceDump_notAvailable() {
        val state = ExtraDimResync.parseServiceDump(dump("    Not available"))
        assertEquals(ServiceState(isAvailable = false, isActivated = null, strength = null), state)
    }

    @Test
    fun serviceDump_unreadableIsNull() {
        assertNull(ExtraDimResync.parseServiceDump(""))
        assertNull(ExtraDimResync.parseServiceDump("Can't find service: color_display"))
        assertNull(ExtraDimResync.parseServiceDump(dump("    something else")))
    }

    // ---------------------------------------------------------------- settings get

    @Test
    fun settingOutput_parsesValuesAndUnset() {
        assertEquals(SettingValue(1), ExtraDimResync.parseSettingOutput("1\n"))
        assertEquals(SettingValue(45), ExtraDimResync.parseSettingOutput("  45 "))
        assertEquals(SettingValue(null), ExtraDimResync.parseSettingOutput("null"))
    }

    @Test
    fun settingOutput_errorsAreNotValues() {
        // Never treat an error as "off" or "unset": the intensity could be deleted by mistake.
        assertNull(ExtraDimResync.parseSettingOutput(""))
        assertNull(ExtraDimResync.parseSettingOutput("java.lang.SecurityException: Permission denial"))
    }

    // ---------------------------------------------------------------- decisions

    @Test
    fun nudgeTarget_isAnAdjacentIntensity() {
        assertEquals(44, ExtraDimResync.nudgeTarget(45))
        assertEquals(1, ExtraDimResync.nudgeTarget(0))
        assertEquals(0, ExtraDimResync.nudgeTarget(1))
        assertEquals(99, ExtraDimResync.nudgeTarget(100))
        assertEquals(99, ExtraDimResync.nudgeTarget(150))
    }

    @Test
    fun pulseOff_onlyWhenThePanelCanStillBeDim() {
        val awhileAfterBoot = ExtraDimResync.FRESH_BOOT_MS + 1
        assertTrue(ExtraDimResync.shouldPulseOff(ExtraDimResync.SLEEP_STATE_ON, Trigger.WAKE, awhileAfterBoot))
        assertTrue(ExtraDimResync.shouldPulseOff(ExtraDimResync.SLEEP_STATE_UNKNOWN, Trigger.WAKE, awhileAfterBoot))
        assertFalse(ExtraDimResync.shouldPulseOff(ExtraDimResync.SLEEP_STATE_OFF, Trigger.WAKE, awhileAfterBoot))
        // No ACC OFF recorded: a cold start has an untinted display, a later wake-up may not.
        assertFalse(ExtraDimResync.shouldPulseOff(ExtraDimResync.SLEEP_STATE_NONE, Trigger.WAKE, 60_000L))
        assertTrue(ExtraDimResync.shouldPulseOff(ExtraDimResync.SLEEP_STATE_NONE, Trigger.WAKE, awhileAfterBoot))
        // "Re-apply now" always sends the state.
        assertTrue(ExtraDimResync.shouldPulseOff(ExtraDimResync.SLEEP_STATE_OFF, Trigger.MANUAL, awhileAfterBoot))
    }

    // ---------------------------------------------------------------- triggers

    @Test
    fun wakeTrigger_doesNothingWhenDisabled() {
        assertNull(ExtraDimResync.start(app, Trigger.WAKE))
    }

    @Test
    fun accOff_recordsUnknownWhenEnabled() {
        PreferenceManager.getInstance(app).isExtraDimResyncEnabled = true
        AutoStartReceiver().onReceive(app, Intent(AutoStartReceiver.ACTION_ACC_OFF))
        // No shell access in tests: the state stays "unknown", so the next wake-up re-applies in any case.
        assertEquals(ExtraDimResync.SLEEP_STATE_UNKNOWN, PreferenceManager.getInstance(app).extraDimStateAtSleep)
    }

    @Test
    fun accOff_recordsNothingWhenDisabled() {
        AutoStartReceiver().onReceive(app, Intent(AutoStartReceiver.ACTION_ACC_OFF))
        assertEquals(ExtraDimResync.SLEEP_STATE_NONE, PreferenceManager.getInstance(app).extraDimStateAtSleep)
    }
}
