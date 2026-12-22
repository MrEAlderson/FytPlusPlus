package de.marcely.fytplusplus.privacy.gnss

import android.util.Log
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Answers the GNSS assistance daemon in place of its provider, on 127.0.0.1 only.
 *
 * The daemon posts its request to port 80; a firewall rule sends that connection here. The reply
 * looks like the provider's: `HTTP/1.1 200 OK`, a Date header (the daemon reads it), the body
 * length, and RTCM 3 frames. The daemon gives up after 100 ms, so the reply comes from memory
 * at once; with nothing to send it gets a 503 and asks again a second later.
 */
class AgnssServer(
    private val provider: (nowMillis: Long) -> AssistanceData?,
    /** Called after each answered request, once [lastRequest] has it. */
    private val onRequest: () -> Unit = {}
) {

    /** What the last request got; read by the status. */
    data class Served(
        val atMillis: Long,
        /** Satellites sent, 0 if the request was refused. */
        val satellites: Int,
        val bytes: Int,
        val satellitesBySystem: Map<Char, Int> = emptyMap()
    )

    @Volatile var port: Int = 0
        private set

    @Volatile var lastRequest: Served? = null
        private set

    /** The last request that got data. */
    @Volatile var lastServed: Served? = null
        private set

    val requestCount = AtomicInteger()

    @Volatile private var socket: ServerSocket? = null
    private val workers = Executors.newFixedThreadPool(2) { Thread(it, "agnss-server").apply { isDaemon = true } }

    val isRunning: Boolean get() = socket?.isClosed == false

    /** Binds the first free port of [ports]. Returns the bound port, or 0 if none was free. */
    @Synchronized
    fun start(ports: Iterable<Int>): Int {
        socket?.takeIf { !it.isClosed }?.let { return it.localPort }
        for (candidate in ports) {
            try {
                val server = ServerSocket(candidate, 8, InetAddress.getByName("127.0.0.1"))
                socket = server
                port = candidate
                Thread({ acceptLoop(server) }, "agnss-accept").apply { isDaemon = true }.start()
                Log.i(TAG, "Listening on 127.0.0.1:$candidate")
                return candidate
            } catch (_: IOException) {
                // in use: try the next one
            }
        }
        return 0
    }

    @Synchronized
    fun stop() {
        try {
            socket?.close()
        } catch (_: IOException) {
        }
        socket = null
    }

    private fun acceptLoop(server: ServerSocket) {
        try {
            acceptUntilClosed(server)
        } finally {
            // However it ended: [isRunning] has to tell, so that the watchdog starts it again.
            try {
                server.close()
            } catch (_: IOException) {
            }
        }
    }

    private fun acceptUntilClosed(server: ServerSocket) {
        while (!server.isClosed) {
            val client = try {
                server.accept()
            } catch (_: SocketException) {
                break
            } catch (e: IOException) {
                Log.w(TAG, "accept failed", e)
                continue
            }
            try {
                workers.execute { handle(client) }
            } catch (_: RuntimeException) {
                client.close()
            }
        }
    }

    private fun handle(client: Socket) {
        client.use { socket ->
            try {
                socket.soTimeout = 2_000
                if (!readRequest(socket.getInputStream())) return
                requestCount.incrementAndGet()
                val now = System.currentTimeMillis()
                val data = try {
                    provider(now)
                } catch (e: RuntimeException) {
                    Log.w(TAG, "No data", e)
                    null
                }
                val out = socket.getOutputStream()
                if (data == null || data.isEmpty) {
                    out.write(header(503, "Service Unavailable", 0, now))
                    lastRequest = Served(now, 0, 0)
                } else {
                    out.write(header(200, "OK", data.payload.size, now) + data.payload)
                    val served = Served(now, data.satelliteCount, data.payload.size, data.satellites)
                    lastRequest = served
                    lastServed = served
                }
                out.flush()
                onRequest()
            } catch (e: IOException) {
                Log.d(TAG, "Request failed: ${e.message}")
            }
        }
    }

    companion object {
        private const val TAG = "AgnssServer"

        /** Reads the request's header and body (the body isn't needed). False if it isn't HTTP. */
        internal fun readRequest(input: InputStream): Boolean {
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) {
                val c = input.read()
                if (c < 0 || head.length > 8_192) return false
                head.append(c.toChar())
            }
            val lines = head.split("\r\n")
            if (!lines.first().startsWith("POST ") && !lines.first().startsWith("GET ")) return false
            val length = lines.firstOrNull { it.startsWith("content-length:", ignoreCase = true) }
                ?.substringAfter(':')?.trim()?.toIntOrNull() ?: 0
            var remaining = length.coerceIn(0, 65_536)
            val skip = ByteArray(1024)
            while (remaining > 0) {
                val n = input.read(skip, 0, minOf(skip.size, remaining))
                if (n < 0) break
                remaining -= n
            }
            return true
        }

        /** The provider's header layout, with the Date the daemon reads. */
        internal fun header(code: Int, reason: String, length: Int, nowMillis: Long): ByteArray {
            val date = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date(nowMillis))
            return ("HTTP/1.1 $code $reason\r\n" +
                "Date: $date\r\n" +
                "Content-Type: application/octet-stream\r\n" +
                "Content-Length: $length\r\n" +
                "Connection: close\r\n\r\n").toByteArray(Charsets.US_ASCII)
        }
    }
}
