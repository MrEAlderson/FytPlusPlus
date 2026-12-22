package de.marcely.fytplusplus

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import de.marcely.fytplusplus.canbus.tunnel.CanboxActivity
import de.marcely.fytplusplus.ui.canbus.CanbusLogger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The log in memory: bounded, complete, and shown a moment later. */
@RunWith(RobolectricTestRunner::class)
class CanbusLoggerLogTest {
    @Before
    fun setUp() {
        CanbusLogger.clear()
        CanbusLogger.attach(ApplicationProvider.getApplicationContext<Application>())
    }

    @After
    fun tearDown() {
        CanbusLogger.detach()
        CanbusLogger.clear()
    }

    @Test
    fun keepsTheNewestEntries_andPublishesThem() {
        val total = CanbusLogger.MAX_ENTRIES + 1_000
        repeat(total) { CanboxActivity.note("note $it") }
        val log = CanbusLogger.currentEntries()
        assertEquals(CanbusLogger.MAX_ENTRIES, log.size)
        assertEquals("FYT++: note ${total - 1}", log.last().decoded.title)
        assertEquals("FYT++: note 1000", log.first().decoded.title)

        val deadline = System.nanoTime() + 5_000_000_000
        while (CanbusLogger.entries.value.lastOrNull()?.id != log.last().id) {
            assertTrue("not published", System.nanoTime() < deadline)
            Thread.sleep(10)
        }
        assertEquals(log.map { it.id }, CanbusLogger.entries.value.map { it.id })

        CanbusLogger.clear()
        assertTrue(CanbusLogger.entries.value.isEmpty())
        assertTrue(CanbusLogger.currentEntries().isEmpty())
    }
}
