package de.marcely.fytplusplus

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import de.marcely.fytplusplus.shell.CommandResult
import de.marcely.fytplusplus.ui.features.easyroot.BootImages
import de.marcely.fytplusplus.ui.features.easyroot.BootImages.FlashState
import de.marcely.fytplusplus.ui.features.easyroot.BootloopGuard
import de.marcely.fytplusplus.ui.features.easyroot.BootloopGuard.State
import de.marcely.fytplusplus.ui.features.easyroot.EasyRoot
import de.marcely.fytplusplus.ui.features.easyroot.EasyRootUiState
import de.marcely.fytplusplus.ui.features.easyroot.EasyRootViewModel
import de.marcely.fytplusplus.util.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** What the protection says about itself, and that switching it off is checked. */
@RunWith(AndroidJUnit4::class)
class BootloopGuardTest {
    private fun status(state: String, now: String = "b1", alive: Boolean = false) =
        (if (alive) "alive=1\n" else "") + "now=$now\nboot=b1\npid=7\nstate=$state\n"

    @Test
    fun onlyARunningWatcher_countsAsRunning() {
        assertEquals(State.RUNNING, BootloopGuard.parseState(status("armed", alive = true)))
        assertEquals(State.NOT_RUNNING, BootloopGuard.parseState(status("armed")))
        // From before the reboot; the process ID may belong to anything by now.
        assertEquals(State.NOT_RUNNING, BootloopGuard.parseState(status("armed", now = "b2", alive = true)))
    }

    @Test
    fun installed_waitsForTheReboot() {
        assertEquals(State.PENDING, BootloopGuard.parseState(status("installed")))
        assertEquals(State.NOT_RUNNING, BootloopGuard.parseState(status("installed", now = "b2")))
    }

    @Test
    fun switchedOffOrMissing_isOff() {
        assertEquals(State.OFF, BootloopGuard.parseState(status("disarmed")))
        assertEquals(State.OFF, BootloopGuard.parseState("now=b1\n"))
        assertEquals(State.OFF, BootloopGuard.parseState(""))
    }

    private class Shell(val answer: (String) -> CommandResult) {
        val commands = mutableListOf<String>()
        private val run = { cmd: String, _: Long -> commands += cmd; answer(cmd) }
        val guard = BootloopGuard(BootImages(run), run)
    }

    private val nothing = CommandResult(1)

    @Test
    fun remove_neverStopsItsOwnShell() {
        val shell = Shell { if (it.startsWith("pgrep")) nothing else CommandResult(0) }
        assertNull(shell.guard.remove())
        val kills = shell.commands.filter { "pkill" in it }
        assertEquals(2, kills.size)
        kills.forEach { cmd ->
            val pattern = Regex(cmd.substringAfter('\'').substringBefore('\''))
            assertFalse(cmd, pattern.containsMatchIn(cmd))
        }
        assertTrue(Regex("otaguard[.]sh").containsMatchIn("sh /data/adb/modules/fytplusplus_otaguard/otaguard.sh"))
    }

    @Test
    fun remove_reportsWhatIsLeft() {
        assertNotNull("still running", Shell { if (it.startsWith("pgrep")) CommandResult(0, "123") else CommandResult(0) }.guard.remove())
        assertNotNull("files", Shell { if (it.startsWith("pgrep") || it.startsWith("[ ! -e")) nothing else CommandResult(0) }.guard.remove())
        assertNotNull("no connection", Shell { CommandResult(-1) }.guard.remove())
    }

    /** The watcher writes boot from the files that would be deleted. */
    @Test
    fun remove_whileBootIsWritten_touchesNothing() {
        val shell = Shell { if ("flock" in it) CommandResult(75) else CommandResult(0) }
        assertEquals(str(R.string.easy_root_flash_running), shell.guard.remove())
        assertFalse(shell.commands.any { "pkill" in it })
        // Never without the lock.
        shell.commands.filter { "rm -rf" in it }.forEach { assertTrue(it, it.indexOf("flock -n 9 ||") in 0 until it.indexOf("rm -rf")) }
    }

    @Test
    fun install_withoutABackup_changesNothing() {
        val shell = Shell { CommandResult(0) }
        assertNotNull(shell.guard.install { ByteArray(0) })
        assertFalse(shell.commands.any { "rm -rf" in it || "pkill" in it })
    }

    /** The operation belongs to the process: a second page neither starts another nor misses its end. */
    @Test
    fun secondOperation_isNotStarted() {
        val vm = EasyRootViewModel(ApplicationProvider.getApplicationContext())
        val hold = CountDownLatch(1)
        EasyRootViewModel.operate("first") { hold.await(10, TimeUnit.SECONDS); throw IllegalStateException("broken") }
        var wasRun = false
        EasyRootViewModel.operate("second") { wasRun = true; throw IllegalStateException("second") }
        assertEquals("first", vm.uiState.value.step)
        hold.countDown()
        val end = System.nanoTime() + 10_000_000_000L
        while (vm.uiState.value.step != null && System.nanoTime() < end) Thread.sleep(10)
        // Also after an exception it is over, and says why.
        assertNull(vm.uiState.value.step)
        assertEquals("broken", vm.uiState.value.errorMessage)
        assertFalse(wasRun)
    }

    /** Otherwise the page would stay locked, with the restore, until the app is restarted. */
    @Test
    fun operation_isOverAfterAnError() {
        val vm = EasyRootViewModel(ApplicationProvider.getApplicationContext())
        EasyRootViewModel.operate("memory", failed = { copy(protectionMessage = it) }) { throw OutOfMemoryError("internal") }
        val end = System.nanoTime() + 10_000_000_000L
        while (vm.uiState.value.step != null && System.nanoTime() < end) Thread.sleep(10)
        assertNull(vm.uiState.value.step)
        assertEquals(str(R.string.easy_root_didnt_work_2), vm.uiState.value.protectionMessage)
    }

    @Test
    fun rooting_isOnlyOfferedOnTheKnownPlatform() {
        assertTrue(EasyRoot.isSupported("uis7870sc_2h10", "33"))
        assertFalse("older", EasyRoot.isSupported("uis7870sc_2h10", "29"))
        assertFalse("newer", EasyRoot.isSupported("uis7870sc_2h10", "34"))
        assertFalse("other chip", EasyRoot.isSupported("ums512_1h10", "33"))
        // What a failed read looks like.
        assertFalse(EasyRoot.isSupported("", "33"))
        assertFalse(EasyRoot.isSupported("uis7870sc_2h10", ""))
    }

    @Test
    fun reboot_isOnlyRefusedWhileBootIsAtRisk() {
        fun problem(state: FlashState) = EasyRoot.rebootProblem(BootImages.Flash("a", BootImages.FlashKind.ROOT, state))
        assertEquals(str(R.string.easy_root_flash_damaged), problem(FlashState.DAMAGED))
        assertEquals(str(R.string.easy_root_flash_running), problem(FlashState.RUNNING))
        listOf(FlashState.DONE, FlashState.REFUSED, FlashState.REVERTED).forEach { assertNull(it.name, problem(it)) }
        assertNull(EasyRoot.rebootProblem(null))
    }

    @Test
    fun restoreAfterRoot_neverLeavesAWrongRebootPrompt() {
        val flashed = EasyRootUiState(needsReboot = true, successMessage = "flashed")

        val damaged = flashed.afterRestore("damaged", "damaged")
        assertEquals("damaged", damaged.rebootProblem)
        assertNull("shown only once", damaged.restoreMessage)

        // Nothing was written: the root still waits for its reboot.
        val refused = flashed.afterRestore("refused", null)
        assertTrue(refused.needsReboot)
        assertNull(refused.rebootProblem)
        assertEquals("flashed", refused.successMessage)
        assertEquals("refused", refused.restoreMessage)

        val restored = damaged.afterRestore(null, null)
        assertTrue(restored.needsReboot)
        assertNull(restored.rebootProblem)
        assertNull(restored.successMessage)
    }
}
