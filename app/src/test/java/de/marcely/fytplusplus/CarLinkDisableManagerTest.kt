package de.marcely.fytplusplus

import de.marcely.fytplusplus.util.CarLinkDisableManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLinkDisableManagerTest {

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
