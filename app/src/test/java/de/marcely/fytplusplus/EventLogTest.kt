package de.marcely.fytplusplus

import de.marcely.fytplusplus.events.AppEvent
import de.marcely.fytplusplus.events.EventApp
import de.marcely.fytplusplus.events.EventCategory
import de.marcely.fytplusplus.events.EventFilter
import de.marcely.fytplusplus.events.EventLevel
import de.marcely.fytplusplus.events.EventLog
import de.marcely.fytplusplus.ui.events.groupByDay
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
class EventLogTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val maps = EventApp("com.maps", "Maps", "had been closed")

    private fun event(
        id: Long,
        at: Long,
        category: EventCategory = EventCategory.AUTO_START,
        level: EventLevel = EventLevel.SUCCESS,
        title: String = "Started 1 item",
        apps: List<EventApp> = emptyList()
    ) = AppEvent(id, at, category, level, title, apps = apps)

    @Before
    fun setUp() = EventLog.resetForTesting()

    @After
    fun tearDown() = EventLog.resetForTesting()

    @Test
    fun json_roundTrip() {
        val original = AppEvent(
            3, 1000, EventCategory.WIFI, EventLevel.WARNING, "Title", "Line \"one\"\nline two", listOf(maps, EventApp("a", "b")), 4, 2000
        )
        assertEquals(original, AppEvent.fromJson(original.toJson()))
        // One event per line: text must never break the line format.
        assertFalse(original.toJson().toString().contains('\n'))
    }

    @Test
    fun parse_skipsDamagedLines() {
        val good = event(1, 5).toJson().toString()
        assertEquals(1, EventLog.parse(listOf(good.dropLast(4), "", good, "{\"id\":1}")).size)
    }

    @Test
    fun merge_countsRepeats() {
        val list = EventLog.merge(listOf(event(1, 1000)), event(2, 2000))
        assertEquals(1, list.size)
        assertEquals(2, list[0].count)
        assertEquals(1000, list[0].at)
        assertEquals(2000, list[0].lastAt)
    }

    @Test
    fun merge_keepsDifferentOrLaterEventsSeparate() {
        val first = listOf(event(1, 1000))
        assertEquals(2, EventLog.merge(first, event(2, 2000, title = "Other")).size)
        assertEquals(2, EventLog.merge(first, event(2, 2000, apps = listOf(maps))).size)
        assertEquals(2, EventLog.merge(first, event(2, 1001 + EventLog.MERGE_WINDOW_MS)).size)
    }

    @Test
    fun merge_alternatingProblemsDoNotFloodTheList() {
        var list = emptyList<AppEvent>()
        repeat(50) { i ->
            list = EventLog.merge(list, event(i + 1L, i * 1000L, level = EventLevel.ERROR, title = if (i % 2 == 0) "A" else "B"))
        }
        assertEquals(2, list.size)
        assertEquals(50, list.sumOf { it.count })
    }

    @Test
    fun merge_neverJoinsSeparateTrips() {
        fun car(id: Long, title: String) = event(id, id * 1000, EventCategory.CAR, EventLevel.INFO, title)
        var list = emptyList<AppEvent>()
        list = EventLog.merge(list, car(1, "Car switched on"))
        list = EventLog.merge(list, car(2, "Car switched off"))
        list = EventLog.merge(list, car(3, "Car switched on"))
        assertEquals(listOf(3L, 2L, 1L), list.map { it.id })
    }

    @Test
    fun merge_isBounded() {
        var list = emptyList<AppEvent>()
        repeat(EventLog.MAX_EVENTS + 20) { list = EventLog.merge(list, event(it + 1L, 0, title = "t$it")) }
        assertEquals(EventLog.MAX_EVENTS, list.size)
        assertEquals("t${EventLog.MAX_EVENTS + 19}", list.first().title)
    }

    @Test
    fun load_keepsEventsRecordedBeforeIt() {
        val file = folder.newFile("events.jsonl")
        file.writeText(event(10, 1, title = "Stored").toJson().toString())
        EventLog.add(EventCategory.CAR, EventLevel.INFO, "Early")
        EventLog.load(file)
        EventLog.add(EventCategory.CAR, EventLevel.INFO, "Late")

        val events = EventLog.events.value
        assertEquals(listOf("Late", "Early", "Stored"), events.map { it.title })
        assertEquals(3, events.map { it.id }.distinct().size)

        EventLog.save()
        assertEquals(events, EventLog.parse(file.readLines()))
        // Saving again replaces the existing file.
        EventLog.add(EventCategory.CAR, EventLevel.INFO, "Newest")
        EventLog.save()
        assertEquals("Newest", EventLog.parse(file.readLines()).first().title)
    }

    @Test
    fun load_purgesAnOversizedStoredHistory() {
        val file = folder.newFile("events.jsonl")
        val total = EventLog.MAX_EVENTS + 50
        // Newest first, as stored.
        file.writeText((total downTo 1).joinToString("\n") { event(it.toLong(), it * 1000L).toJson().toString() })

        EventLog.load(file)

        val kept = EventLog.parse(file.readLines())
        assertEquals(EventLog.MAX_EVENTS, file.readLines().size)
        assertEquals(total.toLong(), kept.first().id)
        assertEquals(51L, kept.last().id)
    }

    @Test
    fun filter_combinesCategorySearchAndProblems() {
        val events = listOf(
            event(1, 1, apps = listOf(maps)),
            event(2, 2, level = EventLevel.ERROR, title = "Could not start 1 item", apps = listOf(maps)),
            event(3, 3, category = EventCategory.WIFI, level = EventLevel.WARNING, title = "Wi-Fi not connected")
        )
        fun ids(filter: EventFilter) = filter.apply(events).map { it.id }

        assertEquals(listOf(1L, 2L, 3L), ids(EventFilter()))
        assertEquals(listOf(1L, 2L), ids(EventFilter(query = " maps ")))
        assertEquals(listOf(3L), ids(EventFilter(categories = setOf(EventCategory.WIFI))))
        assertEquals(listOf(2L, 3L), ids(EventFilter(problemsOnly = true)))
        assertEquals(listOf(2L), ids(EventFilter("COM.MAPS", setOf(EventCategory.AUTO_START), true)))
        assertFalse(EventFilter().isActive)
        assertTrue(EventFilter(problemsOnly = true).isActive)
    }

    @Test
    fun groupByDay_labelsTodayAndYesterday() {
        val now = Calendar.getInstance().apply { set(2026, Calendar.JANUARY, 1, 12, 0, 0) }.timeInMillis
        val day = 24 * 60 * 60_000L
        val groups = groupByDay(listOf(event(4, now), event(3, now - 60_000), event(2, now - day), event(1, now - 3 * day)), now)
        assertEquals(listOf("Today", "Yesterday"), groups.take(2).map { it.first })
        assertEquals(listOf(2, 1, 1), groups.map { it.second.size })
    }
}
