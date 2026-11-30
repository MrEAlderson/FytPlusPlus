package de.marcely.fytplusplus

import de.marcely.fytplusplus.util.CarLinkDisableManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CarLinkDisableManagerTest {

    private val carlink = "com.syu.carlink"
    private val otherApp = "com.other.app"

    @Test
    fun parseList_readsJsonArray() {
        assertEquals(listOf(carlink), CarLinkDisableManager.parseList("[\"com.syu.carlink\"]"))
        assertEquals(listOf(otherApp, carlink), CarLinkDisableManager.parseList("[\"com.other.app\",\"com.syu.carlink\"]"))
    }

    @Test
    fun parseList_emptyValueIsEmptyList() {
        assertEquals(emptyList<String>(), CarLinkDisableManager.parseList(""))
        assertEquals(emptyList<String>(), CarLinkDisableManager.parseList("  "))
    }

    @Test
    fun parseList_unexpectedFormatIsNull() {
        assertNull(CarLinkDisableManager.parseList("com.syu.carlink"))
        assertNull(CarLinkDisableManager.parseList("[1,2]"))
        assertNull(CarLinkDisableManager.parseList("{\"a\":1}"))
    }

    @Test
    fun add_addsCarlinkAndKeepsOthers() {
        val list = listOf(otherApp)
        val updated = CarLinkDisableManager.withPackage(list, carlink, disable = true)
        val value = CarLinkDisableManager.serializeList(updated)
        assertEquals("[\"com.other.app\",\"com.syu.carlink\"]", value)
    }

    @Test
    fun add_isIdempotent() {
        val list = listOf(otherApp, carlink)
        assertEquals(list, CarLinkDisableManager.withPackage(list, carlink, disable = true))
    }

    @Test
    fun remove_removesCarlinkAndKeepsOthers() {
        val list = listOf(otherApp, carlink)
        val updated = CarLinkDisableManager.withPackage(list, carlink, disable = false)
        assertEquals(listOf(otherApp), updated)
        assertEquals("[\"com.other.app\"]", CarLinkDisableManager.serializeList(updated))
    }

    @Test
    fun remove_lastEntryGivesEmptyList() {
        val list = listOf(carlink)
        val updated = CarLinkDisableManager.withPackage(list, carlink, disable = false)
        assertEquals(emptyList<String>(), updated)
    }

    @Test
    fun parsePids_findsAllCarLinkProcessesOnly() {
        val ps = """
              PID NAME
              812 com.syu.ms
             1543 com.syu.carlink
             1600 com.syu.carlink:remote
             1700 com.syu.carlinkother
             1800 grep
        """.trimIndent()
        assertEquals(listOf(1543, 1600), CarLinkDisableManager.parsePids(ps))
        assertEquals(emptyList<Int>(), CarLinkDisableManager.parsePids(""))
    }

    @Test
    fun listsCarLink_needsExactPackage() {
        assertTrue(CarLinkDisableManager.listsCarLink("package:com.syu.carlink\n"))
        assertFalse(CarLinkDisableManager.listsCarLink("package:com.syu.carlink.helper\n"))
        assertFalse(CarLinkDisableManager.listsCarLink(""))
    }
}
