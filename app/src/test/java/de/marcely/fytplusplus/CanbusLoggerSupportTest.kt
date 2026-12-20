package de.marcely.fytplusplus

import de.marcely.fytplusplus.canbus.raise.DecodedFrame
import de.marcely.fytplusplus.canbus.raise.RaiseHyundai
import de.marcely.fytplusplus.canbus.tunnel.CanboxActivity
import de.marcely.fytplusplus.canbus.tunnel.CanboxPlan
import de.marcely.fytplusplus.canbus.tunnel.CanboxProtocol
import de.marcely.fytplusplus.canbus.tunnel.CanboxSender
import de.marcely.fytplusplus.canbus.tunnel.CarBusDecoder
import de.marcely.fytplusplus.ui.canbus.CanbusLogEntry
import de.marcely.fytplusplus.ui.canbus.CanbusLogFile
import de.marcely.fytplusplus.ui.canbus.CanbusLoggerViewModel
import de.marcely.fytplusplus.ui.canbus.ChangeFilter
import de.marcely.fytplusplus.ui.canbus.ChangeFilter.Verdict
import de.marcely.fytplusplus.ui.canbus.FrameStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CanbusLoggerSupportTest {

    @get:Rule
    val folder = TemporaryFolder()

    /** A sniffed frame as the box delivers it: [len, 0xB6, flags, id (4, little endian), dlc, data]. */
    private fun car(id: Int, vararg data: Int) =
        intArrayOf(data.size + 10, 0xB6, 0, id and 0xFF, id shr 8, 0, 0, data.size) + data

    private fun decode(id: Int, vararg data: Int): DecodedFrame = CarBusDecoder.decode(CanboxProtocol.parseSniffed(car(id, *data))!!)
    private fun DecodedFrame.value(name: String) = fields.first { it.name == name }.value

    // ---- ChangeFilter ----

    @Test
    fun changeFilter_repeatsAFrameThatHolds() {
        val filter = ChangeFilter(repeatMs = 10_000)
        val speed = car(0x56E, 0, 0, 0, 0, 0, 0, 0, 0)
        assertEquals(Verdict.CHANGE, filter.check(speed, 0))
        assertEquals(Verdict.SKIP, filter.check(speed.copyOf(), 200))
        assertEquals(Verdict.SKIP, filter.check(speed.copyOf(), 9_999))
        assertEquals(Verdict.REPEAT, filter.check(speed.copyOf(), 10_000))
        // The repeat counts as logged: the next one follows 10 s after it.
        assertEquals(Verdict.SKIP, filter.check(speed.copyOf(), 19_999))
        assertEquals(Verdict.REPEAT, filter.check(speed.copyOf(), 20_000))
        // A change is logged at once and restarts the time.
        assertEquals(Verdict.CHANGE, filter.check(car(0x56E, 5, 0, 0, 0, 0, 0, 0, 0), 20_100))
        assertEquals(Verdict.SKIP, filter.check(car(0x56E, 5, 0, 0, 0, 0, 0, 0, 0), 25_000))
    }

    @Test
    fun changeFilter_keepsIdsApartFromCommands() {
        val filter = ChangeFilter(10_000)
        // ID 0x07 of the car and command 0x07 of the canbox are two things.
        assertEquals(Verdict.CHANGE, filter.check(car(0x07, 1, 2), 0))
        assertEquals(Verdict.CHANGE, filter.check(intArrayOf(5, 0x07, 0x12), 0))
        assertEquals(Verdict.SKIP, filter.check(car(0x07, 1, 2), 1))
        assertEquals(Verdict.SKIP, filter.check(intArrayOf(5, 0x07, 0x12), 1))
    }

    @Test
    fun changeFilter_withoutARepeatNeverRepeats() {
        val filter = ChangeFilter()
        val frame = car(0x531, 0x5F, 0, 0xFF, 0, 0, 0, 0, 0)
        assertEquals(Verdict.CHANGE, filter.check(frame, 0))
        assertEquals(Verdict.SKIP, filter.check(frame, Long.MAX_VALUE / 2))
    }

    // ---- FrameStats ----

    @Test
    fun frameStats_countsEveryFrameWithItsPeriod() {
        val stats = FrameStats()
        assertTrue(stats.isEmpty)
        for (i in 0 until 5) stats.add(car(0x56E, i, 0, 0, 0, 0, 0, 0, 0), 1_000L + i * 200)
        stats.add(car(0x16A, 2, 0, 0, 0, 0, 0, 0xFF, 0xFF), 1_000)
        stats.add(intArrayOf(5, 0x01, 6), 1_500)
        val lines = stats.lines()
        assertEquals(3, lines.size)
        // Car frames first.
        assertTrue(lines[0].startsWith("Car bus 0x16A"))
        assertTrue(lines[0].contains("1 frames, once"))
        assertTrue(lines[1].startsWith("Car bus 0x56E Vehicle speed"))
        assertTrue(lines[1].contains("5 frames, every 200 ms"))
        assertTrue(lines[2].startsWith("Canbox command 0x01"))
        stats.clear()
        assertTrue(stats.isEmpty)
    }

    // ---- CanbusLogFile ----

    @Test
    fun logFile_writesTheHeaderFirst_andMarksTheDay() {
        val dir = folder.newFolder("logs")
        val file = CanbusLogFile(dir, header = { "HEADER\n" }, clock = { 1_766_275_200_000L })
        assertNull(file.current)
        file.append("line 1\n")
        file.append("line 2\n")
        file.close("FOOTER\n")
        assertNull(file.current)
        val written = dir.listFiles()!!.single()
        assertTrue(written.name.startsWith("canbox-log-"))
        assertEquals("HEADER\nDate: 2025-12-21\nline 1\nline 2\nFOOTER\n", written.readText())
    }

    @Test
    fun logFile_startsANewFileWhenFull_andKeepsTheNewest() {
        val dir = folder.newFolder("rotating")
        var now = 1_766_275_200_000L
        val file = CanbusLogFile(dir, header = { "H\n" }, maxBytes = 40, keep = 3, clock = { now })
        val names = mutableListOf<String>()
        repeat(6) { n ->
            file.append("x".repeat(60) + "\n")
            names += file.current!!.name
            now += 1_000
            file.append("after $n\n")
        }
        val left = dir.listFiles()!!.map { it.name }
        assertEquals(3, left.size)
        // The three newest remain, the file being written among them.
        assertTrue(left.contains(file.current!!.name))
        assertEquals((names.distinct() + file.current!!.name).distinct().takeLast(3).sortedBy { it.removeSuffix(".txt") }, left.sortedBy { it.removeSuffix(".txt") })
        file.flush()
        assertTrue(file.current!!.readText().startsWith("H\n"))
    }

    @Test
    fun logFile_twoFilesInTheSameSecond_doNotClash() {
        val dir = folder.newFolder("same")
        val file = CanbusLogFile(dir, header = { "H\n" }, maxBytes = 1, clock = { 1_766_275_200_000L })
        file.append("a\n")
        val first = file.current!!
        file.append("b\n")
        assertFalse(first == file.current)
        assertEquals(2, dir.listFiles()!!.size)
    }

    @Test
    fun logFile_aDirectoryThatCannotBeUsed_loosesLinesButDoesNotThrow() {
        val blocker = folder.newFile("not-a-directory")
        val file = CanbusLogFile(File(blocker, "logs"), header = { "H\n" })
        file.append("a\n")
        file.append("b\n")
        file.flush()
        file.close()
        assertNull(file.current)
    }

    // ---- CarBusDecoder ----

    @Test
    fun decoder_speedAndTemperature() {
        assertEquals("15 km/h", decode(0x56E, 15, 0, 0, 0, 0, 0, 0, 0).value("Speed"))
        assertEquals("invalid", decode(0x56E, 255, 0, 0, 0, 0, 0, 0, 0).value("Speed"))
        assertEquals("6.5 °C", decode(0x531, 0x5F, 0, 0xFF, 0, 0, 0, 0, 0).value("Temperature"))
        assertEquals("4.0 °C", decode(0x531, 0x5A, 0, 0xFF, 0, 0, 0, 0, 0).value("Temperature"))
        assertEquals("invalid", decode(0x531, 0xFF, 0, 0xFF, 0, 0, 0, 0, 0).value("Temperature"))
        assertEquals("Car bus 0x56E Vehicle speed", decode(0x56E, 15, 0, 0, 0, 0, 0, 0, 0).title)
    }

    @Test
    fun decoder_engineAndLocks() {
        assertEquals("off", decode(0x169, 0x1F, 0, 0, 0, 0, 0, 0x40, 0).value("Engine"))
        assertEquals("running (alternator charging)", decode(0x169, 0x5F, 0, 0, 0, 0, 0, 0xC2, 0x0C).value("Engine"))
        assertTrue(decode(0x169, 0xDF, 0, 0, 0, 0, 0, 0x03, 0xE8).value("Engine").startsWith("invalid"))
        assertEquals("unlocked", decode(0x16B, 1, 0, 0, 0, 0, 0, 0, 0).value("Driver door"))
        assertEquals("locked", decode(0x16B, 0, 0, 0, 0, 0, 0, 0, 0).value("Driver door"))
    }

    @Test
    fun decoder_speedLimitAndDoor() {
        assertEquals("70 km/h", decode(0x157, 0x02, 0x46, 0, 0, 0, 0, 0, 0).value("Speed limit"))
        assertEquals("no limit shown", decode(0x157, 0x02, 0, 0, 0, 0, 0, 0, 0).value("Speed limit"))
        assertEquals("shown", decode(0x157, 0x42, 0x46, 0, 0, 0, 0, 0, 0).value("Additional sign info"))
        assertEquals("invalid", decode(0x157, 0xCF, 0xFF, 0, 0, 0, 0, 0, 0).value("Speed limit"))
        assertEquals("front left", decode(0x15D, 0x04, 0, 0, 0, 0, 0, 0, 0).value("Open"))
        assertEquals("none", decode(0x15D, 0, 0, 0, 0, 0, 0, 0, 0).value("Open"))
        assertEquals("door open", decode(0x1DF, 0, 0, 0, 0, 3, 1, 0xA7, 0).value("Driver door switch"))
        assertEquals("20", decode(0x1DF, 0, 0, 0, 0, 3, 1, 0xA7, 0).value("Illumination level"))
    }

    @Test
    fun decoder_parkingSensors_rearAfterTheCarLog() {
        // 02:57:44 on 20-12: byte 7 = 02 (rear left level 2), 02:58:04: 04 (rear centre level 1).
        assertEquals("2, 0, 0", decode(0x167, 0, 0, 0, 0, 0, 0x40, 0, 0x02).value("Rear (left, centre, right)"))
        assertEquals("0, 1, 0", decode(0x167, 0, 0, 0, 0, 0, 0x40, 0, 0x04).value("Rear (left, centre, right)"))
        assertEquals("0, 0, 0", decode(0x167, 0, 0, 0, 0, 0, 0x40, 0, 0x04).value("Front (left, centre, right)"))
    }

    @Test
    fun decoder_networkManagementAndFlowControl() {
        val sleep = decode(0x44D, 0x55, 0x12, 0, 0, 0, 0, 0xFF, 0xFF)
        assertEquals("ring", sleep.value("Command"))
        assertEquals("sleep indication: the bus goes to sleep", sleep.value("Sleep"))
        assertEquals("no", decode(0x455, 0x4D, 0x02, 0, 0, 0, 0, 0xFF, 0xFF).value("Sleep"))
        val flow = decode(0x484, 0x30, 0, 5, 0, 0, 0, 0, 0)
        assertEquals("Car bus 0x484 Cluster flow control", flow.title)
        assertTrue(flow.value("Meaning").contains("hands-free"))
        // Anything else on that ID is just shown.
        assertEquals(listOf("Data"), decode(0x484, 1, 2, 3, 4, 5, 6, 7, 8).fields.map { it.name })
        assertEquals("Cluster version", decode(0x01D, 0x58, 0xEC, 0x0F, 0, 0, 0, 0, 0).fields[1].name)
        assertEquals("0xEC58", decode(0x01D, 0x58, 0xEC, 0x0F, 0, 0, 0, 0, 0).value("Cluster version"))
    }

    @Test
    fun decoder_unknownIdsAndOddFramesStayRaw() {
        assertEquals("Car bus 0x2B0", decode(0x2B0, 1, 2, 3, 4, 5, 6, 7, 8).title)
        // A short frame of a known ID is not guessed at.
        assertEquals("Car bus 0x56E", decode(0x56E, 15, 0).title)
        val extended = CanboxProtocol.parseSniffed(intArrayOf(9, 0xB6, 1, 0xA4, 0xC3, 0xD2, 0x01, 0))!!
        assertEquals("Car bus 0x01D2C3A4", CarBusDecoder.decode(extended).title)
        assertNotNull(CarBusDecoder.name(0x531))
        assertNull(CarBusDecoder.name(0x2B0))
    }

    // ---- canbox labels ----

    private val tucson = RaiseHyundai.profileFor(983402)

    @Test
    fun canboxLabels_illuminationOdometerAndRearSensors() {
        val illum = RaiseHyundai.decode(intArrayOf(5, 0x07, 0x12), tucson)
        assertTrue(illum.known)
        assertEquals("0x07 Illumination level", illum.title)
        assertEquals("18", illum.fields.first { it.name == "Illumination level" }.value)
        assertTrue(illum.fields.none { it.name.contains("unknown") })

        val radar = RaiseHyundai.decode(intArrayOf(6, 0x04, 0x00, 0x14), tucson)
        assertEquals("left 0, centre 5, right 0", radar.fields.first { it.name == "Rear sensors (d1)" }.value)
        assertTrue(radar.fields.first { it.name == "Rear sensors (d1)" }.certain)

        val sub4 = RaiseHyundai.decode(intArrayOf(10, 0x7D, 0x04, 0, 0, 0, 0, 0), tucson)
        assertEquals("0x04 (probably the odometer)", sub4.fields.first { it.name == "Sub" }.value)
        assertEquals("00 00 00 00 00", sub4.fields.first { it.name == "Value" }.value)
    }

    // ---- what the logger writes ----

    private fun entry(bytes: IntArray, title: String, isRepeat: Boolean = false) =
        CanbusLogEntry(1, 0L, bytes, DecodedFrame(title, emptyList(), known = true), isRepeat = isRepeat)

    @Test
    fun entryFormat_marksRepeats_andKeepsTheFrameLineParsable() {
        val plain = CanbusLoggerViewModel.formatEntry(entry(intArrayOf(9, 0x7D, 3), "0x7D Vehicle data")).lines()
        assertTrue(Regex("\\d\\d:\\d\\d:\\d\\d\\.\\d{3}  09 7D 03").matches(plain[0]))
        assertEquals("    0x7D Vehicle data", plain[1])
        assertEquals("    0x7D Vehicle data (repeat)", CanbusLoggerViewModel.formatEntry(entry(intArrayOf(9, 0x7D, 3), "0x7D Vehicle data", isRepeat = true)).lines()[1])
    }

    @Test
    fun header_reportsTheLinkAndTheRepairs() {
        val reply = CanboxProtocol.Reply(version = 4, sniffMode = 1, framesSniffed = 1200, framesNotSniffed = 7)
        val header = CanbusLoggerViewModel.formatHeader(983402, reply, repaired = 12, count = null)
        assertTrue(header.contains("1200 car frames passed on, 7 left out"))
        assertTrue(header.contains("12 frames lost their low checksum byte"))
        assertFalse(header.contains("Frames:"))
        assertTrue(CanbusLoggerViewModel.formatHeader(983402, null, 0, 3).contains("Frames: 3."))
        // No sniffer data from a box that cannot sniff.
        assertFalse(CanbusLoggerViewModel.formatHeader(983402, CanboxProtocol.Reply(version = 2), 0, 3).contains("Sniffer (now)"))
    }

    @Test
    fun savedLog_listsEverythingReceived_beforeTheEntries() {
        val stats = FrameStats()
        stats.add(car(0x56E, 1, 0, 0, 0, 0, 0, 0, 0), 0)
        val text = CanbusLoggerViewModel.formatLog(listOf(entry(intArrayOf(9, 0x7D, 3), "0x7D Vehicle data")), 983402, null, 0, stats)
        assertTrue(text.indexOf("Everything received while the logger ran") in 0 until text.indexOf("0x7D Vehicle data"))
        assertTrue(text.contains("Car bus 0x56E Vehicle speed"))
    }

    // ---- what the app sent ----

    @Test
    fun sender_tellsTheLoggerWhatItGaveTheBox() {
        val sender = CanboxSender()
        val frame = ByteArray(8) { it.toByte() }
        val text = "Fade Away".toByteArray(Charsets.UTF_16LE)
        val plan = CanboxPlan(
            frames = mapOf(CanboxProtocol.slot(0x115) to frame),
            texts = mapOf(CanboxProtocol.slot(0x4F6) to text),
            events = emptyMap(),
        )
        sender.update(plan)
        val sent = sender.sent.map { it.kind to it.canId }
        assertTrue((CanboxActivity.Kind.FRAME to 0x115) in sent)
        assertTrue((CanboxActivity.Kind.TEXT to 0x4F6) in sent)
        // Nothing changed: nothing was sent, so nothing is reported.
        sender.update(plan)
        assertTrue(sender.sent.isEmpty())
        // Taken away again: released, and the text cleared.
        sender.update(CanboxPlan(emptyMap(), emptyMap(), emptyMap()))
        assertTrue(sender.sent.any { it.kind == CanboxActivity.Kind.RELEASE && it.canId == 0x115 })
        assertTrue(sender.sent.any { it.kind == CanboxActivity.Kind.TEXT && it.canId == 0x4F6 })
    }
}
