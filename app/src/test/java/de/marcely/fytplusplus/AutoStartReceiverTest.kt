package de.marcely.fytplusplus

import android.app.AlarmManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import de.marcely.fytplusplus.events.EventCategory
import de.marcely.fytplusplus.events.EventLog
import de.marcely.fytplusplus.ui.autostart.AutoStartAlarmReceiver
import de.marcely.fytplusplus.ui.autostart.AutoStartItem
import de.marcely.fytplusplus.ui.autostart.AutoStartReceiver
import de.marcely.fytplusplus.ui.autostart.AutoStartStore
import de.marcely.fytplusplus.ui.autostart.AutoStartType
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class AutoStartReceiverTest {

    private val fakeApplication: Application = ApplicationProvider.getApplicationContext()
    private val alarmManager get() = fakeApplication.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private val powerManager get() = fakeApplication.getSystemService(Context.POWER_SERVICE) as PowerManager

    @Before
    fun setUp() {
        PreferenceManager.resetForTesting()
        AutoStartReceiver.resetForTesting()
        EventLog.resetForTesting()
    }

    @Test
    fun afterUpdate_runsTheConfiguredItems() = runBlocking {
        addAutoStartService()

        assertTrue(AutoStartReceiver.runAfterUpdate(fakeApplication))
    }

    @Test
    fun afterUpdate_whileCarOff_startsNothing() = runBlocking {
        addAutoStartService()
        shadowOf(powerManager).setIsInteractive(false)

        assertFalse(AutoStartReceiver.runAfterUpdate(fakeApplication))
    }

    private fun addAutoStartService() {
        val item = AutoStartItem(
            type = AutoStartType.SERVICE,
            packageName = "com.example.app",
            className = "com.example.app.Service",
            appName = "Example",
            componentName = "Service"
        )
        PreferenceManager.getInstance(fakeApplication).autoStartItemsJson = AutoStartStore.serialize(listOf(item))!!
    }

    @Test
    fun schedulePeriodicCheck_handlesContextGracefully() {
        AutoStartReceiver.schedulePeriodicCheck(fakeApplication, 30, true)
        AutoStartReceiver.schedulePeriodicCheck(fakeApplication, 30, false)
    }

    @Test
    fun schedulePeriodicCheck_usesNonWakeupAlarm() {
        AutoStartReceiver.schedulePeriodicCheck(fakeApplication, 30, true)

        val alarm = shadowOf(alarmManager).peekNextScheduledAlarm()
        assertNotNull(alarm)
        // Non-wakeup: must never wake the head unit from ACC-off sleep (car battery).
        assertEquals(AlarmManager.ELAPSED_REALTIME, alarm!!.type)
        assertEquals(SystemClock.elapsedRealtime() + 30_000L, alarm.triggerAtMs)
    }

    @Test
    fun periodicCheck_whileDisplayOff_doesNoWorkAndBacksOff() {
        val prefs = PreferenceManager.getInstance(fakeApplication)
        prefs.isAutoStartPeriodicEnabled = true
        prefs.autoStartPeriodicIntervalSeconds = 30
        shadowOf(powerManager).setIsInteractive(false)

        AutoStartAlarmReceiver().onReceive(fakeApplication, Intent(AutoStartReceiver.ACTION_PERIODIC_CHECK))

        val alarm = shadowOf(alarmManager).peekNextScheduledAlarm()
        assertNotNull(alarm)
        assertEquals(AlarmManager.ELAPSED_REALTIME, alarm!!.type)
        assertTrue(
            "display-off backoff must be >= 5 min",
            alarm.triggerAtMs - SystemClock.elapsedRealtime() >= 300_000L
        )
    }

    @Test
    fun periodicCheck_whileDisplayOff_stopsWhenFeatureDisabled() {
        PreferenceManager.getInstance(fakeApplication).isAutoStartPeriodicEnabled = false
        shadowOf(powerManager).setIsInteractive(false)

        AutoStartAlarmReceiver().onReceive(fakeApplication, Intent(AutoStartReceiver.ACTION_PERIODIC_CHECK))

        assertNull(shadowOf(alarmManager).peekNextScheduledAlarm())
    }

    @Test
    fun accOn_isRecordedImmediately() {
        AutoStartReceiver().onReceive(fakeApplication, Intent("com.glsx.boot.ACCON"))

        val event = EventLog.events.value.first()
        assertEquals(EventCategory.CAR, event.category)
        assertEquals("Car switched on", event.title)
    }

    @Test
    fun accEvent_deliveredTwice_isHandledOnce() {
        assertFalse(AutoStartReceiver.isDuplicateAccEvent("com.glsx.boot.ACCON", now = 10_000L))
        assertTrue(AutoStartReceiver.isDuplicateAccEvent("com.glsx.boot.ACCON", now = 11_000L))
        // A different event or a later one is not a duplicate.
        assertFalse(AutoStartReceiver.isDuplicateAccEvent("com.glsx.boot.ACCOFF", now = 11_500L))
        assertFalse(AutoStartReceiver.isDuplicateAccEvent("com.glsx.boot.ACCON", now = 60_000L))
    }

    @Test
    fun preferenceManager_defaultPeriodicSettings_areCorrect() {
        val prefs = PreferenceManager(null)

        assertFalse(prefs.isAutoStartPeriodicEnabled)
        assertEquals(30, prefs.autoStartPeriodicIntervalSeconds)
        assertFalse(prefs.isKeepAliveDuringSleepRequested)
    }
}
