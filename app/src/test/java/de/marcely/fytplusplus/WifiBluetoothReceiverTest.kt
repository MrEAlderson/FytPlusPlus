package de.marcely.fytplusplus

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import de.marcely.fytplusplus.ui.autostart.AutoStartReceiver
import de.marcely.fytplusplus.ui.features.wifi.WifiBluetoothReceiver
import de.marcely.fytplusplus.ui.features.wifi.WifiFastConnect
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
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
class WifiBluetoothReceiverTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val powerManager get() = app.getSystemService(Context.POWER_SERVICE) as PowerManager

    @Before
    fun setUp() {
        PreferenceManager.resetForTesting()
        DeviceState.resetForTesting()
        AutoStartReceiver.resetForTesting()
        WifiBluetoothReceiver.resetForTesting()
        shadowOf(powerManager).setIsInteractive(true)
    }

    @After
    fun tearDown() {
        DeviceState.resetForTesting()
    }

    private fun enableFeature(ssid: String = "MyHotspot") {
        val prefs = PreferenceManager.getInstance(app)
        prefs.isWifiWithBluetoothEnabled = true
        prefs.wifiWithBluetoothSsids = listOf(ssid)
    }

    @Test
    fun actionConstant_isCorrect() {
        assertEquals("com.fyt.launcher.systemui.bt", WifiBluetoothReceiver.ACTION_FYT_BT)
    }

    @Test
    fun runtimeReceiver_isRegisteredOnceAndExportedForSystemUi() {
        WifiBluetoothReceiver.registerRuntimeReceiver(app)
        WifiBluetoothReceiver.registerRuntimeReceiver(app)

        // The manifest entry shows up too; only runtime registrations use a plain instance and flags.
        val runtime = shadowOf(app).registeredReceivers.filter {
            it.broadcastReceiver is WifiBluetoothReceiver &&
                it.intentFilter.hasAction(WifiBluetoothReceiver.ACTION_FYT_BT) &&
                it.flags and Context.RECEIVER_EXPORTED != 0
        }
        assertEquals(1, runtime.size)
    }

    @Test
    fun singleSsidOfOlderVersions_isTakenOverUntilTheListIsSaved() {
        app.getSharedPreferences("fyt_plus_plus_prefs", Context.MODE_PRIVATE)
            .edit().putString("wifi_with_bluetooth_ssid", "OldHotspot").commit()
        val prefs = PreferenceManager.getInstance(app)
        assertEquals(listOf("OldHotspot"), prefs.wifiWithBluetoothSsids)

        // Removing it must not bring the old value back.
        prefs.wifiWithBluetoothSsids = emptyList()
        assertEquals(emptyList<String>(), prefs.wifiWithBluetoothSsids)
    }

    @Test
    fun fastConnect_doesNotStartWhenFeatureDisabledOrNoSsid() {
        assertNull(WifiFastConnect.start(app, WifiFastConnect.Trigger.BLUETOOTH))
        enableFeature(ssid = "   ")
        assertNull(WifiFastConnect.start(app, WifiFastConnect.Trigger.BLUETOOTH))
    }

    @Test
    fun fastConnect_doesNotStartWithDisplayOff() {
        enableFeature()
        shadowOf(powerManager).setIsInteractive(false)
        // Car off: never switch Wi-Fi on or scan (car battery).
        assertNull(WifiFastConnect.start(app, WifiFastConnect.Trigger.BLUETOOTH))
    }

    @Test
    fun fastConnect_doesNotStartAfterAccOffEvenWithDisplayStillOn() {
        enableFeature()
        // The phone drops Bluetooth while the car is being switched off; the panel may still be on.
        AutoStartReceiver().onReceive(app, Intent(AutoStartReceiver.ACTION_ACC_OFF))
        assertTrue(DeviceState.isAccOff())
        assertNull(WifiFastConnect.start(app, WifiFastConnect.Trigger.BLUETOOTH))
    }

    @Test
    fun accOff_isClearedByAccOn() {
        DeviceState.onAccOff()
        assertFalse(DeviceState.isCarOn(app))
        DeviceState.onAccOn()
        assertTrue(DeviceState.isCarOn(app))
    }

    @Test
    fun accOff_expiresIfAccOnIsNeverDelivered() {
        DeviceState.onAccOff()
        ShadowSystemClock.advanceBy(Duration.ofMinutes(16))
        // A missed ACC ON broadcast must not disable the features for good.
        assertFalse(DeviceState.isAccOff())
    }

    @Test
    fun receiver_ignoresEventWhileCarIsOff() {
        enableFeature()
        shadowOf(powerManager).setIsInteractive(false)
        WifiBluetoothReceiver().onReceive(app, Intent(WifiBluetoothReceiver.ACTION_FYT_BT).putExtra("state", 2))
        assertNull(PreferenceManager.getInstance(app).wifiFastConnectLastStatus)
    }

    @Test
    fun onlyAnExplicitBtVisibleFalse_isADisconnect() {
        fun event() = Intent(WifiBluetoothReceiver.ACTION_FYT_BT)

        assertTrue(WifiBluetoothReceiver.isDisconnect(event().putExtra("BT_Visible", false)))
        assertFalse(WifiBluetoothReceiver.isDisconnect(event().putExtra("BT_Visible", true)))
        // Without the extra the event is handled as before.
        assertFalse(WifiBluetoothReceiver.isDisconnect(event()))
        // BT_Voice_Visible says nothing about the connection.
        assertFalse(WifiBluetoothReceiver.isDisconnect(event().putExtra("BT_Voice_Visible", false)))
    }

    @Test
    fun describeExtras_listsKeysForDeviceDiagnostics() {
        val intent = Intent(WifiBluetoothReceiver.ACTION_FYT_BT)
            .putExtra("state", 2)
            .putExtra("address", "00:11:22:33:44:55")
        assertEquals("{address=00:11:22:33:44:55, state=2}", WifiBluetoothReceiver.describeExtras(intent))
        assertEquals("no extras", WifiBluetoothReceiver.describeExtras(Intent(WifiBluetoothReceiver.ACTION_FYT_BT)))
    }
}
