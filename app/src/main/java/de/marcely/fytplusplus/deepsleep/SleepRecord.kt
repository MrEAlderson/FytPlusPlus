package de.marcely.fytplusplus.deepsleep

import org.json.JSONArray
import org.json.JSONObject

/**
 * One time the unit was parked.
 *
 * @param endedAt wall clock (ms) at the wake-up, or at the start after a [isRestart]
 * @param sleptMs how long the processor was really suspended
 * @param wasReleased whether FYT++ had released the firmware's lock
 * @param isRestart the unit lost its power or crashed instead of waking up; [sleptMs] is unknown then
 * @param blockers other wake locks that were held a few minutes into the parking
 */
data class SleepRecord(
    val endedAt: Long,
    val durationMs: Long,
    val sleptMs: Long,
    val wasReleased: Boolean,
    val isRestart: Boolean = false,
    val blockers: List<String> = emptyList()
) {
    /** 0..1 */
    val share: Float get() = if (durationMs <= 0) 0f else (sleptMs.toFloat() / durationMs).coerceIn(0f, 1f)

    fun toJson(): JSONObject = JSONObject()
        .put("at", endedAt).put("dur", durationMs).put("slept", sleptMs).put("rel", wasReleased)
        .put("restart", isRestart).put("by", JSONArray(blockers))

    companion object {
        fun listToJson(records: List<SleepRecord>): String = JSONArray(records.map { it.toJson() }).toString()

        /** Damaged entries are skipped. */
        fun listFromJson(raw: String?): List<SleepRecord> {
            val array = try {
                JSONArray(raw ?: return emptyList())
            } catch (_: Exception) {
                return emptyList()
            }
            return (0 until array.length()).mapNotNull { i ->
                try {
                    val json = array.getJSONObject(i)
                    val by = json.optJSONArray("by") ?: JSONArray()
                    SleepRecord(
                        json.getLong("at"), json.getLong("dur"), json.getLong("slept"), json.getBoolean("rel"),
                        json.optBoolean("restart"), (0 until by.length()).map(by::getString)
                    )
                } catch (_: Exception) {
                    null
                }
            }
        }
    }
}

/** Taken when the display goes off, and kept on disk: neither the process nor the power may survive. */
internal data class ParkMark(
    val wall: Long,
    val elapsed: Long,
    val uptime: Long,
    val boot: Int,
    val isOn: Boolean,
    val releases: Int,
    val blockers: List<String> = emptyList()
) {
    /** @param releasesNow the hook's counter; it starts over when com.syu.ms does */
    fun finish(now: Long, elapsedNow: Long, uptimeNow: Long, releasesNow: Int): SleepRecord {
        val duration = (elapsedNow - elapsed).coerceAtLeast(0)
        val awake = (uptimeNow - uptime).coerceAtLeast(0)
        return SleepRecord(
            endedAt = now,
            durationMs = duration,
            sleptMs = (duration - awake).coerceIn(0, duration),
            wasReleased = releasesNow > 0 && releasesNow != releases,
            blockers = blockers
        )
    }

    /**
     * The unit was started anew since this mark. How long it had been parked until then; null while the
     * clock is obviously wrong, which it is after a loss of power until GPS or the network sets it.
     */
    fun parkedUntilRestart(now: Long, elapsedNow: Long): Long? = (now - elapsedNow - wall).takeIf { it >= 0 }

    fun toJson(): String = JSONObject()
        .put("w", wall).put("e", elapsed).put("u", uptime).put("b", boot).put("on", isOn).put("r", releases)
        .put("by", JSONArray(blockers)).toString()

    companion object {
        fun fromJson(raw: String?): ParkMark? = try {
            raw?.let {
                val json = JSONObject(it)
                val by = json.getJSONArray("by")
                ParkMark(
                    json.getLong("w"), json.getLong("e"), json.getLong("u"), json.getInt("b"),
                    json.getBoolean("on"), json.getInt("r"), (0 until by.length()).map(by::getString)
                )
            }
        } catch (_: Exception) {
            null
        }
    }
}
