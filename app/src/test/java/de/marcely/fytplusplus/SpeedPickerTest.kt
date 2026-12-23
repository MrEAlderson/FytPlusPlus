package de.marcely.fytplusplus

import de.marcely.fytplusplus.ui.audio.SpeedMode
import de.marcely.fytplusplus.ui.audio.SpeedPicker
import de.marcely.fytplusplus.ui.audio.SpeedPicker.Pick
import de.marcely.fytplusplus.ui.audio.SpeedSource.CAR
import de.marcely.fytplusplus.ui.audio.SpeedSource.GPS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedPickerTest {
    private val picker = SpeedPicker()
    private var now = 1_000_000L

    /** A second each, with GPS at [gps] and the car at [car]. */
    private fun drive(seconds: Int, gps: Int?, car: Float?) = repeat(seconds) {
        now += 1000
        car?.let { picker.onCar(it, now) }
        gps?.let { picker.onGps(it, now) }
    }

    private fun pick() = picker.pick(now)

    @Test
    fun `nothing before the first speed`() = assertNull(pick())

    @Test
    fun `a canbox without speed leaves it to GPS`() {
        drive(30, gps = 80, car = null)
        assertEquals(Pick(80f, GPS), pick())
        // Reports the 0 it started with, forever.
        drive(30, gps = 80, car = 0f)
        assertEquals(Pick(80f, GPS), pick())
        assertFalse(picker.isCarIgnored)
    }

    @Test
    fun `the car's own speed is preferred, also when it stops`() {
        drive(5, gps = 78, car = 81.5f)
        assertEquals(Pick(81.5f, CAR), pick())
        drive(2, gps = 30, car = 0f)
        assertEquals(Pick(0f, CAR), pick())
    }

    @Test
    fun `it goes on in a tunnel`() {
        drive(20, gps = 100, car = 100f)
        // GPS is stuck without an update, while the car slows down. Then it gives up.
        drive(15, gps = null, car = 60f)
        drive(60, gps = 0, car = 60f)
        assertEquals(Pick(60f, CAR), pick())
    }

    @Test
    fun `GPS takes over when the canbox goes silent or does not know`() {
        drive(5, gps = 50, car = 50f)
        drive(3, gps = 50, car = null)
        assertEquals(CAR, pick()?.source)
        drive(20, gps = 70, car = null)
        assertEquals(Pick(70f, GPS), pick())
        drive(1, gps = 70, car = 71f)
        assertEquals(CAR, pick()?.source)
        picker.onCar(null, now)
        assertEquals(GPS, pick()?.source)
    }

    @Test
    fun `a canbox that goes silent in a tunnel counts for half a minute`() {
        drive(5, gps = 50, car = 50f)
        drive(30, gps = 0, car = null)
        assertEquals(Pick(50f, CAR), pick())
        drive(1, gps = 0, car = null)
        assertEquals(Pick(0f, GPS), pick())
    }

    @Test
    fun `a speed in mph is ignored, until it fits again`() {
        drive(7, gps = 100, car = 62f)
        assertFalse(picker.isCarIgnored)
        drive(1, gps = 100, car = 62f)
        assertTrue(picker.isCarIgnored)
        assertEquals(Pick(100f, GPS), pick())
        // Standing proves nothing.
        drive(60, gps = 0, car = 0f)
        assertTrue(picker.isCarIgnored)
        drive(8, gps = 100, car = 101f)
        assertEquals(Pick(101f, CAR), pick())
    }

    @Test
    fun `GPS lagging behind while braking is no contradiction`() {
        drive(20, gps = 100, car = 100f)
        drive(3, gps = 90, car = 30f)
        drive(1, gps = 30, car = 28f)
        drive(3, gps = 90, car = 30f)
        assertFalse(picker.isCarIgnored)
    }

    @Test
    fun `GPS only never uses the car`() {
        picker.mode = SpeedMode.GPS
        drive(5, gps = 50, car = 52f)
        assertEquals(Pick(50f, GPS), pick())
        drive(5, gps = 0, car = 52f)
        assertEquals(Pick(0f, GPS), pick())
    }

    @Test
    fun `CAN only never uses GPS`() {
        picker.mode = SpeedMode.CAN
        drive(5, gps = 50, car = null)
        assertNull(pick())
        // What the user asked for, plausible or not.
        drive(20, gps = 100, car = 62f)
        assertEquals(Pick(62f, CAR), pick())
        assertFalse(picker.isCarIgnored)
        drive(31, gps = 100, car = null)
        assertNull(pick())
    }

    @Test
    fun `another canbox starts over`() {
        drive(20, gps = 100, car = 62f)
        picker.forgetCar()
        assertFalse(picker.isCarIgnored)
        assertEquals(Pick(100f, GPS), pick())
    }
}
