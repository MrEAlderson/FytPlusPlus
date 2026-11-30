package de.marcely.fytplusplus

import de.marcely.fytplusplus.ui.autostart.AppHealth
import de.marcely.fytplusplus.ui.autostart.AppHealth.ProcessSnapshot
import de.marcely.fytplusplus.ui.autostart.AppHealth.Record
import de.marcely.fytplusplus.ui.autostart.LaunchReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppHealthTest {
    private val boot = 7
    private val record = Record(boot, "100:5000")

    private fun evaluate(snapshot: ProcessSnapshot?, record: Record?, isInFront: Boolean = false) =
        AppHealth.evaluate(snapshot, record, boot) { isInFront }

    private fun stat(pid: Int, name: String, state: String, start: Long) =
        "$pid ($name) $state 800 800 0 0 -1 0 0 0 0 0 1 2 0 0 10 -10 30 0 $start 123 456"

    @Test
    fun parseSnapshot_readsStartTimeAndAdj() {
        val output = "pid 4321\n${stat(4321, "e.blitzer (x) y", "S", 987654)}\n200\n"
        assertEquals(ProcessSnapshot("4321:987654", 200), AppHealth.parseSnapshot(output))
    }

    @Test
    fun parseSnapshot_handlesMissingProcessZombieAndUnreadableDetails() {
        assertNull(AppHealth.parseSnapshot(""))
        assertNull(AppHealth.parseSnapshot("pid 5\n${stat(5, "x", "Z", 1)}\n0"))
        assertEquals(ProcessSnapshot(null, null), AppHealth.parseSnapshot("pid 5\n"))
        assertEquals(ProcessSnapshot("5:77", null), AppHealth.parseSnapshot("pid 5\n${stat(5, "x", "S", 77)}"))
    }

    @Test
    fun snapshotCommand_rejectsUnsafeNames() {
        assertNull(AppHealth.snapshotCommand("com.x; reboot"))
        assertTrue(AppHealth.snapshotCommand("com.x")!!.contains("pidof com.x"))
    }

    @Test
    fun missingProcess_isLaunched() {
        assertEquals(LaunchReason.NOT_RUNNING, evaluate(null, null).launch)
        assertEquals(LaunchReason.KILLED, evaluate(null, record).launch)
        // After a reboot it simply has not been started yet.
        assertEquals(LaunchReason.NOT_RUNNING, evaluate(null, record.copy(boot = boot - 1)).launch)
    }

    @Test
    fun knownProcess_isLeftAlone_evenWhenCached() {
        assertNull(evaluate(ProcessSnapshot("100:5000", 950), record).launch)
    }

    @Test
    fun processBroughtBackAfterKill_isRelaunched() {
        assertEquals(LaunchReason.RESTARTED, evaluate(ProcessSnapshot("222:9000", 950), record).launch)
        // Also if a sticky service came back with it, and if the pid was reused.
        assertEquals(LaunchReason.RESTARTED, evaluate(ProcessSnapshot("222:9000", 200), record).launch)
        assertEquals(LaunchReason.RESTARTED, evaluate(ProcessSnapshot("100:9000", 950), record).launch)
    }

    @Test
    fun reopenedByUser_isTrusted() {
        val verdict = evaluate(ProcessSnapshot("222:9000", 0), record, isInFront = true)
        assertNull(verdict.launch)
        assertEquals("222:9000", verdict.record?.token)
    }

    @Test
    fun brieflyImportantProcess_isJudgedLater_withoutForgettingTheKill() {
        val verdict = evaluate(ProcessSnapshot("222:9000", 0), record)
        assertNull(verdict.launch)
        assertTrue(verdict.isUndecided)
        assertEquals(record, verdict.record)
    }

    @Test
    fun unknownProcess_dependsOnWhatItDoes() {
        assertEquals(LaunchReason.IDLE, evaluate(ProcessSnapshot("1:1", 950), null).launch)
        val working = evaluate(ProcessSnapshot("1:1", 200), null)
        assertNull(working.launch)
        assertTrue(working.record!!.hadBackgroundWork)
    }

    @Test
    fun lostOverlay_isRelaunchedOnceAfterTwoChecks() {
        val gone = ProcessSnapshot("100:5000", 950)
        val working = evaluate(ProcessSnapshot("100:5000", 200), record).record
        val first = evaluate(gone, working)
        assertNull(first.launch)
        val second = evaluate(gone, first.record)
        assertEquals(LaunchReason.WORK_STOPPED, second.launch)

        val after = AppHealth.recordAfterLaunch(gone, second.record, LaunchReason.WORK_STOPPED, boot)
        val again = after!!.copy(hadBackgroundWork = true, lostChecks = 5)
        assertNull(evaluate(gone, again).launch)
    }

    @Test
    fun lostOverlay_thatComesBack_isNotRelaunched() {
        val working = record.copy(hadBackgroundWork = true, lostChecks = 1)
        val verdict = evaluate(ProcessSnapshot("100:5000", 200), working)
        assertNull(verdict.launch)
        assertEquals(0, verdict.record!!.lostChecks)
    }

    @Test
    fun afterRelaunch_newProcessIsTrustedWithoutLoop() {
        val now = ProcessSnapshot("333:1", 950)
        val after = AppHealth.recordAfterLaunch(now, record, LaunchReason.RESTARTED, boot)
        assertNull(evaluate(now, after).launch)
        assertFalse(after!!.relaunchedForLoss)
        assertNull(AppHealth.recordAfterLaunch(null, record, LaunchReason.KILLED, boot))
    }

    @Test
    fun records_surviveSerialization() {
        val records = mapOf("com.a" to record, "com.b" to Record(1, "9:9", true, 1, true))
        assertEquals(records, AppHealth.parseRecords(AppHealth.serializeRecords(records)))
        assertTrue(AppHealth.parseRecords("garbage").isEmpty())
    }
}
