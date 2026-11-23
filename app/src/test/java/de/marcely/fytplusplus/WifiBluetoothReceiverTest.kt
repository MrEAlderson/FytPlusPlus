package de.marcely.fytplusplus

import de.marcely.fytplusplus.ui.misc.WifiBluetoothReceiver
import org.junit.Assert.assertEquals
import org.junit.Test

class WifiBluetoothReceiverTest {

    @Test
    fun wifiBluetoothReceiver_actionConstant_isCorrect() {
        assertEquals("com.fyt.launcher.systemui.bt", WifiBluetoothReceiver.ACTION_FYT_BT)
    }
}
