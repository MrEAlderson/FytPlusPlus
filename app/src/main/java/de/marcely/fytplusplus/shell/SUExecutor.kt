package de.marcely.fytplusplus.shell

import android.content.Context
import android.content.pm.PackageManager
import com.topjohnwu.superuser.Shell
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.AppScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/** Upper bound for a single shell command in any access mode. */
internal const val COMMAND_TIMEOUT_MS = 30_000L

/**
 * Access execution modes supported by FYT++.
 */
enum class AccessMode {
    ROOT,
    SHIZUKU,
    ADB
}

/**
 * Status of an access execution mode.
 */
enum class AccessStatus {
    GRANTED,
    DENIED,
    DISCONNECTED,
    NOT_CONFIGURED,
    NOT_AVAILABLE,
    CHECKING
}

/**
 * Result of a shell command execution.
 */
data class CommandResult(
    val exitCode: Int,
    val stdout: String = "",
    val stderr: String = ""
) {
    val isSuccess: Boolean get() = exitCode == 0
}

/**
 * Interface for shell execution implementations.
 */
interface SUImplementation {
    fun checkPermission(): Boolean
    fun runShell(cmd: String, asRootUser: Boolean = false): Int
    fun execute(cmd: String, asRootUser: Boolean = false): CommandResult {
        val code = runShell(cmd, asRootUser)
        return CommandResult(code)
    }
}

/**
 * Root access implementation using LibSU.
 */
class RootImpl : SUImplementation {
    /**
     * libsu caches the first shell it creates. If that happened before su was ready (early boot,
     * ACC-on cold start, unanswered prompt), it is a non-root shell and root would look denied for
     * the whole process lifetime. Drop such a shell so the next call asks su again.
     */
    private fun dropStaleNonRootShell() {
        try {
            val cached = Shell.getCachedShell()
            if (cached != null && !cached.isRoot) {
                cached.close()
            }
        } catch (_: Throwable) {}
    }

    /**
     * Whether root is known to be unavailable. Unlike [checkPermission] this doesn't bring up the
     * superuser prompt of an app that has not been asked yet.
     */
    fun isMissing(): Boolean = try {
        // A "no" can be from before su was ready, so it is checked once more.
        Shell.isAppGrantedRoot() == false && !checkPermission()
    } catch (_: Throwable) {
        false
    }

    override fun checkPermission(): Boolean {
        return try {
            dropStaleNonRootShell()
            Shell.getShell().isRoot
        } catch (_: Throwable) {
            false
        }
    }

    override fun runShell(cmd: String, asRootUser: Boolean): Int {
        return execute(cmd, asRootUser).exitCode
    }

    override fun execute(cmd: String, asRootUser: Boolean): CommandResult {
        return try {
            dropStaleNonRootShell()
            if (!Shell.getShell().isRoot) {
                return CommandResult(-1, "", "Root access not available")
            }
            // Bounded wait: a hanging command must not block the caller (receivers, IO pool) forever.
            val result = Shell.cmd(cmd).enqueue().get(COMMAND_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            CommandResult(
                exitCode = result.code,
                stdout = result.out.joinToString("\n"),
                stderr = result.err.joinToString("\n")
            )
        } catch (_: TimeoutException) {
            CommandResult(-1, "", "Root command timed out after ${COMMAND_TIMEOUT_MS}ms")
        } catch (_: Exception) {
            CommandResult(-1, "", "Root execution error")
        }
    }
}

/**
 * Shizuku access implementation.
 */
class ShizukuImpl : SUImplementation {
    @Volatile
    private var cachedNewProcessMethod: java.lang.reflect.Method? = null

    private fun getNewProcessMethod(): java.lang.reflect.Method {
        return cachedNewProcessMethod ?: synchronized(this) {
            cachedNewProcessMethod ?: Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            ).apply {
                isAccessible = true
                cachedNewProcessMethod = this
            }
        }
    }

    fun isShizukuInstalledOrRunning(): Boolean {
        return try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
    }

    override fun checkPermission(): Boolean {
        return try {
            if (!isShizukuInstalledOrRunning()) return false
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    fun requestPermission(requestCode: Int = 1001) {
        try {
            if (isShizukuInstalledOrRunning() && !checkPermission()) {
                Shizuku.requestPermission(requestCode)
            }
        } catch (_: Exception) {}
    }

    override fun runShell(cmd: String, asRootUser: Boolean): Int {
        return execute(cmd, asRootUser).exitCode
    }

    override fun execute(cmd: String, asRootUser: Boolean): CommandResult {
        var process: Process? = null
        return try {
            if (!checkPermission()) {
                return CommandResult(-1, "", "Shizuku permission not granted")
            }
            val processCmd = if (asRootUser) arrayOf("su", "-c", cmd) else arrayOf("sh", "-c", cmd)
            val newProcessMethod = getNewProcessMethod()
            process = newProcessMethod.invoke(null, processCmd, null, null) as Process

            val stdoutBuilder = StringBuilder()
            val stderrBuilder = StringBuilder()

            val stdoutThread = Thread {
                try {
                    process.inputStream.bufferedReader().use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            synchronized(stdoutBuilder) {
                                if (stdoutBuilder.isNotEmpty()) stdoutBuilder.append("\n")
                                stdoutBuilder.append(line)
                            }
                        }
                    }
                } catch (_: Exception) {}
            }

            val stderrThread = Thread {
                try {
                    process.errorStream.bufferedReader().use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            synchronized(stderrBuilder) {
                                if (stderrBuilder.isNotEmpty()) stderrBuilder.append("\n")
                                stderrBuilder.append(line)
                            }
                        }
                    }
                } catch (_: Exception) {}
            }

            // Daemon threads so a stuck reader can never keep the process alive.
            stdoutThread.isDaemon = true
            stderrThread.isDaemon = true
            stdoutThread.start()
            stderrThread.start()

            if (!process.waitFor(COMMAND_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                return CommandResult(-1, "", "Shizuku command timed out after ${COMMAND_TIMEOUT_MS}ms")
            }
            val exitCode = process.exitValue()
            stdoutThread.join(1000)
            stderrThread.join(1000)

            CommandResult(
                exitCode = exitCode,
                stdout = synchronized(stdoutBuilder) { stdoutBuilder.toString() },
                stderr = synchronized(stderrBuilder) { stderrBuilder.toString() }
            )
        } catch (e: Exception) {
            CommandResult(-1, "", e.localizedMessage ?: "Shizuku execution failed")
        } finally {
            // Releases the remote process (and its binder) in the Shizuku server; kills it on timeout.
            try { process?.destroy() } catch (_: Throwable) {}
        }
    }
}

/**
 * ADB execution over the adbd TCP socket (ADB wire protocol v1).
 *
 * RSA authentication is not implemented, so this only works with adbd instances that accept
 * unauthenticated connections (ro.adb.secure=0). An AUTH challenge is reported as "authorization
 * required" instead of being treated as access.
 */
class AdbImpl(
    @Volatile var host: String = "127.0.0.1",
    @Volatile var port: Int = 5555
) : SUImplementation {

    private class AdbProtocolException(message: String) : Exception(message)

    private class AdbMessage(val command: Int, val arg0: Int, val arg1: Int, val payload: ByteArray)

    @Volatile
    private var lastConnectionError: String? = null

    fun setEndpoint(host: String, port: Int) {
        this.host = host.trim().ifEmpty { "127.0.0.1" }
        this.port = if (port in 1..65535) port else 5555
    }

    fun getLastConnectionError(): String? = lastConnectionError

    override fun checkPermission(): Boolean {
        // Only a command that actually round-trips proves access. A bare TCP connect, an AUTH
        // challenge or a read error does not.
        val result = runAdbShell("echo $PROBE_TOKEN", HANDSHAKE_TIMEOUT_CHECK_MS)
        val granted = result.isSuccess && result.stdout.contains(PROBE_TOKEN)
        if (granted) {
            lastConnectionError = null
        } else if (lastConnectionError == null) {
            lastConnectionError = result.stderr.ifEmpty { "ADB shell probe failed" }
        }
        return granted
    }

    override fun runShell(cmd: String, asRootUser: Boolean): Int {
        return execute(cmd, asRootUser).exitCode
    }

    override fun execute(cmd: String, asRootUser: Boolean): CommandResult {
        val targetCmd = if (asRootUser) "su -c ${shellQuote(cmd)}" else cmd
        return runAdbShell(targetCmd, HANDSHAKE_TIMEOUT_EXEC_MS)
    }

    private fun runAdbShell(command: String, handshakeTimeoutMs: Int): CommandResult {
        // The v1 "shell:" service carries no exit status, so print it after the command and parse it back.
        val wrapped = "$command\necho \"$EXIT_MARKER\$?\""
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), handshakeTimeoutMs)
                socket.soTimeout = handshakeTimeoutMs
                val out = DataOutputStream(socket.getOutputStream())
                val input = DataInputStream(socket.getInputStream())

                writeMessage(out, A_CNXN, A_VERSION, MAX_PAYLOAD, "host::\u0000".toByteArray(Charsets.UTF_8))
                val reply = readMessage(input)
                when (reply.command) {
                    A_CNXN -> Unit
                    A_AUTH -> throw AdbProtocolException(
                        "ADB authorization required (ro.adb.secure=1). RSA key authentication is not supported."
                    )
                    else -> throw AdbProtocolException(
                        "Unexpected ADB handshake reply 0x${Integer.toHexString(reply.command)}"
                    )
                }

                writeMessage(out, A_OPEN, LOCAL_ID, 0, "shell:$wrapped\u0000".toByteArray(Charsets.UTF_8))

                // Per-read timeout as long as the overall deadline: silent commands may take a while.
                socket.soTimeout = COMMAND_TIMEOUT_MS.toInt()
                val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(COMMAND_TIMEOUT_MS)
                val output = ByteArrayOutputStream()

                while (true) {
                    if (System.nanoTime() > deadline) {
                        return CommandResult(-1, output.toString(Charsets.UTF_8.name()).trimEnd(), "ADB command timed out after ${COMMAND_TIMEOUT_MS}ms")
                    }
                    val msg = try {
                        readMessage(input)
                    } catch (_: SocketTimeoutException) {
                        return CommandResult(-1, output.toString(Charsets.UTF_8.name()).trimEnd(), "ADB command timed out after ${COMMAND_TIMEOUT_MS}ms")
                    }
                    when (msg.command) {
                        A_WRTE -> {
                            output.write(msg.payload)
                            writeMessage(out, A_OKAY, LOCAL_ID, msg.arg0, ByteArray(0))
                        }
                        A_CLSE -> {
                            try { writeMessage(out, A_CLSE, LOCAL_ID, msg.arg0, ByteArray(0)) } catch (_: Exception) {}
                            break
                        }
                        else -> Unit // OKAY for our OPEN
                    }
                }
                // Decode once at the end so multi-byte UTF-8 characters split across packets stay intact.
                parseExitMarker(output.toString(Charsets.UTF_8.name()))
            }
        } catch (e: AdbProtocolException) {
            lastConnectionError = e.message
            CommandResult(-1, "", e.message ?: "ADB protocol error")
        } catch (e: Exception) {
            val message = e.localizedMessage ?: "Connection refused"
            lastConnectionError = message
            CommandResult(-1, "", message)
        }
    }

    private fun parseExitMarker(text: String): CommandResult {
        val idx = text.lastIndexOf(EXIT_MARKER)
        if (idx < 0) {
            return CommandResult(-1, text.trimEnd(), "ADB shell closed without reporting an exit status")
        }
        val code = text.substring(idx + EXIT_MARKER.length).trim().toIntOrNull() ?: -1
        return CommandResult(code, text.substring(0, idx).trimEnd(), "")
    }

    private fun writeMessage(out: DataOutputStream, command: Int, arg0: Int, arg1: Int, payload: ByteArray) {
        val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        header.putInt(command)
        header.putInt(arg0)
        header.putInt(arg1)
        header.putInt(payload.size)
        header.putInt(adbChecksum(payload))
        header.putInt(command.inv())
        out.write(header.array())
        if (payload.isNotEmpty()) out.write(payload)
        out.flush()
    }

    private fun readMessage(input: DataInputStream): AdbMessage {
        val headerBytes = ByteArray(24)
        input.readFully(headerBytes)
        val header = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
        val command = header.getInt(0)
        val arg0 = header.getInt(4)
        val arg1 = header.getInt(8)
        val length = header.getInt(12)
        if (length < 0 || length > MAX_PAYLOAD) {
            throw AdbProtocolException("Invalid ADB payload length $length")
        }
        val payload = ByteArray(length)
        if (length > 0) input.readFully(payload)
        return AdbMessage(command, arg0, arg1, payload)
    }

    /** ADB v1 "checksum": unsigned byte sum of the payload. */
    private fun adbChecksum(data: ByteArray): Int {
        var sum = 0
        for (b in data) {
            sum += (b.toInt() and 0xFF)
        }
        return sum
    }

    private companion object {
        const val A_CNXN = 0x4e584e43
        const val A_AUTH = 0x48545541
        const val A_OPEN = 0x4e45504f
        const val A_OKAY = 0x59414b4f
        const val A_WRTE = 0x45545257
        const val A_CLSE = 0x45534c43
        const val A_VERSION = 0x01000000
        const val MAX_PAYLOAD = 1024 * 1024
        const val LOCAL_ID = 1

        const val HANDSHAKE_TIMEOUT_CHECK_MS = 2000
        const val HANDSHAKE_TIMEOUT_EXEC_MS = 3000

        const val EXIT_MARKER = "__FYT_EXIT__:"
        const val PROBE_TOKEN = "__FYT_ADB_OK__"
    }
}

/** Quotes [value] as a single POSIX shell word. */
internal fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

/**
 * Shell execution manager supporting Root, Shizuku, and ADB access modes.
 */
object SUExecutor {
    val rootImpl = RootImpl()
    val shizukuImpl = ShizukuImpl()
    val adbImpl = AdbImpl()

    private val BOOT_RETRY_DELAYS_MS = longArrayOf(5_000L, 10_000L, 15_000L)

    @Volatile
    private var preferenceManager: PreferenceManager? = null

    fun init(context: Context) {
        val prefs = PreferenceManager.getInstance(context)
        preferenceManager = prefs
        adbImpl.setEndpoint(prefs.adbHost, prefs.adbPort)
        registerShizukuListeners()
        val savedMode = prefs.activeAccessMode
        if (savedMode != null) {
            _activeMode.value = savedMode
            _isInitialCheckDone.value = false
            AppScope.scope.launch {
                try {
                    refreshActiveStatus()
                } finally {
                    _isInitialCheckDone.value = true
                }
                // At boot / ACC-on, su, adbd or the Shizuku server can come up after this app.
                // Retry a few times instead of staying "denied" until the user opens the app.
                for (retryDelay in BOOT_RETRY_DELAYS_MS) {
                    if (_isAccessActive.value || _activeMode.value != savedMode) break
                    delay(retryDelay)
                    refreshActiveStatus()
                }
            }
        }
    }

    private val shizukuListenersRegistered = AtomicBoolean(false)

    /**
     * Keeps the Shizuku status in sync with the binder (delivered asynchronously by ShizukuProvider,
     * lost when the Shizuku server dies) and with the user's answer to the permission dialog.
     */
    private fun registerShizukuListeners() {
        if (!shizukuListenersRegistered.compareAndSet(false, true)) return
        try {
            Shizuku.addBinderReceivedListenerSticky { onShizukuStateChanged() }
            Shizuku.addBinderDeadListener { onShizukuStateChanged() }
            Shizuku.addRequestPermissionResultListener { _, _ ->
                AppScope.scope.launch {
                    val status = checkStatus(AccessMode.SHIZUKU)
                    if (status == AccessStatus.GRANTED && _activeMode.value == null) {
                        selectMode(AccessMode.SHIZUKU)
                    }
                }
            }
        } catch (_: Throwable) {
            shizukuListenersRegistered.set(false)
        }
    }

    private fun onShizukuStateChanged() {
        AppScope.scope.launch {
            checkStatus(AccessMode.SHIZUKU)
        }
    }

    fun saveAdbEndpoint(host: String, port: Int) {
        adbImpl.setEndpoint(host, port)
        preferenceManager?.adbHost = host
        preferenceManager?.adbPort = port
        if (_activeMode.value == AccessMode.ADB) {
            AppScope.scope.launch {
                refreshActiveStatus()
            }
        }
    }

    private val _activeMode = MutableStateFlow<AccessMode?>(null)
    val activeMode: StateFlow<AccessMode?> = _activeMode.asStateFlow()

    private val _isAccessActive = MutableStateFlow(false)
    val isAccessActive: StateFlow<Boolean> = _isAccessActive.asStateFlow()

    /**
     * False only while the saved access mode is being verified at startup. Until then
     * [isAccessActive] is false simply because nothing has been checked yet, not because access was lost.
     */
    private val _isInitialCheckDone = MutableStateFlow(true)
    val isInitialCheckDone: StateFlow<Boolean> = _isInitialCheckDone.asStateFlow()

    private val resumeRefreshInFlight = AtomicBoolean(false)

    private const val AWAIT_ACCESS_POLL_MS = 5_000L

    /**
     * Waits until the selected access mode works, re-checking every few seconds (each check is
     * itself bounded: su timeout, ADB connect timeout). Used after boot / ACC ON, when su, adbd or
     * the Shizuku server may still be starting. Returns false right away if no mode is selected.
     */
    suspend fun awaitAccess(timeoutMs: Long): Boolean {
        if (_activeMode.value == null) return false
        if (_isAccessActive.value) return true
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (true) {
            withContext(Dispatchers.IO) { refreshActiveStatus() }
            if (_isAccessActive.value) return true
            if (_activeMode.value == null) return false
            if (System.nanoTime() + AWAIT_ACCESS_POLL_MS * 1_000_000L > deadline) return false
            delay(AWAIT_ACCESS_POLL_MS)
        }
    }

    /**
     * Re-validates the active mode (call when the UI comes back to the foreground). Access can
     * silently disappear while the unit sleeps: adbd restarts, the Shizuku server dies, root is revoked.
     */
    fun refreshOnResume() {
        if (_activeMode.value == null) return
        // The startup check from init() is still running; a second probe would only repeat it.
        if (!_isInitialCheckDone.value) return
        if (!resumeRefreshInFlight.compareAndSet(false, true)) return
        AppScope.scope.launch {
            try {
                refreshActiveStatus()
            } finally {
                resumeRefreshInFlight.set(false)
            }
        }
    }

    private val _modeStatuses = MutableStateFlow<Map<AccessMode, AccessStatus>>(
        mapOf(
            AccessMode.ROOT to AccessStatus.NOT_CONFIGURED,
            AccessMode.SHIZUKU to AccessStatus.NOT_CONFIGURED,
            AccessMode.ADB to AccessStatus.NOT_CONFIGURED
        )
    )
    val modeStatuses: StateFlow<Map<AccessMode, AccessStatus>> = _modeStatuses.asStateFlow()

    fun getImplementation(mode: AccessMode): SUImplementation {
        return when (mode) {
            AccessMode.ROOT -> rootImpl
            AccessMode.SHIZUKU -> shizukuImpl
            AccessMode.ADB -> adbImpl
        }
    }

    fun getActiveImplementation(): SUImplementation? {
        val mode = _activeMode.value ?: return null
        return getImplementation(mode)
    }

    fun resetForTesting() {
        _activeMode.value = null
        _isAccessActive.value = false
        _isInitialCheckDone.value = true
        _modeStatuses.value = mapOf(
            AccessMode.ROOT to AccessStatus.NOT_CONFIGURED,
            AccessMode.SHIZUKU to AccessStatus.NOT_CONFIGURED,
            AccessMode.ADB to AccessStatus.NOT_CONFIGURED
        )
    }

    fun selectMode(mode: AccessMode) {
        _activeMode.value = mode
        preferenceManager?.activeAccessMode = mode
        AppScope.scope.launch {
            refreshActiveStatus()
        }
    }

    fun refreshActiveStatus() {
        val mode = _activeMode.value
        if (mode == null) {
            _isAccessActive.value = false
            return
        }
        val impl = getImplementation(mode)
        val hasPermission = impl.checkPermission()
        // The mode may have changed while the (slow) check ran; never publish a stale result as active.
        if (_activeMode.value == mode) {
            _isAccessActive.value = hasPermission
        }

        val newStatus = if (hasPermission) {
            AccessStatus.GRANTED
        } else {
            when (mode) {
                AccessMode.ROOT -> AccessStatus.DENIED
                AccessMode.SHIZUKU -> if (shizukuImpl.isShizukuInstalledOrRunning()) AccessStatus.DENIED else AccessStatus.NOT_AVAILABLE
                AccessMode.ADB -> AccessStatus.DISCONNECTED
            }
        }
        _modeStatuses.update { it + (mode to newStatus) }
    }

    fun checkStatus(mode: AccessMode): AccessStatus {
        val impl = getImplementation(mode)
        val hasPermission = impl.checkPermission()
        val status = if (hasPermission) {
            AccessStatus.GRANTED
        } else {
            when (mode) {
                AccessMode.ROOT -> AccessStatus.DENIED
                AccessMode.SHIZUKU -> if (shizukuImpl.isShizukuInstalledOrRunning()) AccessStatus.DENIED else AccessStatus.NOT_AVAILABLE
                AccessMode.ADB -> AccessStatus.DISCONNECTED
            }
        }
        _modeStatuses.update { it + (mode to status) }
        if (mode == _activeMode.value) {
            _isAccessActive.value = hasPermission
        }
        return status
    }

    fun checkAllStatuses() {
        AccessMode.entries.forEach { mode ->
            checkStatus(mode)
        }
    }

    fun runShell(cmd: String, asRootUser: Boolean = false): Int {
        val impl = getActiveImplementation() ?: return -1
        return impl.runShell(cmd, asRootUser)
    }

    fun execute(cmd: String, asRootUser: Boolean = false): CommandResult {
        val impl = getActiveImplementation()
            ?: return CommandResult(-1, "", "No active access mode selected")
        return impl.execute(cmd, asRootUser)
    }
}
