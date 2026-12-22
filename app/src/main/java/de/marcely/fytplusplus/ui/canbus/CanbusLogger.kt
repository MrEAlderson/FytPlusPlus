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
import de.marcely.fytplusplus.canbus.tunnel.CanboxActivity
import de.marcely.fytplusplus.canbus.tunnel.CanboxEngine
import de.marcely.fytplusplus.canbus.tunnel.CanboxProtocol
import de.marcely.fytplusplus.canbus.tunnel.CarBusDecoder
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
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
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class CanbusLogEntry(
    val id: Long,
    val timeMillis: Long,
    val bytes: IntArray,
    val decoded: DecodedFrame,
    /** A frame from the car bus that the canbox's sniffer passed on, not one the canbox made. */
    val isRaw: Boolean = false,
    /** What FYT++ gave the canbox or decided (see [CanboxActivity]), not a frame of the bus. */
    val isSent: Boolean = false,
    /** Unchanged since the entry before it, logged again to show that it still holds (see [ChangeFilter]). */
    val isRepeat: Boolean = false,
)

/**
 * Lets a frame through only when its data differs from the last one with the same key: the command
 * of a canbox frame, the ID of a sniffed one. With a [repeatMs] a frame that did not change is let through
 * once that long after the last one, so that a log shows what is still on the bus. Not thread safe.
 */
class ChangeFilter(private val repeatMs: Long = Long.MAX_VALUE) {
    enum class Verdict { SKIP, CHANGE, REPEAT }

    private class State(var bytes: IntArray, var loggedAt: Long)

    private val last = HashMap<Long, State>()

    fun reset() = last.clear()

    fun check(bytes: IntArray, nowMs: Long): Verdict {
        val key = frameKey(bytes)
        val state = last[key]
        if (state == null) {
            last[key] = State(bytes, nowMs)
            return Verdict.CHANGE
        }
        if (!state.bytes.contentEquals(bytes)) {
            state.bytes = bytes
            state.loggedAt = nowMs
            return Verdict.CHANGE
        }
        if (nowMs - state.loggedAt >= repeatMs) {
            state.loggedAt = nowMs
            return Verdict.REPEAT
        }
        return Verdict.SKIP
    }

    fun isChange(bytes: IntArray): Boolean = check(bytes, 0L) != Verdict.SKIP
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

    /** "Only changes" still repeats a frame that holds this long, so that the log shows what the bus sends. */
    const val REPEAT_MS = 10_000L

    /** The file is flushed this long after the first line that is not on disk yet. */
    private const val FLUSH_MS = 1_000L

    /** The car's bus brings hundreds of frames a second: copying the whole log for each would be all it does. */
    private const val PUBLISH_MS = 200L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val nextId = AtomicLong()
    private val assembler = FrameAssembler()
    private val changes = ChangeFilter(REPEAT_MS)
    private val stats = FrameStats()
    private val fileExecutor = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "canbox-log-file").apply { isDaemon = true } }
    private var file: CanbusLogFile? = null
    private val isFlushScheduled = AtomicBoolean(false)

    /** The log itself, guarded by itself. [entries] follows it a few times a second. */
    private val log = ArrayDeque<CanbusLogEntry>()
    private val isPublishScheduled = AtomicBoolean(false)

    private val _entries = MutableStateFlow<List<CanbusLogEntry>>(emptyList())
    /** Newest last; up to [PUBLISH_MS] behind. See [currentEntries]. */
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

    private val _logFile = MutableStateFlow<String?>(null)
    /** The file everything is written to while the logger records; null while it does not. */
    val logFile: StateFlow<String?> = _logFile.asStateFlow()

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
                synchronized(log) {
                    for (i in log.indices) {
                        val entry = log[i]
                        if (!entry.isRaw && !entry.isSent) log[i] = entry.copy(decoded = RaiseHyundai.decode(entry.bytes, p))
                    }
                }
                publish()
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
        synchronized(log) { log.clear() }
        publish()
        _skippedWhilePaused.value = 0
        synchronized(changes) { changes.reset() }
        synchronized(stats) { stats.clear() }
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
                synchronized(stats) { stats.clear() }
                startFile(context)
                CanboxActivity.listener = ::onActivity
                val connection = _connection.value ?: SyuCanbusConnection(context, ::onChunk).also { _connection.value = it }
                connection.connect()
            } else {
                CanboxActivity.listener = null
                _connection.value?.disconnect()
                stopFile()
                _boxReply.value = null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Starting or stopping the logger failed", e)
        }
        applySniffer()
    }

    private fun applySniffer() {
        val context = appContext ?: return
        // "Only changes" is done here and not by the box: the box would never repeat a frame, and a log
        // without repeats cannot show which IDs the bus keeps sending (see [ChangeFilter]).
        val mode = CanboxProtocol.sniffMode(isRunning && _isSnifferOn.value, isChangesOnly = false)
        CanboxEngine.setSniffer(context, mode)
    }

    /** Called on a binder thread. */
    private fun onChunk(chunk: IntArray) {
        // Assembled even while paused, so that no half frame is left over afterwards.
        synchronized(assembler) { assembler.add(chunk) }.forEach(::onFrame)
    }

    /** How many frames lost their low checksum byte and were taken anyway (see [FrameAssembler.repaired]). */
    val repairedFrames: Int get() = synchronized(assembler) { assembler.repaired }

    private fun onFrame(bytes: IntArray) {
        // Answers to the canbox extras' hello, one a second: they would push everything else out.
        CanboxProtocol.parseReply(bytes)?.let {
            _boxReply.value = it
            return
        }
        val now = System.currentTimeMillis()
        // Counted before anything is left out.
        synchronized(stats) { stats.add(bytes, now) }
        if (_paused.value) {
            _skippedWhilePaused.update { it + 1 }
            return
        }
        val verdict = if (_isChangesOnly.value) synchronized(changes) { changes.check(bytes, now) } else ChangeFilter.Verdict.CHANGE
        if (verdict == ChangeFilter.Verdict.SKIP) return
        val raw = CanboxProtocol.parseSniffed(bytes)
        append(
            CanbusLogEntry(
                id = nextId.getAndIncrement(),
                timeMillis = now,
                bytes = bytes,
                decoded = raw?.let(::decodeRaw) ?: RaiseHyundai.decode(bytes, profile.value),
                isRaw = raw != null,
                isRepeat = verdict == ChangeFilter.Verdict.REPEAT,
            ),
        )
    }

    /** What FYT++ sends the canbox or decides; the engine calls this on its own thread. */
    private fun onActivity(item: CanboxActivity.Item) {
        if (_paused.value) return
        val id = "0x%03X".format(item.canId)
        val data = IntArray(item.data.size) { item.data[it].toInt() and 0xFF }
        val (title, fields) = when (item.kind) {
            CanboxActivity.Kind.FRAME -> "Sent by FYT++: frame $id" to listOf(DecodedField("Data", hex(data)))
            CanboxActivity.Kind.TEXT -> {
                val text = String(item.data, Charsets.UTF_16LE).removePrefix("\u00F4")
                "Sent by FYT++: text for $id" to listOf(DecodedField("Text", if (text.isBlank()) "(cleared)" else text))
            }
            CanboxActivity.Kind.RELEASE -> "FYT++ stopped sending $id" to emptyList()
            CanboxActivity.Kind.NOTE -> "FYT++: ${item.text}" to emptyList()
        }
        append(
            CanbusLogEntry(
                id = nextId.getAndIncrement(),
                timeMillis = System.currentTimeMillis(),
                bytes = if (item.kind == CanboxActivity.Kind.NOTE) IntArray(0) else data,
                decoded = DecodedFrame(title, fields, known = true),
                isSent = true,
            ),
        )
    }

    /** Everything in the log, up to the last frame. */
    fun currentEntries(): List<CanbusLogEntry> = synchronized(log) { log.toList() }

    // Set while locked, so that an older copy never replaces a newer one.
    private fun publish() = synchronized(log) { _entries.value = log.toList() }

    private fun append(entry: CanbusLogEntry) {
        synchronized(log) {
            if (log.size >= MAX_ENTRIES) log.removeFirst()
            log.addLast(entry)
        }
        if (isPublishScheduled.compareAndSet(false, true)) {
            scope.launch {
                delay(PUBLISH_MS)
                // First, so that a frame from now on schedules the next one.
                isPublishScheduled.set(false)
                publish()
            }
        }
        val text = CanbusLoggerViewModel.formatEntry(entry)
        fileExecutor.execute { file?.append(text) }
        if (isFlushScheduled.compareAndSet(false, true)) {
            fileExecutor.schedule({
                isFlushScheduled.set(false)
                file?.flush()
            }, FLUSH_MS, TimeUnit.MILLISECONDS)
        }
    }

    private fun startFile(context: Context) {
        val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "canbox-logs")
        val log = CanbusLogFile(dir, header = { CanbusLoggerViewModel.formatHeader(canbusId.value, _boxReply.value, repairedFrames, null) })
        fileExecutor.execute {
            file?.close()
            file = log
        }
        _logFile.value = dir.path
    }

    private fun stopFile() {
        val footer = synchronized(stats) { CanbusLoggerViewModel.formatStats(stats) }
        fileExecutor.execute {
            file?.close(footer)
            file = null
        }
        _logFile.value = null
    }

    fun decodeRaw(frame: CanboxProtocol.RawCanFrame): DecodedFrame = CarBusDecoder.decode(frame)

    /** The text of "Save": the entries on the screen, with the counts of everything the logger received. */
    fun snapshotText(entries: List<CanbusLogEntry>): String = synchronized(stats) {
        CanbusLoggerViewModel.formatLog(entries, canbusId.value, _boxReply.value, repairedFrames, stats)
    }
}
