package de.marcely.fytplusplus

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import de.marcely.fytplusplus.util.KeepAliveListener
import de.marcely.fytplusplus.util.SleepProtection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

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
    fun `only one method is active at a time`() {
        SleepProtection.LISTENER.apply(app)
        assertFalse(isSpared())
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, listenerState())

        SleepProtection.KEYBOARD.apply(app)
        assertTrue(isSpared())
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, listenerState())
    }
}
