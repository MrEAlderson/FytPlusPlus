package de.marcely.fytplusplus.ui.canbus

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.canbus.SyuCanbusConnection
import de.marcely.fytplusplus.canbus.raise.FrameAssembler
import de.marcely.fytplusplus.canbus.raise.DecodedFrame
import de.marcely.fytplusplus.canbus.raise.Profile
import de.marcely.fytplusplus.canbus.raise.RaiseHyundai
import de.marcely.fytplusplus.canbus.raise.hex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

data class CanbusLogEntry(
    val id: Long,
    val timeMillis: Long,
    val bytes: IntArray,
    val decoded: DecodedFrame,
)

class CanbusLoggerViewModel(application: Application) : AndroidViewModel(application) {

    private val nextId = AtomicLong()

    private val _entries = MutableStateFlow<List<CanbusLogEntry>>(emptyList())
    /** Newest last. */
    val entries: StateFlow<List<CanbusLogEntry>> = _entries.asStateFlow()

    private val _paused = MutableStateFlow(false)
    val paused: StateFlow<Boolean> = _paused.asStateFlow()

    private val _skippedWhilePaused = MutableStateFlow(0)
    val skippedWhilePaused: StateFlow<Int> = _skippedWhilePaused.asStateFlow()

    private val _showRaw = MutableStateFlow(false)
    val showRaw: StateFlow<Boolean> = _showRaw.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val assembler = FrameAssembler()
    private val connection = SyuCanbusConnection(application, ::onChunk)
    val connectionState: StateFlow<SyuCanbusConnection.State> = connection.state
    val connectionError: StateFlow<String?> = connection.error
    val canbusId: StateFlow<Int?> = connection.canbusId

    /** Decoding rules for the canbus ID the head unit uses. */
    val profile: StateFlow<Profile> = connection.canbusId
        .map(RaiseHyundai::profileFor)
        .stateIn(viewModelScope, SharingStarted.Eagerly, RaiseHyundai.profileFor(null))

    init {
        connection.connect()
        // Frames that arrived before the canbus ID was known get decoded again with the right rules.
        viewModelScope.launch {
            profile.collect { p ->
                _entries.update { list -> list.map { it.copy(decoded = RaiseHyundai.decode(it.bytes, p)) } }
            }
        }
    }

    /** Called on a binder thread. */
    private fun onChunk(chunk: IntArray) {
        // Assembled even while paused, so that no half frame is left over afterwards.
        synchronized(assembler) { assembler.add(chunk) }.forEach(::onFrame)
    }

    private fun onFrame(bytes: IntArray) {
        if (_paused.value) {
            _skippedWhilePaused.update { it + 1 }
            return
        }
        val entry = CanbusLogEntry(
            id = nextId.getAndIncrement(),
            timeMillis = System.currentTimeMillis(),
            bytes = bytes,
            decoded = RaiseHyundai.decode(bytes, RaiseHyundai.profileFor(connection.canbusId.value)),
        )
        _entries.update { list ->
            if (list.size >= MAX_ENTRIES) list.subList(list.size - MAX_ENTRIES + 1, list.size) + entry else list + entry
        }
    }

    fun togglePaused() {
        _paused.update { !it }
        if (!_paused.value) _skippedWhilePaused.value = 0
    }

    fun setShowRaw(raw: Boolean) {
        _showRaw.value = raw
    }

    fun clear() {
        _entries.value = emptyList()
        _skippedWhilePaused.value = 0
    }

    fun reconnect() {
        connection.disconnect()
        synchronized(assembler) { assembler.reset() }
        connection.connect()
    }

    fun consumeMessage() {
        _message.value = null
    }

    fun suggestedFileName(): String =
        "canbox-log-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".txt"

    /** Writes every entry in the log, raw and decoded, to [uri]. */
    fun save(uri: Uri) {
        val snapshot = _entries.value
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { out ->
                        out.write(formatLog(snapshot, canbusId.value))
                    } ?: error("Could not open the file")
                    "Saved ${snapshot.size} frames"
                } catch (e: Exception) {
                    "Saving failed: ${e.message ?: e.javaClass.simpleName}"
                }
            }
            _message.value = result
        }
    }

    override fun onCleared() {
        connection.disconnect()
    }

    companion object {
        const val MAX_ENTRIES = 5000

        private val timeFormat = object : ThreadLocal<SimpleDateFormat>() {
            override fun initialValue() = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        }

        fun formatTime(millis: Long): String = timeFormat.get()!!.format(Date(millis))

        fun formatLog(entries: List<CanbusLogEntry>, canbusId: Int?): String = buildString {
            appendLine("FYT++ canbox log")
            appendLine("Saved: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
            appendLine("Canbus ID: " + (canbusId?.let { "$it (car ${it shr 16}, protocol ${it and 0xFFFF})" } ?: "unknown"))
            appendLine("Decoder: " + RaiseHyundai.profileFor(canbusId).description)
            appendLine("Frames: ${entries.size}. Bytes are [len, cmd, data...] as delivered by com.syu.ms (update 1019).")
            appendLine("Fields marked with ? are guessed or unknown.")
            appendLine()
            for (e in entries) {
                append(formatTime(e.timeMillis)).append("  ").appendLine(hex(e.bytes))
                append("    ").appendLine(e.decoded.title)
                for (f in e.decoded.fields) {
                    append("      ").append(if (f.certain) "  " else "? ")
                    append(f.name).append(": ").appendLine(f.value)
                }
            }
        }
    }
}
