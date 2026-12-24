package de.marcely.fytplusplus.ui.canbus

import android.app.Application
import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.canbus.SyuCanbusConnection
import de.marcely.fytplusplus.canbus.tunnel.CanboxProtocol
import de.marcely.fytplusplus.canbus.raise.FrameAssembler
import de.marcely.fytplusplus.canbus.raise.DecodedFrame
import de.marcely.fytplusplus.canbus.raise.Profile
import de.marcely.fytplusplus.canbus.raise.RaiseHyundai
import de.marcely.fytplusplus.canbus.raise.hex
import de.marcely.fytplusplus.util.str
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
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

class CanbusLoggerViewModel(application: Application) : AndroidViewModel(application) {

    val entries: StateFlow<List<CanbusLogEntry>> = CanbusLogger.entries
    val paused: StateFlow<Boolean> = CanbusLogger.paused
    val skippedWhilePaused: StateFlow<Int> = CanbusLogger.skippedWhilePaused
    val isSnifferOn: StateFlow<Boolean> = CanbusLogger.isSnifferOn
    val isChangesOnly: StateFlow<Boolean> = CanbusLogger.isChangesOnly
    val isInBackground: StateFlow<Boolean> = CanbusLogger.isInBackground
    val boxReply: StateFlow<CanboxProtocol.Reply?> = CanbusLogger.boxReply
    val logFile: StateFlow<String?> = CanbusLogger.logFile
    val connectionState: StateFlow<SyuCanbusConnection.State> = CanbusLogger.connectionState
    val connectionError: StateFlow<String?> = CanbusLogger.connectionError
    val canbusId: StateFlow<Int?> = CanbusLogger.canbusId
    val profile: StateFlow<Profile> = CanbusLogger.profile

    private val _showRaw = MutableStateFlow(false)
    val showRaw: StateFlow<Boolean> = _showRaw.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init {
        CanbusLogger.attach(application)
    }

    fun togglePaused() = CanbusLogger.togglePaused()

    fun setShowRaw(raw: Boolean) {
        _showRaw.value = raw
    }

    fun setSnifferOn(on: Boolean) = CanbusLogger.setSnifferOn(getApplication(), on)

    fun setChangesOnly(changesOnly: Boolean) = CanbusLogger.setChangesOnly(getApplication(), changesOnly)

    fun setInBackground(inBackground: Boolean) = CanbusLogger.setInBackground(getApplication(), inBackground)

    fun clear() = CanbusLogger.clear()

    fun reconnect() = CanbusLogger.reconnect()

    fun consumeMessage() {
        _message.value = null
    }

    fun suggestedFileName(): String =
        "canbox-log-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".txt"

    /** Writes every entry in the log, raw and decoded, to [uri]. */
    fun save(uri: Uri) = save { resolver -> resolver.openOutputStream(uri) to null }

    /** The same without asking where to: for units without a file picker. */
    fun saveToDownloads(name: String) = save { resolver ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, "Download")
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            uri?.let(resolver::openOutputStream) to "Download/$name"
        } else {
            val file = File(getApplication<Application>().getExternalFilesDir(null) ?: error("No storage"), name)
            file.outputStream() to file.path
        }
    }

    /** @param open the stream to write to, and where that is, for the message */
    private fun save(open: (ContentResolver) -> Pair<OutputStream?, String?>) {
        val snapshot = CanbusLogger.currentEntries()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val (stream, place) = open(getApplication<Application>().contentResolver)
                    stream?.bufferedWriter()?.use { out ->
                        out.write(CanbusLogger.snapshotText(snapshot))
                    } ?: error(str(R.string.canbus_logger_could_not_open_file))
                    if (place == null) str(R.string.canbus_logger_saved_frames, snapshot.size) else str(R.string.canbus_logger_saved_frames_2, snapshot.size, place)
                } catch (e: Exception) {
                    str(R.string.canbus_logger_saving_failed, e.message ?: e.javaClass.simpleName)
                }
            }
            _message.value = result
        }
    }

    override fun onCleared() {
        // With background logging on, the logger goes on without the screen.
        CanbusLogger.detach()
    }

    companion object {
        const val MAX_ENTRIES = CanbusLogger.MAX_ENTRIES

        private val timeFormat = object : ThreadLocal<SimpleDateFormat>() {
            override fun initialValue() = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        }

        fun formatTime(millis: Long): String = timeFormat.get()!!.format(Date(millis))

        /** The file header: what the log is, where it comes from, and how the link behaved. */
        fun formatHeader(canbusId: Int?, reply: CanboxProtocol.Reply?, repaired: Int, count: Int?): String = buildString {
            appendLine("FYT++ canbox log")
            appendLine("Saved: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
            appendLine("Canbus ID: " + (canbusId?.let { "$it (car ${it shr 16}, protocol ${it and 0xFFFF})" } ?: "unknown"))
            appendLine("Decoder: " + RaiseHyundai.profileFor(canbusId).description)
            appendLine(
                (count?.let { "Frames: $it. " } ?: "") +
                    "Bytes are [len, cmd, data...] as delivered by com.syu.ms (update 1019).",
            )
            appendLine("Cmd 0xB6 is a car bus frame from the sniffer: flags, ID (4 bytes, little endian), length, data.")
            if (reply != null && reply.version >= 3) {
                appendLine(
                    "Sniffer (now): ${reply.framesSniffed} car frames passed on, ${reply.framesNotSniffed} left out because " +
                        "the link to the head unit was busy.",
                )
            }
            appendLine(
                "$repaired frames lost their low checksum byte on the way from the box and were taken as they are " +
                    "(the high byte proves them).",
            )
            appendLine("\"(repeat)\" in a title: a frame that did not change, logged again after ${CanbusLogger.REPEAT_MS / 1000} s in \"Only changes\" mode.")
            appendLine("\"Sent by FYT++\" and \"FYT++:\" entries are what the app gave the canbox or decided, not frames of the bus.")
            appendLine("Fields marked with ? are guessed or unknown.")
            appendLine()
        }

        /** One line per ID or command the logger received, counted before any was left out. */
        fun formatStats(stats: FrameStats): String = if (stats.isEmpty) "" else buildString {
            appendLine()
            appendLine("Everything received while the logger ran:")
            stats.lines().forEach { appendLine("  $it") }
        }

        fun formatEntry(e: CanbusLogEntry): String = buildString {
            append(formatTime(e.timeMillis)).append("  ").appendLine(hex(e.bytes))
            append("    ").append(e.decoded.title).appendLine(if (e.isRepeat) " (repeat)" else "")
            for (f in e.decoded.fields) {
                append("      ").append(if (f.certain) "  " else "? ")
                append(f.name).append(": ").appendLine(f.value)
            }
        }

        fun formatLog(
            entries: List<CanbusLogEntry>,
            canbusId: Int?,
            reply: CanboxProtocol.Reply? = null,
            repaired: Int = 0,
            stats: FrameStats? = null,
        ): String = buildString {
            append(formatHeader(canbusId, reply, repaired, entries.size))
            stats?.let { append(formatStats(it).trimStart('\n')).appendLine() }
            for (e in entries) append(formatEntry(e))
        }
    }
}
