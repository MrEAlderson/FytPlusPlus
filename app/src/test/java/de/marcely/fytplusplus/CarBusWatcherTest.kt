package de.marcely.fytplusplus

import de.marcely.fytplusplus.canbus.tunnel.CarBusWatcher
import de.marcely.fytplusplus.canbus.tunnel.CarBusWatcher.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The frames are the ones of the car logs: 0x44D 55 02 = ring, 55 12 = ring + sleep indication. */
class CarBusWatcherTest {

    private val watcher = CarBusWatcher()

    private fun nm(opcode: Int, now: Long) = watcher.onFrame(0x44D, intArrayOf(0x55, opcode, 0, 0, 0, 0, 0xFF, 0xFF), now)
    private fun info(version: Int, now: Long) =
        watcher.onFrame(0x01D, intArrayOf(version and 0xFF, version shr 8, 0x0F, 0, 0, 0, 0, 0), now)

    @Test
    fun ringMessagesChangeNothing() {
        assertNull(nm(0x02, 0))
        assertNull(nm(0x02, 185))
        assertFalse(watcher.isSleepAnnounced)
    }

    @Test
    fun sleepIndication_announcesOnce_andTheAllClearEndsIt() {
        assertEquals(Event.SLEEP_ANNOUNCED, nm(0x12, 1_000))
        assertTrue(watcher.isSleepAnnounced)
        // The cluster repeats it every 185 ms while the sniffer passes on every frame.
        assertNull(nm(0x12, 1_185))
        assertNull(nm(0x12, 1_370))
        assertEquals(Event.SLEEP_CANCELLED, nm(0x02, 2_000))
        assertFalse(watcher.isSleepAnnounced)
        assertNull(nm(0x02, 2_185))
    }

    @Test
    fun sleepAcknowledge_countsAsSleep() {
        assertEquals(Event.SLEEP_ANNOUNCED, nm(0x22, 0))
    }

    @Test
    fun otherNodesAndShortFramesAreIgnored() {
        assertNull(watcher.onFrame(0x455, intArrayOf(0x4D, 0x12, 0, 0, 0, 0, 0xFF, 0xFF), 0))
        assertNull(watcher.onFrame(0x44D, intArrayOf(0x55), 0))
        assertNull(watcher.onFrame(0x44D, intArrayOf(), 0))
        assertFalse(watcher.isSleepAnnounced)
    }

    @Test
    fun theBusSleeping_keepsTheAnnouncement_untilItWakes() {
        nm(0x12, 0)
        // The box reports the bus down: still announced, nothing may be sent meanwhile.
        assertNull(watcher.onBusReady(isReady = false, wasReady = true))
        assertTrue(watcher.isSleepAnnounced)
        // Not even a long time later: the box says the bus is down.
        assertNull(watcher.onTick(10 * 60_000L, isBusReady = false))
        assertTrue(watcher.isSleepAnnounced)
        // The car wakes up.
        assertEquals(Event.SLEEP_CANCELLED, watcher.onBusReady(isReady = true, wasReady = false))
        assertFalse(watcher.isSleepAnnounced)
    }

    @Test
    fun anAnnouncementThatNoSleepFollowed_runsOut_andIsNotAnnouncedAgainByTheSameFrames() {
        nm(0x12, 0)
        assertNull(watcher.onTick(CarBusWatcher.SLEEP_HOLD_MS - 1, isBusReady = true))
        assertEquals(Event.SLEEP_CANCELLED, watcher.onTick(CarBusWatcher.SLEEP_HOLD_MS, isBusReady = true))
        // The cluster still sends the indication (its all-clear was lost): ignored, not a new announcement.
        assertNull(nm(0x12, CarBusWatcher.SLEEP_HOLD_MS + 100))
        assertFalse(watcher.isSleepAnnounced)
        // Any other message of the cluster ends the ignoring; a later sleep is announced again.
        assertNull(nm(0x02, CarBusWatcher.SLEEP_HOLD_MS + 300))
        assertEquals(Event.SLEEP_ANNOUNCED, nm(0x12, CarBusWatcher.SLEEP_HOLD_MS + 600))
    }

    @Test
    fun aWakeUp_clearsTheIgnoring() {
        nm(0x12, 0)
        watcher.onTick(CarBusWatcher.SLEEP_HOLD_MS, isBusReady = true)
        watcher.onBusReady(isReady = false, wasReady = true)
        watcher.onBusReady(isReady = true, wasReady = false)
        assertEquals(Event.SLEEP_ANNOUNCED, nm(0x12, 100_000))
    }

    @Test
    fun theFirstAnswerOfTheBox_changesNothing() {
        assertNull(watcher.onBusReady(isReady = true, wasReady = null))
        assertNull(watcher.onBusReady(isReady = false, wasReady = null))
        assertFalse(watcher.isSleepAnnounced)
    }

    @Test
    fun resetForgetsAnAnnouncement() {
        nm(0x12, 0)
        watcher.reset()
        assertFalse(watcher.isSleepAnnounced)
        // The box restarted while the cluster still says it: it is announced again.
        assertEquals(Event.SLEEP_ANNOUNCED, nm(0x12, 50))
    }

    @Test
    fun clusterVersion_isAHint_butTheStopMessageIsNot() {
        assertEquals(Event.CLUSTER_STARTED, info(0xEC58, 0))
        // Version 0, as at engine stop in the car logs.
        assertNull(info(0, 20_000))
        assertNull(watcher.onFrame(0x01D, intArrayOf(), 0))
    }

    @Test
    fun clusterVersion_isDebounced() {
        assertEquals(Event.CLUSTER_STARTED, info(0xEC58, 0))
        assertNull(info(0xEC58, 4_999))
        assertEquals(Event.CLUSTER_STARTED, info(0xEC58, 5_000))
    }

    @Test
    fun clusterVersion_isNotActedOnWhileTheBusGoesToSleep() {
        nm(0x12, 0)
        assertNull(info(0xEC58, 100))
    }

    @Test
    fun framesOfOtherIds_areIgnored() {
        assertNull(watcher.onFrame(0x56E, intArrayOf(15, 0, 0, 0, 0, 0, 0, 0), 0))
        assertNull(watcher.onFrame(0x169, intArrayOf(0x5F, 0, 0, 0, 0, 0, 0xC2, 0x0C), 0))
    }
}
