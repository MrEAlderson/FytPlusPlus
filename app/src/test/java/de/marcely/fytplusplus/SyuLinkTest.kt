package de.marcely.fytplusplus

import android.app.Application
import android.content.ComponentName
import android.os.Binder
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import androidx.test.core.app.ApplicationProvider
import de.marcely.fytplusplus.canbus.SyuLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** [SyuLink] against a stand-in for com.syu.ms. */
@RunWith(RobolectricTestRunner::class)
class SyuLinkTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val updates = CopyOnWriteArrayList<Triple<Int, Int, Int?>>()
    private val states = CopyOnWriteArrayList<SyuLink.Status>()

    /** One IRemoteModule: answers a registration at once with the update code as value, as ms does. */
    private class FakeModule : Binder() {
        val callbacks = CopyOnWriteArrayList<Pair<IBinder, Int>>()
        val commands = CopyOnWriteArrayList<Pair<Int, List<Int>>>()

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            data.enforceInterface("com.syu.ipc.IRemoteModule")
            when (code) {
                FIRST_CALL_TRANSACTION -> commands += data.readInt() to data.createIntArray()!!.toList()
                FIRST_CALL_TRANSACTION + 2 -> {
                    val entry = data.readStrongBinder() to data.readInt()
                    callbacks += entry
                    send(entry.first, entry.second, entry.second)
                }
                FIRST_CALL_TRANSACTION + 3 -> callbacks -= data.readStrongBinder() to data.readInt()
            }
            return true
        }

        fun send(callback: IBinder, updateCode: Int, value: Int) {
            val data = Parcel.obtain()
            data.writeInterfaceToken("com.syu.ipc.IModuleCallback")
            data.writeInt(updateCode)
            data.writeIntArray(intArrayOf(value))
            data.writeFloatArray(null)
            data.writeStringArray(null)
            callback.transact(FIRST_CALL_TRANSACTION, data, null, FLAG_ONEWAY)
            data.recycle()
        }
    }

    private class FakeToolkit(val module: (Int) -> IBinder?) : Binder() {
        val asked = CopyOnWriteArrayList<Int>()

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            data.enforceInterface("com.syu.ipc.IRemoteToolkit")
            val id = data.readInt()
            asked += id
            val binder = module(id)
            reply!!.writeNoException()
            reply.writeStrongBinder(binder)
            return true
        }
    }

    @Before
    fun setUp() {
        updates.clear()
        states.clear()
    }

    private fun serve(toolkit: IBinder) =
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName("com.syu.ms", "Toolkit"), toolkit)

    private fun link(modules: Map<Int, List<Int>>, needsAll: Boolean = true) = SyuLink(
        app, "Test", modules, needsAll, onStatus = { status, _ -> states += status }
    ) { module, code, ints, _ -> updates += Triple(module, code, ints?.firstOrNull()) }

    private fun await(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            assertTrue("Timed out waiting for: $what", System.nanoTime() < deadline)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    @Test
    fun connect_registersAndCommandsGoThrough_disconnectUnregisters() {
        val sound = FakeModule()
        serve(FakeToolkit { sound })
        val link = link(mapOf(4 to listOf(2, 3)))
        assertFalse(link.send(4, 0, 1))
        assertTrue(link.connect())
        await("connected") { states.lastOrNull() == SyuLink.Status.CONNECTED }
        assertEquals(listOf(Triple(4, 2, 2), Triple(4, 3, 3)), updates.toList())
        assertTrue(link.send(4, 57, 0))
        assertEquals(listOf(57 to listOf(0)), sound.commands.toList())

        val callback = sound.callbacks.first().first
        link.disconnect()
        assertTrue(sound.callbacks.isEmpty())
        assertEquals(SyuLink.Status.DISCONNECTED, states.last())
        assertFalse(link.send(4, 0, 1))
        // An update that was still on its way.
        sound.send(callback, 2, 99)
        assertEquals(2, updates.size)
    }

    /** SpeedVolume switches the firmware's own compensation off as soon as it hears of it. */
    @Test
    fun commandSentFromTheFirstUpdate_goesThrough() {
        val sound = FakeModule()
        serve(FakeToolkit { sound })
        lateinit var link: SyuLink
        var isSent: Boolean? = null
        link = SyuLink(app, "Test", mapOf(4 to listOf(57))) { _, _, _, _ -> isSent = link.send(4, 57, 0) }
        link.connect()
        await("the answer") { isSent != null }
        assertEquals(true, isSent)
        assertEquals(1, sound.commands.size)
        link.disconnect()
    }

    @Test
    fun missingModule_isAskedForAgain_andNothingIsRegisteredBefore() {
        val main = FakeModule()
        val sound = FakeModule()
        var isMainThere = false
        val toolkit = FakeToolkit { if (it == 4) sound else main.takeIf { isMainThere } }
        serve(toolkit)
        val link = link(mapOf(4 to listOf(2), 0 to listOf(101)))
        link.connect()
        await("the first attempt") { states.lastOrNull() == SyuLink.Status.FAILED }
        assertTrue(sound.callbacks.isEmpty())

        isMainThere = true
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        await("the second attempt") { states.lastOrNull() == SyuLink.Status.CONNECTED }
        assertEquals(listOf(4, 0, 0), toolkit.asked.toList())
        assertEquals(1, sound.callbacks.size)
        link.disconnect()
    }

    /** What BatteryMonitor does once the link has given up. */
    @Test
    fun givenUpLink_canBeConnectedAgain() {
        val main = FakeModule()
        var isMainThere = false
        serve(FakeToolkit { main.takeIf { isMainThere } })
        val link = link(mapOf(0 to listOf(114)))
        link.connect()
        await("the first attempt") { states.lastOrNull() == SyuLink.Status.FAILED }

        isMainThere = true
        link.disconnect()
        assertTrue(link.connect())
        await("the connection") { states.lastOrNull() == SyuLink.Status.CONNECTED }
        assertEquals(listOf(Triple(0, 114, 114)), updates.toList())
        assertEquals(1, main.callbacks.size)
        link.disconnect()
    }

    @Test
    fun withoutNeedsAll_whatIsThereWorks() {
        val radio = FakeModule()
        serve(FakeToolkit { if (it == 1) radio else null })
        val link = link(mapOf(1 to listOf(5), 7 to listOf(1019)), needsAll = false)
        link.connect()
        await("the radio's update") { updates.isNotEmpty() }
        assertEquals(listOf(Triple(1, 5, 5)), updates.toList())
        assertTrue(link.send(1, 0, 0))
        assertFalse(link.send(7, 0, 0))
        link.disconnect()
    }

    @Test
    fun hangingService_blocksNobody_andIsNotRegisteredWithAfterwards() {
        val sound = FakeModule()
        val isAsked = CountDownLatch(1)
        val mayAnswer = CountDownLatch(1)
        serve(FakeToolkit {
            isAsked.countDown()
            mayAnswer.await(10, TimeUnit.SECONDS)
            sound
        })
        val link = link(mapOf(4 to listOf(2)))
        val start = System.nanoTime()
        link.connect()
        await("the question") { isAsked.count == 0L }
        link.disconnect()
        assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start) < 5)

        mayAnswer.countDown()
        // The next one uses the same thread, so the answer above has been dealt with once it is connected.
        val next = link(mapOf(4 to listOf(3)))
        next.connect()
        await("the next link") { states.lastOrNull() == SyuLink.Status.CONNECTED }
        assertEquals(listOf(3), sound.callbacks.map { it.second })
        next.disconnect()
    }

    @Test
    fun noService_isReportedAndLeavesNothingBound() {
        shadowOf(app).declareActionUnbindable("com.syu.ms.toolkit")
        val link = link(mapOf(4 to listOf(2)))
        assertFalse(link.connect())
        assertEquals(SyuLink.Status.NOT_AVAILABLE, states.last())
        assertTrue(shadowOf(app).boundServiceConnections.isEmpty())
        link.disconnect()
    }
}
