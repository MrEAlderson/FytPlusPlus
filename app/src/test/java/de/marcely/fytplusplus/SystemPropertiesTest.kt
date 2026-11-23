package de.marcely.fytplusplus

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@RunWith(RobolectricTestRunner::class)
class SystemPropertiesTest {

    @Before
    fun setUp() {
        FytPlatformChecker.mockSupported = null
    }

    @Test
    fun testSystemPropertiesGetNonExistentKey() {
        // The real framework returns "" for a missing key (the stubbed android.jar made this null).
        assertTrue(SystemProperties.get("non.existent.property.key").isNullOrEmpty())
        assertFalse(SystemProperties.exists("non.existent.property.key"))
        assertEquals("default", SystemProperties.get("non.existent.property.key", "default"))
        assertFalse(SystemProperties.getBoolean("non.existent.property.key", false))
        assertEquals(42, SystemProperties.getInt("non.existent.property.key", 42))
        assertEquals(100L, SystemProperties.getLong("non.existent.property.key", 100L))
    }

    @Test
    fun testFytPlatformCheckerMockOverride() {
        FytPlatformChecker.mockSupported = true
        assertTrue(FytPlatformChecker.isSupportedDevice(allowOverride = true))
        assertFalse(FytPlatformChecker.isSupportedDevice(allowOverride = false))

        FytPlatformChecker.mockSupported = false
        assertFalse(FytPlatformChecker.isSupportedDevice(allowOverride = true))
        assertFalse(FytPlatformChecker.isSupportedDevice(allowOverride = false))
    }
}
