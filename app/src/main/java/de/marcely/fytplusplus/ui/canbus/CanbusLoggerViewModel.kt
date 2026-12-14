package de.marcely.fytplusplus.ui.canbus

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.canbus.SyuCanbusConnection
import de.marcely.fytplusplus.canbus.tunnel.CanboxProtocol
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

class CanbusLoggerViewModel(application: Application) : AndroidViewModel(application) {

    val entries: StateFlow<List<CanbusLogEntry>> = CanbusLogger.entries
    val paused: StateFlow<Boolean> = CanbusLogger.paused
    val skippedWhilePaused: StateFlow<Int> = CanbusLogger.skippedWhilePaused
    val isSnifferOn: StateFlow<Boolean> = CanbusLogger.isSnifferOn
    val isChangesOnly: StateFlow<Boolean> = CanbusLogger.isChangesOnly
    val isInBackground: StateFlow<Boolean> = CanbusLogger.isInBackground
    val boxReply: StateFlow<CanboxProtocol.Reply?> = CanbusLogger.boxReply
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
    fun save(uri: Uri) {
        val snapshot = entries.value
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
        // With background logging on, the logger goes on without the screen.
        CanbusLogger.detach()
    }

    companion object {
        const val MAX_ENTRIES = CanbusLogger.MAX_ENTRIES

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
            appendLine("Cmd 0xB6 is a car bus frame from the sniffer: flags, ID (4 bytes, little endian), length, data.")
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
