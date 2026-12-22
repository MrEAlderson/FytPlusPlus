package de.marcely.fytplusplus

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import de.marcely.fytplusplus.deepsleep.DeepSleepHook
import de.marcely.fytplusplus.deepsleep.HeldLock
import de.marcely.fytplusplus.deepsleep.HookState
import de.marcely.fytplusplus.deepsleep.HookStatus
import de.marcely.fytplusplus.deepsleep.LockKeeper
import de.marcely.fytplusplus.deepsleep.LockProbe
import de.marcely.fytplusplus.deepsleep.LockSnapshot
import de.marcely.fytplusplus.deepsleep.ParkMark
import de.marcely.fytplusplus.deepsleep.RestartCause
import de.marcely.fytplusplus.deepsleep.SleepFacts
import de.marcely.fytplusplus.deepsleep.SleepMonitor
import de.marcely.fytplusplus.deepsleep.SleepRecord
import de.marcely.fytplusplus.deepsleep.SleepStore
import de.marcely.fytplusplus.deepsleep.SleepVerdict
import de.marcely.fytplusplus.ui.features.DEVELOPER_FEATURES
import de.marcely.fytplusplus.ui.features.deepsleep.formatDuration
import de.marcely.fytplusplus.util.PreferenceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.shadows.ShadowSystemProperties
import java.time.Duration

private const val MIN = 60_000L
private const val HOUR = 60 * MIN

@RunWith(RobolectricTestRunner::class)
class DeepSleepTest {

    // ---------------------------------------------------------------- the lock inside com.syu.ms

    private class FakeLock(var count: Int = 1) : HeldLock {
        override val isHeld get() = count > 0
        override fun acquire() { count++ }
        override fun release() { count-- }
    }

    private val lock = FakeLock()
    private var enabled = true
    private var parked = true
    private val reports = ArrayList<String>()
    private fun keeper(lock: HeldLock = this.lock) = LockKeeper(lock, { enabled }, { parked }, { reports += it.toString() })

    @Test
    fun `releases while parked and takes it back once`() {
        val keeper = keeper()
        keeper.start()
        keeper.onParked()
        keeper.onParked()
        assertEquals(0, lock.count)
        parked = false
        keeper.onAwake()
        keeper.onAwake()
        assertEquals(1, lock.count)
        assertEquals(listOf("ready:0", "released:1", "ready:1"), reports)
    }

    @Test
    fun `leaves the lock alone when switched off or not parked`() {
        enabled = false
        keeper().onParked()
        enabled = true
        parked = false
        keeper().onParked()
        assertEquals(1, lock.count)
        assertTrue(reports.isEmpty())
    }

    @Test
    fun `switching off while released still gives the lock back`() {
        val keeper = keeper()
        keeper.onParked()
        enabled = false
        keeper.onAwake()
        assertEquals(1, lock.count)
    }

    @Test
    fun `a wake-up during the release gives the lock back at once`() {
        var asked = 0
        LockKeeper(lock, { true }, { asked++ == 0 }, { reports += it.toString() }).onParked()
        assertEquals(1, lock.count)
    }

    @Test
    fun `a lock that is held twice is not touched`() {
        val twice = FakeLock(2)
        keeper(twice).onParked()
        assertEquals(2, twice.count)
        assertEquals(listOf("nolock:0"), reports)
    }

    @Test
    fun `hook status survives the property`() {
        assertEquals(HookStatus(HookState.RELEASED, 3), HookStatus.parse(HookStatus(HookState.RELEASED, 3).toString()))
        assertNull(HookStatus.parse(""))
        assertNull(HookStatus.parse(null))
        assertNull(HookStatus.parse("whatever:1"))
    }

    // ---------------------------------------------------------------- dumpsys power

    @Test
    fun `finds the firmware's lock among others`() {
        val snapshot = LockProbe.parse(
            """
            |  PARTIAL_WAKE_LOCK              'WAKE_LOCK' ACQ=-1d23h6m3s12ms LONG (uid=1000 pid=2451)
            |  PARTIAL_WAKE_LOCK              'AudioMix' ACQ=-265ms (uid=1041 pid=700 ws=WorkSource{10100})
            |  PARTIAL_WAKE_LOCK              'Idle app' DISABLED ACQ=-5s0ms (uid=10100 pid=99)
            |--pid--
            |2451
            """.trimMargin()
        )
        assertEquals(47 * HOUR + 6 * MIN + 3012, snapshot.firmwareHeldMs)
        assertEquals(listOf("AudioMix"), snapshot.others)
    }

    @Test
    fun `the same name in another process is not the firmware's lock`() {
        val line = "  PARTIAL_WAKE_LOCK              'WAKE_LOCK' ACQ=-5s0ms (uid=10077 pid=31)\n--pid--\n"
        assertEquals(LockSnapshot(null, listOf("WAKE_LOCK")), LockProbe.parse(line + "2451\n"))
        assertNull(LockProbe.parse(line).firmwareHeldMs) // no com.syu.ms at all
    }

    // ---------------------------------------------------------------- measuring

    private val mark = ParkMark(wall = 1_000_000, elapsed = 5_000, uptime = 4_000, boot = 7, isOn = true, releases = 2)

    @Test
    fun `sleep is what the uptime clock missed`() {
        val record = mark.finish(now = 9, elapsedNow = 5_000 + 8 * HOUR, uptimeNow = 4_000 + 12 * MIN, releasesNow = 3)
        assertEquals(8 * HOUR, record.durationMs)
        assertEquals(8 * HOUR - 12 * MIN, record.sleptMs)
        assertTrue(record.wasReleased)
        assertFalse(mark.finish(9, 5_000 + HOUR, 4_000 + HOUR, releasesNow = 2).wasReleased)
        // com.syu.ms was restarted, and its counter with it
        assertFalse(mark.finish(9, 5_000 + HOUR, 4_000 + HOUR, releasesNow = 0).wasReleased)
    }

    @Test
    fun `restart while the clock is wrong is not judged yet`() {
        assertNull(mark.parkedUntilRestart(now = 500_000, elapsedNow = 20_000))
        assertEquals(2 * HOUR, mark.parkedUntilRestart(mark.wall + 2 * HOUR + 20_000, 20_000))
    }

    @Test
    fun `records and mark survive storage`() {
        val records = listOf(
            SleepRecord(5, 10, 3, true, blockers = listOf("a", "b")),
            SleepRecord(4, 10, 0, false, isRestart = true)
        )
        assertEquals(records, SleepRecord.listFromJson(SleepRecord.listToJson(records)))
        assertEquals(emptyList<SleepRecord>(), SleepRecord.listFromJson("[{"))
        assertEquals(mark, ParkMark.fromJson(mark.toJson()))
        assertNull(ParkMark.fromJson("nonsense"))
    }

    @Test
    fun `the last measurement without help is kept`() {
        val base = SleepRecord(1, HOUR, 0, wasReleased = false)
        val kept = SleepStore.keep(List(30) { SleepRecord(100L - it, HOUR, HOUR, wasReleased = true) } + base)
        assertEquals(base, kept.last())
        assertEquals(100L, kept.first().endedAt)
    }

    // ---------------------------------------------------------------- verdict

    private fun record(share: Double, released: Boolean, at: Long = 100) =
        SleepRecord(at, HOUR, (HOUR * share).toLong(), released)

    private fun verdict(
        isOn: Boolean = false,
        hook: HookStatus? = HookStatus(HookState.READY, 0),
        locks: LockSnapshot? = LockSnapshot(HOUR, emptyList()),
        records: List<SleepRecord> = emptyList(),
        isTripped: Boolean = false
    ) = SleepVerdict.of(SleepFacts(isOn, 50, hook, locks, records, isTripped))

    @Test
    fun `switched off, it says whether there is a problem`() {
        val free = LockSnapshot(null, emptyList())
        assertEquals(SleepVerdict.PROBLEM_LIKELY, verdict())
        assertEquals(SleepVerdict.PROBLEM_CONFIRMED, verdict(records = listOf(record(0.0, false))))
        assertEquals(SleepVerdict.NO_PROBLEM, verdict(locks = free))
        assertEquals(SleepVerdict.NO_PROBLEM, verdict(records = listOf(record(0.95, false))))
        assertEquals(SleepVerdict.OTHER_CAUSE, verdict(locks = free, records = listOf(record(0.0, false))))
        assertEquals(SleepVerdict.UNKNOWN, verdict(locks = null))
        assertEquals(SleepVerdict.TRIPPED, verdict(isTripped = true))
        // Good sleep thanks to the feature doesn't mean the problem is gone.
        assertEquals(SleepVerdict.PROBLEM_LIKELY, verdict(records = listOf(record(0.95, true))))
    }

    @Test
    fun `switched on, it says whether it helps`() {
        assertEquals(SleepVerdict.MODULE_INACTIVE, verdict(isOn = true, hook = null))
        assertEquals(SleepVerdict.UNSUPPORTED, verdict(isOn = true, hook = HookStatus(HookState.NO_LOCK, 0)))
        assertEquals(SleepVerdict.WAITING, verdict(isOn = true))
        assertEquals(SleepVerdict.WAITING, verdict(isOn = true, records = listOf(record(0.0, false, at = 10))))
        assertEquals(SleepVerdict.HELPED, verdict(isOn = true, records = listOf(record(0.97, true))))
        assertEquals(SleepVerdict.HELPED_PARTLY, verdict(isOn = true, records = listOf(record(0.5, true))))
        assertEquals(SleepVerdict.NOT_HELPING, verdict(isOn = true, records = listOf(record(0.01, true))))
        assertEquals(SleepVerdict.NOT_RELEASED, verdict(isOn = true, records = listOf(record(0.0, false))))
    }

    @Test
    fun `only a restart soon after parking is suspicious`() {
        assertEquals(RestartCause.SUSPICIOUS, RestartCause.of(2 * HOUR))
        assertEquals(RestartCause.UNCLEAR, RestartCause.of(48 * HOUR))
        assertEquals(RestartCause.POWER_CUT, RestartCause.of(72 * HOUR))
    }

    // ---------------------------------------------------------------- the whole thing

    private val app: Application = ApplicationProvider.getApplicationContext()

    private fun display(isOn: Boolean) {
        shadowOf(app.getSystemService(Context.POWER_SERVICE) as PowerManager).setIsInteractive(isOn)
        app.sendBroadcast(Intent(if (isOn) Intent.ACTION_SCREEN_ON else Intent.ACTION_SCREEN_OFF))
        shadowOf(app.mainLooper).idle()
    }

    /** The work happens on a background thread. */
    private fun waitUntil(condition: () -> Boolean) {
        repeat(250) {
            if (condition()) return
            Thread.sleep(20)
        }
        throw AssertionError("Timed out")
    }

    @Test
    fun `parking is recorded from the display's broadcasts`() {
        val store = SleepStore(app)
        SleepMonitor.register(app)
        display(false)
        waitUntil { store.mark != null }
        ShadowSystemClock.advanceBy(Duration.ofMillis(SleepMonitor.MIN_DURATION_MS + MIN))
        display(true)
        waitUntil { store.records.isNotEmpty() }
        assertNull(store.mark)
        assertEquals(SleepMonitor.MIN_DURATION_MS + MIN, store.records.single().durationMs)
        assertEquals(0L, store.records.single().sleptMs)
        assertFalse(store.records.single().wasReleased)
    }

    private fun restartedAfter(parkedMs: Long): SleepStore {
        ShadowSystemProperties.override(DeepSleepHook.PROP_ENABLED, "1")
        val store = SleepStore(app)
        val startedAt = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        store.mark = ParkMark(startedAt - parkedMs, 1, 1, boot = 99, isOn = true, releases = 0)
        SleepMonitor.register(app)
        waitUntil { store.mark == null && store.records.isNotEmpty() }
        assertTrue(store.records.single().isRestart)
        return store
    }

    @Test
    fun `switches itself off when the unit restarted soon after parking`() {
        val store = restartedAfter(2 * HOUR)
        waitUntil { store.isTripped }
        assertFalse(SleepMonitor.isOn(app))
    }

    @Test
    fun `switches itself off when the unit was reset right after waking up`() {
        ShadowSystemProperties.override(DeepSleepHook.PROP_ENABLED, "1")
        val store = SleepStore(app)
        store.fragileBoot = 99
        SleepMonitor.register(app)
        waitUntil { store.isTripped }
        assertNull(store.fragileBoot)
    }

    /** Android may hide the property from apps, and right after a start there is no root yet to ask. */
    @Test
    fun `switches itself off even if it can't see whether it is on`() {
        ShadowSystemProperties.override(DeepSleepHook.PROP_ENABLED, "")
        val store = SleepStore(app)
        val startedAt = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        store.mark = ParkMark(startedAt - 2 * HOUR, 1, 1, boot = 99, isOn = true, releases = 0)
        SleepMonitor.register(app)
        waitUntil { store.isTripped }
    }

    @Test
    fun `what the user switched off meanwhile is not switched off again`() {
        ShadowSystemProperties.override(DeepSleepHook.PROP_ENABLED, "0")
        val store = SleepStore(app)
        store.fragileBoot = 99
        SleepMonitor.register(app)
        waitUntil { store.fragileBoot == null }
        display(true) // one more job through the queue
        Thread.sleep(200)
        assertFalse(store.isTripped)
    }

    @Test
    fun `parking remembers that it was on, also without seeing the property`() {
        PreferenceManager.resetForTesting()
        ShadowSystemProperties.override(DeepSleepHook.PROP_ENABLED, "")
        PreferenceManager.getInstance(app).isDeepSleepEnabled = true
        val store = SleepStore(app)
        SleepMonitor.register(app)
        display(false)
        waitUntil { store.mark != null }
        assertTrue(store.mark!!.isOn)
    }

    @Test
    fun `stays on after the regular power cut`() {
        val store = restartedAfter(72 * HOUR)
        display(true) // one more job through the queue
        Thread.sleep(200)
        assertFalse(store.isTripped)
        assertTrue(SleepMonitor.isOn(app))
    }

    @Test
    fun `durations are short and readable`() {
        assertEquals("0 min", formatDuration(59_000))
        assertEquals("12 min", formatDuration(12 * MIN))
        assertEquals("8 h 12 min", formatDuration(8 * HOUR + 12 * MIN))
        assertEquals("1 d 23 h", formatDuration(47 * HOUR + 6 * MIN))
        assertEquals("3 d", formatDuration(72 * HOUR))
    }

    @Test
    fun `developer tools have unique ids`() {
        assertEquals(DEVELOPER_FEATURES.size, DEVELOPER_FEATURES.map { it.id }.toSet().size)
    }
}
