package de.marcely.fytplusplus

import de.marcely.fytplusplus.shell.AdbImpl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** [AdbImpl] against a stand-in for adbd. */
@RunWith(RobolectricTestRunner::class)
class AdbShellTest {
    private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
    private val adb = AdbImpl("127.0.0.1", server.localPort)

    @After
    fun tearDown() = server.close()

    private fun send(out: OutputStream, command: Int, payload: ByteArray = ByteArray(0)) {
        val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(command).putInt(1).putInt(1).putInt(payload.size).putInt(0).putInt(command.inv())
        out.write(header.array() + payload)
        out.flush()
    }

    private fun skipMessage(input: DataInputStream) {
        val header = ByteArray(24).also(input::readFully)
        input.readFully(ByteArray(ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).getInt(12)))
    }

    /** Accepts one shell command and answers it with [answer]. */
    private fun serve(answer: (OutputStream) -> Unit) = thread(isDaemon = true) {
        server.accept().use { client ->
            val input = DataInputStream(client.getInputStream())
            skipMessage(input)
            send(client.getOutputStream(), CNXN)
            skipMessage(input)
            try {
                answer(client.getOutputStream())
                // Like adbd, leave hanging up to the client: closing with its acknowledgements still
                // unread would reset the connection and take the answer with it.
                while (input.read() >= 0) Unit
            } catch (_: Exception) {
                // The other side hung up.
            }
        }
    }

    @Test
    fun outputAndExitCode_areRead() {
        serve { out ->
            send(out, WRTE, "hello\n".toByteArray())
            send(out, WRTE, "__FYT_EXIT__:3\n".toByteArray())
            send(out, CLSE)
        }
        val result = adb.execute("x", timeoutMs = 5_000)
        assertEquals("hello", result.stdout)
        assertEquals(3, result.exitCode)
        assertFalse(result.isTimedOut)
    }

    @Test
    fun silentCommand_timesOutOnTime() {
        serve { Thread.sleep(10_000) }
        assertTimesOut()
    }

    /** Output now and then must not start the time over. */
    @Test
    fun chattyCommand_timesOutOnTime() {
        serve { out -> while (true) { send(out, WRTE, "x".toByteArray()); Thread.sleep(100) } }
        assertTimesOut()
    }

    private fun assertTimesOut() {
        val start = System.nanoTime()
        val result = adb.execute("x", timeoutMs = 700)
        val took = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        assertTrue(result.isTimedOut)
        assertFalse(result.isSuccess)
        assertTrue("took $took ms", took in 600..3_000)
    }

    private companion object {
        const val CNXN = 0x4e584e43
        const val WRTE = 0x45545257
        const val CLSE = 0x45534c43
    }
}
