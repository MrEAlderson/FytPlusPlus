package de.marcely.fytplusplus

import android.app.Application
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import de.marcely.fytplusplus.util.KeepAliveListener
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.SleepProtection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class SleepKillExemptionTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    /** The query FYT's sleep cleanup uses to decide whom to spare. */
    private fun isSpared() = app.packageManager
        .queryIntentServices(Intent("android.view.InputMethod"), PackageManager.GET_SERVICES)
        .any { it.serviceInfo.packageName == app.packageName }

    private fun listenerState() = app.packageManager.getComponentEnabledSetting(
        ComponentName(app, KeepAliveListener::class.java)
    )

    @Test
    fun `is found by the firmware's input method query by default`() {
        assertTrue(isSpared())
    }

    @Test
    fun `the listener is the default`() {
        PreferenceManager.resetForTesting()
        assertEquals(SleepProtection.LISTENER, PreferenceManager.getInstance(app).sleepProtection)
    }

    @Test
    fun `without its access the listener leaves the keyboard service in place`() {
        assertFalse(SleepProtection.LISTENER.apply(app))
        assertTrue(isSpared())
        assertEquals(SleepProtection.KEYBOARD, SleepProtection.active(app))
    }

    @Test
    fun `only one method is active at a time`() {
        shadowOf(app.getSystemService(NotificationManager::class.java))
            .setNotificationListenerAccessGranted(ComponentName(app, KeepAliveListener::class.java), true)
        assertTrue(SleepProtection.LISTENER.apply(app))
        assertEquals(SleepProtection.LISTENER, SleepProtection.active(app))
        assertFalse(isSpared())
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, listenerState())

        SleepProtection.KEYBOARD.apply(app)
        assertTrue(isSpared())
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, listenerState())
    }

    private fun setListenerAccess(isGranted: Boolean) = shadowOf(app.getSystemService(NotificationManager::class.java))
        .setNotificationListenerAccessGranted(ComponentName(app, KeepAliveListener::class.java), isGranted)

    @Test
    fun `the keyboard service stands in when the notification access is taken away`() {
        PreferenceManager.resetForTesting()
        setListenerAccess(true)
        SleepProtection.ensure(app, hasAccess = true)
        assertEquals(SleepProtection.LISTENER, SleepProtection.active(app))

        setListenerAccess(false)
        assertNull(SleepProtection.active(app))
        SleepProtection.ensure(app, hasAccess = false)
        assertEquals(SleepProtection.KEYBOARD, SleepProtection.active(app))
        assertTrue(isSpared())

        // Access is back.
        setListenerAccess(true)
        SleepProtection.ensure(app, hasAccess = true)
        assertEquals(SleepProtection.LISTENER, SleepProtection.active(app))
    }

    @Test
    fun `a choice made during the wait for access is kept`() {
        PreferenceManager.resetForTesting()
        setListenerAccess(true)
        PreferenceManager.getInstance(app).sleepProtection = SleepProtection.KEYBOARD
        SleepProtection.applyChosen(app)

        SleepProtection.ensure(app, hasAccess = true)
        assertEquals(SleepProtection.KEYBOARD, SleepProtection.active(app))
        assertTrue(isSpared())
    }

    @Test
    fun `switching from many threads never leaves nothing active`() {
        PreferenceManager.resetForTesting()
        setListenerAccess(true)
        val prefs = PreferenceManager.getInstance(app)
        List(8) { i ->
            Thread {
                repeat(20) {
                    prefs.sleepProtection = SleepProtection.entries[(i + it) % 2]
                    SleepProtection.applyChosen(app)
                }
            }.apply { start() }
        }.forEach { it.join() }

        SleepProtection.applyChosen(app)
        assertEquals(prefs.sleepProtection, SleepProtection.active(app))
    }
}
