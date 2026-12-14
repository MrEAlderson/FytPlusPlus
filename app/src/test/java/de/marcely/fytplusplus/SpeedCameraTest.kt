package de.marcely.fytplusplus

import de.marcely.fytplusplus.canbus.tunnel.BlitzerDeSource
import de.marcely.fytplusplus.canbus.tunnel.CanboxExtra
import de.marcely.fytplusplus.canbus.tunnel.CanboxFrames
import de.marcely.fytplusplus.canbus.tunnel.CanboxPlanner
import de.marcely.fytplusplus.canbus.tunnel.CanboxProtocol
import de.marcely.fytplusplus.canbus.tunnel.CarSnapshot
import de.marcely.fytplusplus.canbus.tunnel.SpeedCamera
import de.marcely.fytplusplus.canbus.tunnel.SpeedCamera.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeedCameraTest {
    private fun hex(data: ByteArray) = data.joinToString(" ") { "%02x".format(it) }

    @Test
    fun speedInfo_withoutCamera_isTheRecordedLimit() {
        assertEquals("00 0c 00 00 00 00 94 32", hex(CanboxFrames.speedInfo(50, false, null)))
    }

    @Test
    fun speedInfo_putsTheCameraIntoItsNibble() {
        assertEquals("07 0c 00 00 00 00 94 32", hex(CanboxFrames.speedInfo(50, false, SpeedCamera(Kind.FIXED, 70))))
        assertEquals("50 0c 00 00 00 00 04 00", hex(CanboxFrames.speedInfo(null, false, SpeedCamera(Kind.MOBILE, 50))))
        assertEquals("00 3c 00 00 00 00 94 32", hex(CanboxFrames.speedInfo(50, false, SpeedCamera(Kind.RED_LIGHT, 30))))
        // Section control is sent as a fixed camera; without its own limit, the road's counts.
        assertEquals("05 0c 00 00 00 00 94 32", hex(CanboxFrames.speedInfo(50, false, SpeedCamera(Kind.SECTION))))
        // 30 mph is 48 km/h.
        assertEquals("05 0c 00 00 00 00 98 1e", hex(CanboxFrames.speedInfo(30, true, SpeedCamera(Kind.FIXED))))
        assertEquals("00 0c 01 00 00 00 04 00", hex(CanboxFrames.speedInfo(null, false, SpeedCamera(Kind.FIXED))))
        assertEquals("00 0c 01 00 00 00 04 00", hex(CanboxFrames.speedInfo(null, false, SpeedCamera(Kind.OTHER, 80))))
        assertEquals("0f 0c 00 00 00 00 04 00", hex(CanboxFrames.speedInfo(null, false, SpeedCamera(Kind.FIXED, 250))))
    }

    @Test
    fun planner_sendsOnlyWhatIsTicked() {
        val car = CarSnapshot(speedLimit = 50, speedCamera = SpeedCamera(Kind.FIXED, 70))
        val slot = CanboxProtocol.slot(0x1E5)
        fun plan(vararg extras: CanboxExtra) = hex(CanboxPlanner.plan(extras.toSet(), car, emptyMap()).frames.getValue(slot))
        assertEquals("00 0c 00 00 00 00 94 32", plan(CanboxExtra.SPEED_LIMIT))
        assertEquals("07 0c 00 00 00 00 04 00", plan(CanboxExtra.SPEED_CAMERA))
        assertEquals("07 0c 00 00 00 00 94 32", plan(CanboxExtra.SPEED_LIMIT, CanboxExtra.SPEED_CAMERA))
    }

    @Test
    fun blitzerDe_warningIsParsed() {
        fun parse(icon: String?, text: String, progress: Int? = null) = BlitzerDeSource.parseWarning(icon, text, progress)
        assertEquals(SpeedCamera(Kind.FIXED, 70, 300), parse("ic_notification_warning_fest", "70 km/h • 300m • Hauptstraße"))
        assertEquals(SpeedCamera(Kind.MOBILE, 50, 1000), parse("ic_notification_warning_mobil", "50 km/h • 1000m • B 27"))
        assertEquals(SpeedCamera(Kind.RED_LIGHT, null, 120), parse("ic_notification_warning_rotlicht", "120m • Ring"))
        assertEquals(SpeedCamera(Kind.SECTION, 100, 50), parse("ic_notification_warning_abschnitt", "100 km/h • 50m • A 8"))
        // Hazards have no speed; the street may be missing, in the app's language.
        assertEquals(SpeedCamera(Kind.OTHER, null, 400), parse("ic_notification_warning_stau", "400m • Kein Straßenname"))
        // A street with a number in it isn't the distance.
        assertEquals(SpeedCamera(Kind.FIXED, 30, 80), parse("ic_notification_warning_fest", "30 km/h • 80m • 5m-Weg"))
        // A newer version's icon, or none: the text decides.
        assertEquals(SpeedCamera(Kind.FIXED, 60, 200), parse(null, "60 km/h • 200m • X"))
        assertEquals(SpeedCamera(Kind.OTHER, null, 250), parse("ic_new_thing", "Something", progress = 750))
        assertNull(parse(null, "Blitzer.de is running"))
    }
}
