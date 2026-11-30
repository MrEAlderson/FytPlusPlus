package de.marcely.fytplusplus.events

import org.json.JSONArray
import org.json.JSONObject

/** What an event is about; also the filter groups of the Events tab. */
enum class EventCategory { CAR, AUTO_START, EXTRA_DIM, WIFI, CARLINK, SYSTEM }

enum class EventLevel { INFO, SUCCESS, WARNING, ERROR }

/** An app an event is about, e.g. one that was started. [note] is a short per-app remark. */
data class EventApp(val packageName: String, val label: String, val note: String? = null)

/**
 * One entry of the event history.
 *
 * @param count how often the same thing happened in a row ([lastAt] is the latest occurrence);
 *   repeats are merged so that e.g. a crash-looping app cannot push everything else out.
 */
data class AppEvent(
    val id: Long,
    val at: Long,
    val category: EventCategory,
    val level: EventLevel,
    val title: String,
    val detail: String? = null,
    val apps: List<EventApp> = emptyList(),
    val count: Int = 1,
    val lastAt: Long = at
) {
    val isProblem: Boolean get() = level == EventLevel.WARNING || level == EventLevel.ERROR

    /** Same occurrence again, apart from its time. */
    fun isRepeatOf(other: AppEvent): Boolean =
        category == other.category && level == other.level && title == other.title &&
            detail == other.detail && apps == other.apps

    /** Case-insensitive text search over everything that is displayed. */
    fun matches(query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        return title.contains(q, ignoreCase = true) ||
            detail?.contains(q, ignoreCase = true) == true ||
            apps.any {
                it.label.contains(q, ignoreCase = true) ||
                    it.packageName.contains(q, ignoreCase = true) ||
                    it.note?.contains(q, ignoreCase = true) == true
            }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("at", at)
        put("cat", category.name)
        put("lvl", level.name)
        put("title", title)
        detail?.let { put("detail", it) }
        if (apps.isNotEmpty()) {
            val array = JSONArray()
            apps.forEach { app ->
                array.put(JSONObject().apply {
                    put("p", app.packageName)
                    put("l", app.label)
                    app.note?.let { put("n", it) }
                })
            }
            put("apps", array)
        }
        if (count > 1) {
            put("n", count)
            put("last", lastAt)
        }
    }

    companion object {
        /** Null for entries this version does not understand (skipped, never fatal). */
        fun fromJson(json: JSONObject): AppEvent? = try {
            val at = json.getLong("at")
            val array = json.optJSONArray("apps") ?: JSONArray()
            AppEvent(
                id = json.getLong("id"),
                at = at,
                category = EventCategory.valueOf(json.getString("cat")),
                level = EventLevel.valueOf(json.getString("lvl")),
                title = json.getString("title"),
                detail = json.optString("detail").ifEmpty { null },
                apps = (0 until array.length()).map { i ->
                    val app = array.getJSONObject(i)
                    EventApp(app.getString("p"), app.getString("l"), app.optString("n").ifEmpty { null })
                },
                count = json.optInt("n", 1),
                lastAt = json.optLong("last", at)
            )
        } catch (_: Exception) {
            null
        }
    }
}

/** Filter of the Events tab. No selected categories = all of them. */
data class EventFilter(
    val query: String = "",
    val categories: Set<EventCategory> = emptySet(),
    val problemsOnly: Boolean = false
) {
    val isActive: Boolean get() = query.isNotBlank() || categories.isNotEmpty() || problemsOnly

    fun apply(events: List<AppEvent>): List<AppEvent> = events.filter { event ->
        (categories.isEmpty() || event.category in categories) &&
            (!problemsOnly || event.isProblem) &&
            event.matches(query)
    }
}
