package de.marcely.fytplusplus.ui.canbus

import de.marcely.fytplusplus.canbus.tunnel.CanboxProtocol
import de.marcely.fytplusplus.canbus.tunnel.CarBusDecoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Counts every frame the logger receives, before "Only changes" or pause leave any out: which IDs the bus
 * has at all and how often each is sent, which a log of changes alone cannot tell. Not thread safe.
 */
class FrameStats {
    private class Entry(val label: String, var count: Int, val firstMs: Long, var lastMs: Long)

    private val entries = LinkedHashMap<Long, Entry>()

    fun clear() = entries.clear()

    val isEmpty get() = entries.isEmpty()

    fun add(frame: IntArray, nowMs: Long) {
        val key = frameKey(frame)
        val entry = entries[key]
        if (entry == null) {
            entries[key] = Entry(label(frame), 1, nowMs, nowMs)
        } else {
            entry.count++
            entry.lastMs = nowMs
        }
    }

    /** One line per ID or command, car frames first. */
    fun lines(): List<String> {
        val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        return entries.entries.sortedBy { it.key }.map { (_, e) ->
            val span = e.lastMs - e.firstMs
            val period = if (e.count > 1) "every ${span / (e.count - 1)} ms" else "once"
            "${e.label.padEnd(44)} ${e.count.toString().padStart(7)} frames, $period, ${time.format(Date(e.firstMs))} - ${time.format(Date(e.lastMs))}"
        }
    }

    private fun label(frame: IntArray): String {
        val raw = CanboxProtocol.parseSniffed(frame)
        if (raw != null) {
            val id = if (raw.isExtended) "0x%08X".format(raw.id) else "0x%03X".format(raw.id)
            return "Car bus $id" + (CarBusDecoder.name(raw.id)?.let { " $it" } ?: "")
        }
        return "Canbox command " + frame.getOrNull(1)?.let { "0x%02X".format(it) }
    }
}

/** The command of a canbox frame, the ID of a sniffed one; the car's IDs sort before the commands. */
internal fun frameKey(bytes: IntArray): Long =
    CanboxProtocol.parseSniffed(bytes)
        ?.let { (it.id.toLong() and 0xFFFFFFFFL) or (if (it.isExtended) 1L shl 32 else 0L) }
        ?: ((1L shl 40) or bytes.getOrElse(1) { -1 }.toLong())
