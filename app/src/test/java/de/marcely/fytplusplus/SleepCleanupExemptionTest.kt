package de.marcely.fytplusplus

import de.marcely.fytplusplus.util.SleepCleanupExemption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SleepCleanupExemptionTest {

    private val pkg = "de.marcely.fytplusplus"

    /** Stock value on a real DUDU7 (firmware DUDU7870_2609291559). */
    private val stockDudu7 = "[\"com.dudu.autoui\"]"

    @Test
    fun parseList_readsStockDudu7Value() {
        assertEquals(listOf("com.dudu.autoui"), SleepCleanupExemption.parseList(stockDudu7))
    }

    @Test
    fun parseList_emptyValueIsEmptyList() {
        assertEquals(emptyList<String>(), SleepCleanupExemption.parseList(""))
        assertEquals(emptyList<String>(), SleepCleanupExemption.parseList("  "))
    }

    @Test
    fun parseList_unexpectedFormatIsNull() {
        // Never modify a value we don't understand.
        assertNull(SleepCleanupExemption.parseList("com.dudu.autoui"))
        assertNull(SleepCleanupExemption.parseList("[1,2]"))
        assertNull(SleepCleanupExemption.parseList("{\"a\":1}"))
    }

    @Test
    fun add_keepsExistingEntriesAndUsesFirmwareFormat() {
        val updated = SleepCleanupExemption.withPackage(SleepCleanupExemption.parseList(stockDudu7)!!, pkg, exempt = true)
        val value = SleepCleanupExemption.serializeList(updated)
        assertEquals("[\"com.dudu.autoui\",\"de.marcely.fytplusplus\"]", value)
        assertTrue(value.length <= SleepCleanupExemption.MAX_PROP_VALUE_LENGTH)
    }

    @Test
    fun add_isIdempotent() {
        val list = listOf("com.dudu.autoui", pkg)
        assertEquals(list, SleepCleanupExemption.withPackage(list, pkg, exempt = true))
    }

    @Test
    fun remove_restoresStockValue() {
        val list = listOf("com.dudu.autoui", pkg)
        val updated = SleepCleanupExemption.withPackage(list, pkg, exempt = false)
        assertEquals(stockDudu7, SleepCleanupExemption.serializeList(updated))
    }

    @Test
    fun remove_lastEntryGivesEmptyArray() {
        assertEquals("[]", SleepCleanupExemption.serializeList(SleepCleanupExemption.withPackage(listOf(pkg), pkg, exempt = false)))
    }
}
