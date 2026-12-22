package de.marcely.fytplusplus

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.topjohnwu.superuser.Shell
import de.marcely.fytplusplus.shell.RootImpl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Needs a rooted device that allows FYT++ root access; skipped elsewhere. */
@RunWith(AndroidJUnit4::class)
class RootShellTest {
    private val root = RootImpl()

    @Before
    fun requireRoot() = assumeTrue(root.checkPermission())

    @Test
    fun hangingCommand_doesNotBlockTheNextOne() {
        val hung = root.execute("sleep 40", timeoutMs = 1_000)
        assertTrue(hung.isTimedOut)

        val start = SystemClock.elapsedRealtime()
        val next = root.execute("echo works")
        assertEquals("works", next.stdout)
        assertTrue("took too long", SystemClock.elapsedRealtime() - start < 5_000)
    }

    @Test
    fun commandsWaitingBehindAHangingOne_allRunOnce() {
        val file = "/data/local/tmp/fytpp_root_shell_test"
        root.execute("rm -f $file")
        val pool = Executors.newFixedThreadPool(6)
        try {
            val hung = pool.submit(Callable { root.execute("sleep 40", timeoutMs = 2_000) })
            Thread.sleep(300)
            val waiting = (1..5).map { pool.submit(Callable { root.execute("echo $it >> $file; echo $it") }) }
            assertTrue(hung.get().isTimedOut)
            assertEquals((1..5).map { "$it" }, waiting.map { it.get().stdout })
            assertEquals("5", root.execute("wc -l < $file").stdout.trim())
        } finally {
            pool.shutdownNow()
            root.execute("rm -f $file")
        }
    }

    @Test
    fun deadShell_isReplacedAndTheCommandRuns() {
        root.execute("echo warm up")
        val before = Shell.getCachedShell()
        // As if su had been stopped while nothing ran.
        root.execute("kill -9 $$ &")
        root.execute("exit")
        Thread.sleep(300)
        assertEquals("alive", root.execute("echo alive").stdout)
        assertNotSame(before, Shell.getCachedShell())
    }

    @Test
    fun isolatedCommand_leavesTheSharedShellAlone() {
        root.execute("echo warm up")
        val shared = Shell.getCachedShell()

        assertTrue(root.execute("echo \"never closed", timeoutMs = 1_500, isolated = true).isTimedOut)
        assertEquals("own", root.execute("echo own", isolated = true).stdout)
        assertFalse(root.execute("exit 3", isolated = true).isSuccess)

        assertEquals("shared", root.execute("echo shared").stdout)
        assertTrue(shared === Shell.getCachedShell())
    }

    @Test
    fun exitCodeAndOutput_areReported() {
        val result = root.execute("echo a; echo b; (exit 7)")
        assertEquals(7, result.exitCode)
        assertEquals("a\nb", result.stdout)
        assertFalse(result.isTimedOut)
    }
}
