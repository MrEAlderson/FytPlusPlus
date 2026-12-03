package de.marcely.fytplusplus.events

import android.content.Context
import android.util.Log
import de.marcely.fytplusplus.util.AppScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * History of what FYT++ did, shown in the Events tab. Only things that happened are recorded:
 * a check that found nothing to do is not an event.
 *
 * Stored as one JSON object per line and written right away (the unit can lose power at any time).
 * Newest first. The order is that of recording, not of the clock: a head unit's clock can be wrong
 * right after a boot.
 */
object EventLog {
    private const val TAG = "EventLog"
    private const val FILE_NAME = "events.jsonl"
    /** Only the newest ones are kept; older ones are dropped, also from the stored file. */
    internal const val MAX_EVENTS = 100

    /** A repeat later than this after the previous occurrence is listed as a new event. */
    internal const val MERGE_WINDOW_MS = 60 * 60_000L

    private const val MERGE_LOOK_BACK = 4

    /** One writer at a time, in order. */
    private val writer = Dispatchers.IO.limitedParallelism(1)

    private val lock = Any()

    /** Held for a whole [save]: all saves share one temporary file, and an older one must not finish last. */
    private val saveLock = Any()

    /** Guarded by [lock]; null until [load] has read the stored history. */
    private var file: File? = null

    private val _events = MutableStateFlow<List<AppEvent>>(emptyList())
    val events: StateFlow<List<AppEvent>> = _events.asStateFlow()

    /** Loads the stored history in the background. Events recorded before that are kept. */
    fun init(context: Context) {
        val appContext = context.applicationContext ?: context
        AppScope.scope.launch(writer) { load(File(appContext.filesDir, FILE_NAME)) }
    }

    fun add(
        category: EventCategory,
        level: EventLevel,
        title: String,
        detail: String? = null,
        apps: List<EventApp> = emptyList()
    ) {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val current = _events.value
            val event = AppEvent((current.maxOfOrNull { it.id } ?: 0L) + 1, now, category, level, title, detail, apps)
            _events.value = merge(current, event)
        }
        AppScope.scope.launch(writer) { save() }
    }

    fun clear() {
        synchronized(lock) { _events.value = emptyList() }
        AppScope.scope.launch(writer) { save() }
    }

    /**
     * [list] (newest first) with [event] added, or counted onto the newest one if it is a repeat.
     * Auto-start problems are also matched a few entries back: an app that crashes over and over can
     * alternate between two messages.
     */
    internal fun merge(list: List<AppEvent>, event: AppEvent): List<AppEvent> {
        val lookBack = if (event.category == EventCategory.AUTO_START && event.isProblem) MERGE_LOOK_BACK else 1
        val index = list.take(lookBack).indexOfFirst {
            event.isRepeatOf(it) && event.at - it.lastAt in 0..MERGE_WINDOW_MS
        }
        if (index >= 0) {
            val previous = list[index]
            return listOf(previous.copy(count = previous.count + 1, lastAt = event.at)) +
                list.filterIndexed { i, _ -> i != index }
        }
        return (listOf(event) + list).take(MAX_EVENTS)
    }

    internal fun load(source: File) {
        val lines = try {
            if (source.exists()) source.readLines() else emptyList()
        } catch (e: Exception) {
            Log.w(TAG, "Could not read the event history", e)
            emptyList()
        }
        val stored = parse(lines)
        val hadEarlyEvents: Boolean
        synchronized(lock) {
            if (file != null) return
            file = source
            // Recorded between process start and now: newer than everything stored.
            val early = _events.value
            hadEarlyEvents = early.isNotEmpty()
            val offset = stored.maxOfOrNull { it.id } ?: 0L
            _events.value = (early.map { it.copy(id = it.id + offset) } + stored).take(MAX_EVENTS)
        }
        // A longer history (stored by an older version) is cut down right away, not at the next event.
        if (hadEarlyEvents || lines.size > MAX_EVENTS) save()
    }

    /** Parses stored lines (newest first). Damaged lines are skipped. */
    internal fun parse(lines: List<String>): List<AppEvent> = lines.mapNotNull { line ->
        if (line.isBlank()) return@mapNotNull null
        try {
            AppEvent.fromJson(JSONObject(line))
        } catch (_: Exception) {
            null
        }
    }.distinctBy { it.id }.take(MAX_EVENTS)

    internal fun save(): Unit = synchronized(saveLock) {
        val target: File
        val snapshot: List<AppEvent>
        synchronized(lock) {
            // Before load() finished nothing may be written: it would replace the stored history.
            target = file ?: return
            snapshot = _events.value
        }
        try {
            // Written aside and renamed, so a power cut never leaves half a file.
            val temp = File(target.path + ".tmp")
            temp.outputStream().use { out ->
                out.write(snapshot.joinToString("\n") { it.toJson().toString() }.toByteArray())
                out.fd.sync()
            }
            // Not File.renameTo: it does not replace an existing file on every platform.
            Files.move(
                temp.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING
            )
        } catch (e: Exception) {
            Log.w(TAG, "Could not write the event history", e)
        }
    }

    @androidx.annotation.VisibleForTesting
    internal fun resetForTesting() {
        synchronized(lock) {
            _events.value = emptyList()
            file = null
        }
    }
}
