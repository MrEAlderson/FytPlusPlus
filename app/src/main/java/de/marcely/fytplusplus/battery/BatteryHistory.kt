package de.marcely.fytplusplus.battery

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** @param at wall clock (ms) */
data class BatteryRecord(val at: Long, val tenths: Int)

/**
 * The measured voltages, one short line each in a file. A line is appended every few minutes at most. The
 * file is limited by its number of lines and not by their age: the unit's clock can be wrong for a while after
 * a start, and must not be able to delete anything.
 */
internal class BatteryHistory(private val file: File) {
    /** Lines in the file, -1 before it was looked at. */
    private var count = -1

    @Synchronized
    fun add(record: BatteryRecord) {
        // The clock isn't set yet.
        if (record.at < EARLIEST) return
        if (count < 0 || count >= MAX_RECORDS + SPARE) tidyUp()
        file.appendText("${record.at / 1000},${record.tenths}\n")
        count++
    }

    /** Oldest first. */
    @Synchronized
    fun read(): List<BatteryRecord> =
        if (file.exists()) file.readLines().mapNotNull(::parse).sortedBy { it.at } else emptyList()

    /** Drops what is too much, and the rest of a line that a power cut left behind. */
    private fun tidyUp() {
        if (!file.exists()) {
            count = 0
            return
        }
        val text = file.readText()
        val records = text.lines().mapNotNull(::parse)
        val kept = records.takeLast(MAX_RECORDS)
        if (kept.size < records.size || text.isNotEmpty() && !text.endsWith('\n')) {
            val new = File(file.path + ".new")
            new.writeText(kept.joinToString("") { "${it.at / 1000},${it.tenths}\n" })
            // In one step: a power cut leaves either the old file or the new one.
            Files.move(new.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }
        count = kept.size
    }

    private fun parse(line: String): BatteryRecord? {
        val parts = line.split(',')
        if (parts.size != 2) return null
        val at = parts[0].toLongOrNull() ?: return null
        val tenths = parts[1].toIntOrNull()?.let(CarBattery::fromUnit) ?: return null
        return BatteryRecord(at * 1000, tenths)
    }

    companion object {
        /** A week without a break, at one every [BatteryMonitor.RECORD_INTERVAL_MS]. */
        const val MAX_RECORDS = 2_100

        /** So that the file isn't written anew every time. */
        const val SPARE = 200

        /** 2026-01-01, before this existed. */
        const val EARLIEST = 1_767_225_600_000L
    }
}

/** What was measured on one day. */
data class BatteryDay(val date: LocalDate, val records: List<BatteryRecord>) {
    val lowest: BatteryRecord? get() = records.minByOrNull { it.tenths }
    val highest: BatteryRecord? get() = records.maxByOrNull { it.tenths }

    companion object {
        const val DAYS = 7

        /** The last [DAYS] days up to today, oldest first; those without measurements are empty. */
        fun week(records: List<BatteryRecord>, now: Long, zone: ZoneId): List<BatteryDay> {
            val byDate = records.filter { it.at <= now }
                .groupBy { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() }
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            return (DAYS - 1 downTo 0).map { ago ->
                val date = today.minusDays(ago.toLong())
                BatteryDay(date, byDate[date].orEmpty())
            }
        }
    }
}
