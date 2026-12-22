package de.marcely.fytplusplus.deepsleep

import android.annotation.SuppressLint
import android.content.Context

/** What the sleep measurement remembers; its own file so it doesn't touch the other settings. */
internal class SleepStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("deep_sleep", Context.MODE_PRIVATE)

    /**
     * Set while the display is off. Written to the disk at once (blocking), as the process may be killed and the
     * power cut any moment after.
     */
    var mark: ParkMark?
        get() = ParkMark.fromJson(prefs.getString("mark", null))
        @SuppressLint("ApplySharedPref", "UseKtx")
        set(value) {
            prefs.edit().putString("mark", value?.toJson()).commit()
        }

    /** Newest first. */
    val records: List<SleepRecord> get() = SleepRecord.listFromJson(prefs.getString("records", null))

    fun add(record: SleepRecord) =
        prefs.edit().putString("records", SleepRecord.listToJson(keep(listOf(record) + records))).apply()

    /**
     * The start of the unit (its boot count) in which it woke up from real sleep a moment ago, null if that
     * was longer ago. Still set after another start: the wake-up went wrong, e.g. the display stayed black.
     */
    var fragileBoot: Int?
        get() = prefs.getInt("fragile_boot", -1).takeIf { it >= 0 }
        set(value) = prefs.edit().putInt("fragile_boot", value ?: -1).apply()

    /** Wall clock (ms) of the last time the feature was switched on. */
    var onSince: Long
        get() = prefs.getLong("on_since", 0L)
        set(value) = prefs.edit().putLong("on_since", value).apply()

    /** The feature switched itself off, and nobody has looked at it since. */
    var isTripped: Boolean
        get() = prefs.getBoolean("tripped", false)
        set(value) = prefs.edit().putBoolean("tripped", value).apply()

    companion object {
        private const val MAX_RECORDS = 12

        /** The last one without help always stays: it is what the others are compared with. */
        fun keep(records: List<SleepRecord>): List<SleepRecord> {
            val kept = records.take(MAX_RECORDS)
            if (kept.any(::isBaseline)) return kept
            val baseline = records.firstOrNull(::isBaseline) ?: return kept
            return kept.dropLast(1) + baseline
        }

        fun isBaseline(record: SleepRecord) = !record.wasReleased && !record.isRestart
    }
}
