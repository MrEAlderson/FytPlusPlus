package de.marcely.fytplusplus

import de.marcely.fytplusplus.update.UpdateReceiver
import de.marcely.fytplusplus.util.PreferenceManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class UpdateReceiverTest {
    @Before
    fun reset() = PreferenceManager.resetForTesting()

    @Test
    fun onlyAnotherVersionCountsAsAnUpdate() {
        val prefs = PreferenceManager.getInstance(RuntimeEnvironment.getApplication())
        assertTrue(UpdateReceiver.noteVersion(prefs, "1.2"))
        assertFalse(UpdateReceiver.noteVersion(prefs, "1.2"))
        assertTrue(UpdateReceiver.noteVersion(prefs, "1.3"))
        assertFalse(UpdateReceiver.noteVersion(prefs, "1.3"))
    }
}
