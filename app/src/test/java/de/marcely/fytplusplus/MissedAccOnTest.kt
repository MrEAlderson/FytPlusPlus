package de.marcely.fytplusplus

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import de.marcely.fytplusplus.events.EventLog
import de.marcely.fytplusplus.ui.autostart.AutoStartAlarmReceiver
import de.marcely.fytplusplus.ui.autostart.AutoStartReceiver
import de.marcely.fytplusplus.ui.autostart.MissedAccOnDetector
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
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
class MissedAccOnTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val powerManager get() = app.getSystemService(Context.POWER_SERVICE) as PowerManager
    private lateinit var prefs: PreferenceManager

    @Before
    fun setUp() {
        PreferenceManager.resetForTesting()
        AutoStartReceiver.resetForTesting()
        DeviceState.resetForTesting()
        EventLog.resetForTesting()
        prefs = PreferenceManager.getInstance(app)
        prefs.isAutoStartPeriodicEnabled = true
        prefs.autoStartPeriodicIntervalSeconds = 30
        shadowOf(powerManager).setIsInteractive(true)
    }

    @After
    fun tearDown() {
        DeviceState.resetForTesting()
    }

    private fun periodicCheck() =
        AutoStartAlarmReceiver().onReceive(app, Intent(AutoStartReceiver.ACTION_PERIODIC_CHECK))

    private fun systemBroadcast(action: String) = AutoStartReceiver().onReceive(app, Intent(action))

    /** How often a wake-up was recorded (repeats are merged into one entry with a count). */
    private fun wakeUps() = EventLog.events.value.filter { it.title == "Car switched on" }.sumOf { it.count }

    // -------------------------------------------------------------- display wake

    private fun displayWake() =
        AutoStartAlarmReceiver().onReceive(app, Intent(AutoStartReceiver.ACTION_DISPLAY_WAKE))

    @Test
    fun displayWake_countsWithoutPeriodicChecks_andALaterAccOnDoesNotRepeatIt() {
        prefs.isAutoStartPeriodicEnabled = false

        displayWake()
        systemBroadcast("com.glsx.boot.ACCON")

        assertEquals(1, wakeUps())
    }

    @Test
    fun displayWake_afterAccOn_isTheSameWakeUp() {
        systemBroadcast("com.glsx.boot.ACCON")
        displayWake()

        assertEquals(1, wakeUps())
    }

    // -------------------------------------------------------------- detection

    @Test
    fun noBaseline_isNotAMissedWakeUp() {
        assertFalse(MissedAccOnDetector.isWakeUpMissed(prefs, 30, now = 500_000L))
    }

    @Test
    fun overdueCheck_isDetectedBeyondTwiceTheIntervalPlusMargin() {
        MissedAccOnDetector.onCarOn(prefs, now = 100_000L)

        assertFalse(MissedAccOnDetector.isWakeUpMissed(prefs, 30, now = 220_000L))
        assertTrue(MissedAccOnDetector.isWakeUpMissed(prefs, 30, now = 220_001L))
        // A longer interval tolerates a longer gap.
        assertFalse(MissedAccOnDetector.isWakeUpMissed(prefs, 600, now = 1_000_000L))
    }

    @Test
    fun baselineFromBeforeAReboot_isIgnored() {
        MissedAccOnDetector.onCarOn(prefs, now = 86_000_000L)

        assertFalse(MissedAccOnDetector.isWakeUpMissed(prefs, 30, now = 40_000L))
    }

    @Test
    fun carSeenOff_isDetectedHoweverShortTheGap() {
        MissedAccOnDetector.onCarOn(prefs, now = 100_000L)
        MissedAccOnDetector.onCarOff(prefs)

        assertTrue(MissedAccOnDetector.isWakeUpMissed(prefs, 30, now = 101_000L))
    }

    // -------------------------------------------------------------- receiver

    @Test
    fun checkAfterDisplayOff_runsWakeUpStepsOnce() {
        shadowOf(powerManager).setIsInteractive(false)
        periodicCheck()
        assertTrue(prefs.isCarOffSeen)
        assertEquals(0, wakeUps())

        shadowOf(powerManager).setIsInteractive(true)
        periodicCheck()

        assertEquals(1, wakeUps())
        val wakeUp = EventLog.events.value.first { it.title == "Car switched on" }
        assertTrue(wakeUp.detail.orEmpty().contains("no ACC ON received"))
        assertFalse(prefs.isCarOffSeen)

        periodicCheck()
        assertEquals(1, wakeUps())
    }

    @Test
    fun overdueCheck_runsWakeUpSteps_evenIfNothingSawTheCarOff() {
        periodicCheck()
        assertEquals(0, wakeUps())

        ShadowSystemClock.advanceBy(Duration.ofHours(23))
        periodicCheck()

        assertEquals(1, wakeUps())
    }

    @Test
    fun checkOnTime_isAnOrdinaryCheck() {
        periodicCheck()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(53))
        periodicCheck()

        assertEquals(0, wakeUps())
    }

    @Test
    fun handledAccOn_leavesNothingForThePeriodicCheck() {
        systemBroadcast("com.glsx.boot.ACCOFF")
        assertTrue(prefs.isCarOffSeen)
        ShadowSystemClock.advanceBy(Duration.ofHours(1))

        systemBroadcast("com.glsx.boot.ACCON")
        periodicCheck()

        assertEquals(1, wakeUps())
    }

    @Test
    fun accOnRightAfterTheFallback_isNotRunASecondTime() {
        MissedAccOnDetector.onCarOff(prefs)
        periodicCheck()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(10))

        systemBroadcast("com.glsx.boot.ACCON")

        assertEquals(1, wakeUps())
    }

    @Test
    fun accOnAfterAnotherAccOff_isANewWakeUp() {
        MissedAccOnDetector.onCarOff(prefs)
        periodicCheck()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(10))
        systemBroadcast("com.glsx.boot.ACCOFF")
        ShadowSystemClock.advanceBy(Duration.ofSeconds(10))

        systemBroadcast("com.glsx.boot.ACCON")

        assertEquals(2, wakeUps())
    }

    @Test
    fun disablingPeriodicChecks_dropsTheStoredState() {
        MissedAccOnDetector.onCarOn(prefs, now = 1L)
        MissedAccOnDetector.onCarOff(prefs)

        AutoStartReceiver.schedulePeriodicCheck(app, 30, false)

        assertFalse(prefs.isCarOffSeen)
        assertEquals(0L, prefs.lastCarOnCheckElapsed)
    }
}
