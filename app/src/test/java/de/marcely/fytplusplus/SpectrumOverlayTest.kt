package de.marcely.fytplusplus

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import de.marcely.fytplusplus.ui.features.audio.SpectrumOverlay
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class SpectrumOverlayTest {

    @Test
    fun `the overlay opens, composes and closes, also a second time`() {
        repeat(2) {
            assertTrue(SpectrumOverlay.show(ApplicationProvider.getApplicationContext()))
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(SpectrumOverlay.isShown)

            SpectrumOverlay.close()
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(SpectrumOverlay.isShown)
        }
    }
}
