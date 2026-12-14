package de.marcely.fytplusplus.ui.canbus

import android.content.Context
import android.util.Log
import de.marcely.fytplusplus.canbus.SyuCanbusConnection
import de.marcely.fytplusplus.canbus.raise.DecodedField
import de.marcely.fytplusplus.canbus.raise.DecodedFrame
import de.marcely.fytplusplus.canbus.raise.FrameAssembler
import de.marcely.fytplusplus.canbus.raise.Profile
import de.marcely.fytplusplus.canbus.raise.RaiseHyundai
import de.marcely.fytplusplus.canbus.raise.hex
import de.marcely.fytplusplus.canbus.tunnel.CanboxEngine
import de.marcely.fytplusplus.canbus.tunnel.CanboxProtocol
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

data class CanbusLogEntry(
    val id: Long,
    val timeMillis: Long,
    val bytes: IntArray,
    val decoded: DecodedFrame,
    /** A frame from the car bus that the canbox's sniffer passed on, not one the canbox made. */
    val isRaw: Boolean = false,
)

/**
 * Lets a frame through only when its data differs from the last one with the same key: the command
 * of a canbox frame, the ID of a sniffed one. Not thread safe.
 */
class ChangeFilter {
    private val last = HashMap<Long, IntArray>()

    fun reset() = last.clear()

    fun isChange(bytes: IntArray): Boolean {
        val key = CanboxProtocol.parseSniffed(bytes)
            ?.let { (1L shl 40) or (it.id.toLong() and 0xFFFFFFFFL) or (if (it.isExtended) 1L shl 32 else 0L) }
            ?: bytes.getOrElse(1) { -1 }.toLong()
        val previous = last.put(key, bytes)
        return previous == null || !previous.contentEquals(bytes)
    }
}

/**
 * The canbox logger. It lives as long as the process, so that it can go on in the background: it
 * records while a logger screen is open, or while the user asked for background logging (then
 * [CanbusLoggerService] keeps the process alive). Opening the screen alone never makes it go on in
 * the background.
 */
object CanbusLogger {
    private const val TAG = "CanbusLogger"
    const val MAX_ENTRIES = 5000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val nextId = AtomicLong()
    private val assembler = FrameAssembler()
    private val changes = ChangeFilter()

    private val _entries = MutableStateFlow<List<CanbusLogEntry>>(emptyList())
    /** Newest last. */
    val entries: StateFlow<List<CanbusLogEntry>> = _entries.asStateFlow()

    private val _paused = MutableStateFlow(false)
    val paused: StateFlow<Boolean> = _paused.asStateFlow()

    private val _skippedWhilePaused = MutableStateFlow(0)
    val skippedWhilePaused: StateFlow<Int> = _skippedWhilePaused.asStateFlow()

    private val _isSnifferOn = MutableStateFlow(false)
    /** The canbox passes on the frames it receives from the car (needs the patched firmware). */
    val isSnifferOn: StateFlow<Boolean> = _isSnifferOn.asStateFlow()

    private val _isChangesOnly = MutableStateFlow(false)
    val isChangesOnly: StateFlow<Boolean> = _isChangesOnly.asStateFlow()

    private val _isInBackground = MutableStateFlow(false)
    /** Goes on recording with no logger screen open. */
    val isInBackground: StateFlow<Boolean> = _isInBackground.asStateFlow()

    private val _boxReply = MutableStateFlow<CanboxProtocol.Reply?>(null)
    /** The patched canbox's last answer, with the sniffer's counters; null if none came. */
    val boxReply: StateFlow<CanboxProtocol.Reply?> = _boxReply.asStateFlow()

    private val _connection = MutableStateFlow<SyuCanbusConnection?>(null)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val connectionState: StateFlow<SyuCanbusConnection.State> = _connection
        .flatMapLatest { it?.state ?: flowOf(SyuCanbusConnection.State.DISCONNECTED) }
        .stateIn(scope, SharingStarted.Eagerly, SyuCanbusConnection.State.DISCONNECTED)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val connectionError: StateFlow<String?> = _connection
        .flatMapLatest { it?.error ?: flowOf(null) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val canbusId: StateFlow<Int?> = _connection
        .flatMapLatest { it?.canbusId ?: flowOf(null) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** Decoding rules for the canbus ID the head unit uses. */
    val profile: StateFlow<Profile> = canbusId
        .map(RaiseHyundai::profileFor)
        .stateIn(scope, SharingStarted.Eagerly, RaiseHyundai.profileFor(null))

    private var appContext: Context? = null
    private var screens = 0
    private var isRunning = false

    init {
        // Frames that arrived before the canbus ID was known get decoded again with the right rules.
        scope.launch {
            profile.collect { p ->
                _entries.update { list -> list.map { if (it.isRaw) it else it.copy(decoded = RaiseHyundai.decode(it.bytes, p)) } }
            }
        }
    }

    /** A logger screen was opened. */
    @Synchronized
    fun attach(context: Context) {
        load(context)
        screens++
        update()
    }

    /** A logger screen was closed. */
    @Synchronized
    fun detach() {
        screens = (screens - 1).coerceAtLeast(0)
        update()
    }

    @Synchronized
    fun setInBackground(context: Context, inBackground: Boolean) {
        load(context)
        if (_isInBackground.value == inBackground) return
        _isInBackground.value = inBackground
        if (inBackground) CanbusLoggerService.start(context) else CanbusLoggerService.stop(context)
        update()
    }

    @Synchronized
    fun setSnifferOn(context: Context, on: Boolean) {
        load(context)
        PreferenceManager.getInstance(context).isCanbusSnifferEnabled = on
        _isSnifferOn.value = on
        synchronized(changes) { changes.reset() }
        applySniffer()
    }

    @Synchronized
    fun setChangesOnly(context: Context, changesOnly: Boolean) {
        load(context)
        PreferenceManager.getInstance(context).isCanbusChangesOnly = changesOnly
        _isChangesOnly.value = changesOnly
        synchronized(changes) { changes.reset() }
        applySniffer()
    }

    fun togglePaused() {
        _paused.update { !it }
        if (!_paused.value) _skippedWhilePaused.value = 0
    }

    fun clear() {
        _entries.value = emptyList()
        _skippedWhilePaused.value = 0
        synchronized(changes) { changes.reset() }
    }

    @Synchronized
    fun reconnect() {
        val connection = _connection.value ?: return
        connection.disconnect()
        synchronized(assembler) { assembler.reset() }
        connection.connect()
    }

    private fun load(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        val prefs = PreferenceManager.getInstance(app)
        _isSnifferOn.value = prefs.isCanbusSnifferEnabled
        _isChangesOnly.value = prefs.isCanbusChangesOnly
    }

    private fun update() {
        val context = appContext ?: return
        val wanted = screens > 0 || _isInBackground.value
        if (wanted == isRunning) return
        isRunning = wanted
        try {
            if (wanted) {
                synchronized(assembler) { assembler.reset() }
                synchronized(changes) { changes.reset() }
                val connection = _connection.value ?: SyuCanbusConnection(context, ::onChunk).also { _connection.value = it }
                connection.connect()
            } else {
                _connection.value?.disconnect()
                _boxReply.value = null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Starting or stopping the logger failed", e)
        }
        applySniffer()
    }

    private fun applySniffer() {
        val context = appContext ?: return
        val mode = CanboxProtocol.sniffMode(isRunning && _isSnifferOn.value, _isChangesOnly.value)
        CanboxEngine.setSniffer(context, mode)
    }

    /** Called on a binder thread. */
    private fun onChunk(chunk: IntArray) {
        // Assembled even while paused, so that no half frame is left over afterwards.
        synchronized(assembler) { assembler.add(chunk) }.forEach(::onFrame)
    }

    private fun onFrame(bytes: IntArray) {
        // Answers to the canbox extras' hello, one a second: they would push everything else out.
        CanboxProtocol.parseReply(bytes)?.let {
            _boxReply.value = it
            return
        }
        if (_paused.value) {
            _skippedWhilePaused.update { it + 1 }
            return
        }
        if (_isChangesOnly.value && !synchronized(changes) { changes.isChange(bytes) }) return
        val raw = CanboxProtocol.parseSniffed(bytes)
        val entry = CanbusLogEntry(
            id = nextId.getAndIncrement(),
            timeMillis = System.currentTimeMillis(),
            bytes = bytes,
            decoded = raw?.let(::decodeRaw) ?: RaiseHyundai.decode(bytes, profile.value),
            isRaw = raw != null,
        )
        _entries.update { list ->
            if (list.size >= MAX_ENTRIES) list.subList(list.size - MAX_ENTRIES + 1, list.size) + entry else list + entry
        }
    }

    fun decodeRaw(frame: CanboxProtocol.RawCanFrame): DecodedFrame {
        val id = if (frame.isExtended) "0x%08X".format(frame.id) else "0x%03X".format(frame.id)
        val fields = buildList {
            add(DecodedField("Data", if (frame.isRemote) "remote frame, ${frame.data.size} bytes" else hex(frame.data)))
            if (frame.isExtended) add(DecodedField("ID", "extended"))
        }
        return DecodedFrame("Car bus $id", fields, known = true)
    }
}
