package de.marcely.fytplusplus.privacy.gnss

/**
 * One broadcast ephemeris record of a RINEX 3 navigation file.
 *
 * @property values the numbers after the epoch in file order: 3 from the first line, then 4 per
 *  continuation line (a short or blank field is 0.0), so an index means the same field in every
 *  record of a system. See the RINEX 3.05 tables A6 (GPS), A8 (Galileo), A10 (GLONASS), A12 (QZSS)
 *  and A14 (BeiDou).
 */
class NavRecord(
    val system: Char,
    val prn: Int,
    /** The epoch's calendar fields, in the system's own time scale (GPS/GST/BDT; UTC for GLONASS). */
    val year: Int,
    val month: Int,
    val day: Int,
    val hour: Int,
    val minute: Int,
    val second: Int,
    val values: DoubleArray
) {
    /** "G01" style. */
    val id: String get() = "$system${prn.toString().padStart(2, '0')}"

    /** Seconds since 1970-01-01 of the epoch's calendar fields, without any leap second shift. */
    val epochSeconds: Long get() = civilSeconds(year, month, day, hour, minute, second)

    operator fun get(index: Int): Double = values.getOrElse(index) { 0.0 }
}

/** Reads the broadcast ephemerides out of RINEX 3 navigation files (single or mixed system). */
object RinexNav {
    private val RECORD_START = Regex("^[GRECJIS][ 0-9]\\d ")
    private const val FIELD = 19

    /**
     * RINEX 4 messages whose records have the RINEX 3 layout; the others (CNAV, CNV1-3, STO, EOP,
     * ION) are skipped.
     */
    private val LEGACY_MESSAGES = setOf("LNAV", "INAV", "FNAV", "D1", "D2", "FDMA")

    /**
     * All GPS, GLONASS, Galileo, BeiDou and QZSS records of [text] (RINEX 3 or 4). Anything else
     * (SBAS, NavIC, other RINEX 4 messages, an unsupported file) gives no records rather than an
     * error: one bad record never spoils the others.
     */
    fun parse(text: String): List<NavRecord> {
        val lines = text.lines()
        val headerEnd = lines.indexOfFirst { it.contains("END OF HEADER") }
        if (headerEnd < 0) return emptyList()
        val version = lines.first().take(9).trim().toDoubleOrNull() ?: return emptyList()
        if (version < 3.0 || version >= 5.0) return emptyList()
        val isVersion4 = version >= 4.0

        val records = ArrayList<NavRecord>()
        var index = headerEnd + 1
        // RINEX 4: "> EPH G01 LNAV" before each record says which message it is.
        var message: String? = null
        while (index < lines.size) {
            val first = lines[index]
            index++
            if (first.startsWith(">")) {
                val parts = first.substring(1).trim().split(Regex("\\s+"))
                message = if (parts.firstOrNull() == "EPH") parts.getOrNull(2) else null
                continue
            }
            if (!RECORD_START.containsMatchIn(first)) continue
            val continuation = ArrayList<String>()
            while (index < lines.size && lines[index].startsWith("    ")) {
                continuation += lines[index]
                index++
            }
            if (first[0] !in "GRECJ") continue
            if (isVersion4 && message !in LEGACY_MESSAGES) continue
            message = null
            parseRecord(first, continuation)?.let { records += it }
        }
        return records
    }

    private fun parseRecord(first: String, continuation: List<String>): NavRecord? = try {
        val epoch = first.substring(4, minOf(first.length, 23)).trim().split(Regex("\\s+"))
        if (epoch.size < 6) {
            null
        } else {
            val values = DoubleArray(3 + 4 * continuation.size)
            for (k in 0 until 3) values[k] = field(first, 23 + FIELD * k)
            continuation.forEachIndexed { line, text ->
                for (k in 0 until 4) values[3 + 4 * line + k] = field(text, 4 + FIELD * k)
            }
            NavRecord(
                system = first[0],
                prn = first.substring(1, 3).trim().toInt(),
                year = epoch[0].toInt(),
                month = epoch[1].toInt(),
                day = epoch[2].toInt(),
                hour = epoch[3].toInt(),
                minute = epoch[4].toInt(),
                second = epoch[5].toDouble().toInt(),
                values = values
            )
        }
    } catch (_: RuntimeException) {
        null
    }

    private fun field(line: String, start: Int): Double {
        if (start >= line.length) return 0.0
        val raw = line.substring(start, minOf(line.length, start + FIELD)).trim()
        if (raw.isEmpty()) return 0.0
        return raw.replace('D', 'E').replace('d', 'e').toDouble()
    }
}

/** Seconds since 1970-01-01 of a proleptic Gregorian date and time (no time zone, no leap seconds). */
internal fun civilSeconds(year: Int, month: Int, day: Int, hour: Int = 0, minute: Int = 0, second: Int = 0): Long =
    civilDays(year, month, day) * 86_400L + hour * 3_600L + minute * 60L + second

/** Days since 1970-01-01 (Howard Hinnant's days_from_civil). */
internal fun civilDays(year: Int, month: Int, day: Int): Long {
    val y = if (month <= 2) year - 1 else year
    val era = Math.floorDiv(y, 400)
    val yoe = y - era * 400
    val mp = (month + 9) % 12
    val doy = (153 * mp + 2) / 5 + day - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    return era * 146_097L + doe - 719_468L
}
