package de.marcely.fytplusplus.ui.canbus

import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The canbox logger's file: everything it records is also written here, so that a long drive is not cut
 * off by the 5000 entries the screen keeps. A file is closed at [maxBytes] and a new one opened; only the
 * newest [keep] files stay. Not thread safe: the logger writes from one thread.
 */
class CanbusLogFile(
    private val dir: File,
    private val header: () -> String,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val keep: Int = DEFAULT_KEEP,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var writer: BufferedWriter? = null
    private var written = 0L
    private var day = ""

    /** The file being written; null before the first [append] and after [close]. */
    var current: File? = null
        private set

    /** Writes [text], opening or rotating the file first. A failing disk loses the line, never the logger. */
    fun append(text: String) {
        try {
            if (writer == null || written >= maxBytes) open()
            val today = formatDay(clock())
            if (today != day) {
                day = today
                write("Date: $today\n")
            }
            write(text)
        } catch (e: java.io.IOException) {
            discard()
        }
    }

    fun flush() {
        try {
            writer?.flush()
        } catch (e: java.io.IOException) {
            discard()
        }
    }

    /** Ends the file with [footer] (nothing = as is). The next [append] starts a new one. */
    fun close(footer: String = "") {
        try {
            if (footer.isNotEmpty()) write(footer)
            writer?.close()
        } catch (e: java.io.IOException) {
            // Nothing more to do with it.
        }
        discard()
    }

    private fun write(text: String) {
        val w = writer ?: return
        w.write(text)
        written += text.length
    }

    private fun discard() {
        writer = null
        current = null
        written = 0
        day = ""
    }

    private fun open() {
        writer?.let { runCatching { it.close() } }
        discard()
        dir.mkdirs()
        var file = File(dir, "canbox-log-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(clock())) + ".txt")
        var n = 2
        while (file.exists()) file = File(dir, file.nameWithoutExtension.substringBefore('+') + "+" + n++ + ".txt")
        val w = BufferedWriter(OutputStreamWriter(FileOutputStream(file), Charsets.UTF_8))
        writer = w
        current = file
        write(header())
        prune()
    }

    private fun prune() {
        val files = dir.listFiles { f -> f.isFile && f.name.startsWith("canbox-log-") && f.name.endsWith(".txt") } ?: return
        // The names sort by time (a second file within the same second has a "+2" after it); the file being written is the newest.
        files.sortedByDescending { it.nameWithoutExtension }.drop(keep).forEach { it.delete() }
    }

    private fun formatDay(millis: Long) = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(millis))

    companion object {
        const val DEFAULT_MAX_BYTES = 8L * 1024 * 1024
        const val DEFAULT_KEEP = 12
    }
}
