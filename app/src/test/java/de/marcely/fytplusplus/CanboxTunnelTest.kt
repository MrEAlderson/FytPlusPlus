package de.marcely.fytplusplus

import de.marcely.fytplusplus.canbus.tunnel.ArrowAngle
import de.marcely.fytplusplus.canbus.tunnel.Branch
import de.marcely.fytplusplus.canbus.tunnel.TurnView
import de.marcely.fytplusplus.canbus.tunnel.TurnViews
import de.marcely.fytplusplus.canbus.tunnel.DrivingSide
import de.marcely.fytplusplus.canbus.tunnel.MapsScreen
import de.marcely.fytplusplus.canbus.tunnel.mergeNavigation
import de.marcely.fytplusplus.canbus.tunnel.drivebyManeuver
import de.marcely.fytplusplus.canbus.tunnel.drivebyState
import de.marcely.fytplusplus.canbus.tunnel.roundaboutToKeep
import de.marcely.fytplusplus.canbus.tunnel.withRoundabout
import de.marcely.fytplusplus.canbus.tunnel.drivebySpeedLimit
import de.marcely.fytplusplus.canbus.tunnel.CanboxExtra
import de.marcely.fytplusplus.canbus.tunnel.CanboxFrames
import de.marcely.fytplusplus.canbus.tunnel.CanboxNotificationListener
import de.marcely.fytplusplus.canbus.tunnel.CanboxTest
import de.marcely.fytplusplus.canbus.tunnel.TestValues
import de.marcely.fytplusplus.canbus.tunnel.withIcon
import de.marcely.fytplusplus.canbus.tunnel.CanboxPlan
import de.marcely.fytplusplus.canbus.tunnel.CanboxPlanner
import de.marcely.fytplusplus.canbus.tunnel.CustomCanboxFrame
import de.marcely.fytplusplus.canbus.tunnel.CustomSend
import de.marcely.fytplusplus.canbus.tunnel.CanboxProtocol
import de.marcely.fytplusplus.canbus.tunnel.CanboxSender
import de.marcely.fytplusplus.canbus.tunnel.CarSnapshot
import de.marcely.fytplusplus.canbus.tunnel.Maneuver
import de.marcely.fytplusplus.canbus.tunnel.NavigationParser
import de.marcely.fytplusplus.canbus.tunnel.NavigationState
import de.marcely.fytplusplus.canbus.tunnel.RouteProgress
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CanboxTunnelTest {

    private fun hex(text: String) = text.split(' ').map { it.toInt(16).toByte() }.toByteArray()

    private fun assertFrame(expected: String, actual: ByteArray) = assertArrayEquals(hex(expected), actual)

    private fun slot(id: Int) = CanboxProtocol.slot(id)

    private val radio = CarSnapshot(appId = CarSnapshot.APP_RADIO, frequency = 9980)

    // ---- Frames, against what the OEM head unit was recorded sending ----

    @Test
    fun audioSource_matchesRecordings() {
        assertFrame("11 81 ff ff ff ff e4 ce", CanboxFrames.audioSource(CanboxFrames.Source.FM, 9980))
        assertFrame("14 01 ff ff ff ff e2 0a", CanboxFrames.audioSource(CanboxFrames.Source.AM, 522))
        assertFrame("0a cd ff ff ff ff ff ff", CanboxFrames.audioSource(CanboxFrames.Source.OFF))
    }

    @Test
    fun radioPreset_matchesRecordings() {
        assertFrame("ff 00 3f fe 7f 00 00 00", CanboxFrames.radioPreset(null))
        assertFrame("ff 00 38 3e 7f 00 00 00", CanboxFrames.radioPreset(0))
        assertFrame("ff 00 38 7e 7f 00 00 00", CanboxFrames.radioPreset(1))
    }

    @Test
    fun navigationFrames_matchRecordings() {
        assertFrame("1f 00 00 24 00 0a 00 10", CanboxFrames.turn(TurnView.UTurn(Branch.LEFT), 10))
        assertFrame("ff ff ff 00 00 00 00 0a", CanboxFrames.turnBar(10))
        assertFrame("ff ff ff 00 00 00 00 00", CanboxFrames.turnBar(null))
        assertFrame("10 00 0b 24 00 03 0a 00", CanboxFrames.destination(3000, 11, 0x24, 10))
        assertFrame("f0 ff ff 00 00 00 ff 00", CanboxFrames.noDestination)
        assertFrame("00 0c 00 00 00 00 94 32", CanboxFrames.speedLimit(50, false))
        assertFrame("00 0c 00 00 00 00 98 1f", CanboxFrames.speedLimit(31, true))
        assertFrame("00 0c 00 00 00 00 04 00", CanboxFrames.speedLimit(null, false))
    }

    @Test
    fun languageAndCall_matchRecordings() {
        assertFrame("0b 2f f7 0f ff 00 00 00", CanboxFrames.languageVolume("de", 11))
        assertFrame("3d ff 1f 00 00 00 00 00", CanboxFrames.phoneStatus(false))
        assertFrame("3d ff 3f 00 00 00 00 00", CanboxFrames.phoneStatus(true))
        assertEquals(35, CanboxFrames.clusterVolume(36, 36))
    }

    @Test
    fun texts_areUtf16_andClearedLikeTheOemUnit() {
        assertFrame("35 00 35 00 30 00 30 00", CanboxFrames.text("5500"))
        assertFrame("00 00", CanboxFrames.text(""))
        assertFrame("f4 00 00", CanboxFrames.text("", isDestination = true))
        assertFrame("f4 00 41 00", CanboxFrames.text("A", isDestination = true))
        assertEquals(128, CanboxFrames.text("x".repeat(200)).size)
        assertEquals(128, CanboxFrames.text("x".repeat(200), isDestination = true).size)
        // A surrogate pair at the limit is left out as a whole.
        assertEquals(126, CanboxFrames.text("x".repeat(63) + "🎵").size)
    }

    // ---- Planner and sender ----

    @Test
    fun nothingTicked_plansNothing() {
        val plan = CanboxPlanner.plan(emptySet(), radio, emptyMap())
        assertTrue(plan.frames.isEmpty() && plan.texts.isEmpty() && plan.events.isEmpty())
    }

    @Test
    fun everyExtra_usesOnlyItsOwnIds() {
        val navigating = radio.copy(navigation = NavigationState(metersToTurn = 100), heading = 90f)
        for (extra in CanboxExtra.entries) {
            val plan = CanboxPlanner.plan(setOf(extra), navigating, emptyMap())
            val ids = (plan.frames.keys + plan.texts.keys + plan.events.keys).map { CanboxProtocol.SLOT_IDS[it] }
            assertEquals(extra.name, extra.ids.toSet(), ids.toSet())
        }
    }

    @Test
    fun withoutARoute_theCompassFrameIsLeftToTheBox() {
        val plan = CanboxPlanner.plan(setOf(CanboxExtra.TURN_ARROWS), radio, emptyMap())
        assertEquals(setOf(slot(0x123)), plan.frames.keys)
    }

    @Test
    fun compass_needsAHeading_andComesWithTheIdentityOfTheHeadUnit() {
        // Without a heading the box keeps its own compass.
        val still = CanboxPlanner.plan(setOf(CanboxExtra.HEADING), radio, emptyMap())
        assertFalse(slot(0x115) in still.frames)
        val driving = CanboxPlanner.plan(CanboxExtra.withImplied(setOf(CanboxExtra.HEADING)), radio.copy(heading = 90f), emptyMap())
        assertFrame("08 00 00 0C 00 00 00 00", driving.frames.getValue(slot(0x115)))
        assertTrue(slot(0x100) in driving.frames && slot(0x560) in driving.frames)
        assertEquals(setOf(CanboxExtra.TURN_ARROWS), CanboxExtra.withImplied(setOf(CanboxExtra.TURN_ARROWS)))
    }

    @Test
    fun customFrame_staysInTheIdRangeOfTheFirmware() {
        assertTrue(CustomCanboxFrame(canId = 0x7FF).isValidId)
        assertFalse(CustomCanboxFrame(canId = 0x800).isValidId)
        assertFalse(CustomCanboxFrame(canId = -1).isValidId)
        assertArrayEquals(byteArrayOf(1, 2, 0, 0, 0, 0, 0, -1), CustomCanboxFrame(data = listOf(1, 2, 0, 0, 0, 0, 0, 255)).bytes())
    }

    @Test
    fun customFrame_goesToACustomSlotWithItsId() {
        val commands = CanboxProtocol.customFrame(2, 0x2A5, ByteArray(8) { it.toByte() })
        assertEquals(11, commands.size)
        assertEquals(
            listOf(
                CanboxProtocol.Command(CanboxProtocol.OP_CUSTOM_ID_LOW, 0xA5),
                CanboxProtocol.Command(CanboxProtocol.OP_CUSTOM_ID_HIGH, 0x02),
                CanboxProtocol.Command(CanboxProtocol.OP_COMMIT_CUSTOM, 2),
            ),
            commands.takeLast(3),
        )
        assertEquals(CanboxProtocol.Command(7, 7), commands[7])
    }

    @Test
    fun sender_sendsCustomFramesOnlyOnChange_andReleasesThem() {
        val sender = CanboxSender()
        val data = ByteArray(8) { 5 }
        val plan = CanboxPlan(emptyMap(), emptyMap(), emptyMap(), listOf(CustomSend(0x2A5, data), CustomSend(0x300, data)))
        assertEquals(22, sender.update(plan).size)
        assertTrue(sender.update(plan).isEmpty())
        // A new ID in the same slot is sent anew.
        val changed = plan.copy(custom = listOf(CustomSend(0x2A6, data), plan.custom[1]))
        assertEquals(11, sender.update(changed).size)
        // The box forgot: everything goes out again.
        sender.forgetFrames()
        assertEquals(22, sender.update(changed).size)
        assertEquals(
            listOf(CanboxProtocol.releaseCustom(1)),
            sender.update(changed.copy(custom = listOf(changed.custom[0]))),
        )
        sender.reset()
        assertEquals(11, sender.update(changed.copy(custom = listOf(changed.custom[0]))).size)
    }

    @Test
    fun reply_version4_reportsTheCustomSlots() {
        val data = intArrayOf(4, 32, 1, 1, 0, 0, 0, 0, 1, 0, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0b101)
        val reply = CanboxProtocol.parseReply(intArrayOf(23, 0xB5) + data)!!
        assertEquals(4, reply.version)
        assertEquals(0b101, reply.customSlots)
        assertEquals(0, CanboxProtocol.parseReply(intArrayOf(22, 0xB5) + data.copyOf(20))!!.customSlots)
    }

    @Test
    fun source_followsCallsBeforeTheActiveApp() {
        assertEquals(CanboxFrames.Source.FM, CanboxPlanner.source(radio))
        assertEquals(CanboxFrames.Source.AM, CanboxPlanner.source(radio.copy(frequency = 522)))
        assertEquals(CanboxFrames.Source.CALL_ACTIVE, CanboxPlanner.source(radio.copy(phoneState = CarSnapshot.PHONE_TALK)))
        assertEquals(CanboxFrames.Source.OFF, CanboxPlanner.source(CarSnapshot()))
        val dab = CarSnapshot(mediaTitle = "ANTENNE NDS", mediaPackage = "de.example.dabradio")
        assertEquals(CanboxFrames.Source.DAB, CanboxPlanner.source(dab))
    }

    @Test
    fun sender_sendsOnlyChanges_andReleasesWhatIsUnticked() {
        val sender = CanboxSender()
        val both = CanboxPlanner.plan(setOf(CanboxExtra.CALL_STATE, CanboxExtra.RADIO_PRESET), radio, emptyMap())
        assertEquals(2 * 9, sender.update(both).size)
        assertTrue(sender.update(both).isEmpty())

        val one = CanboxPlanner.plan(setOf(CanboxExtra.CALL_STATE), radio, emptyMap())
        assertEquals(listOf(CanboxProtocol.release(slot(0x195))), sender.update(one))

        sender.forgetFrames()
        assertEquals(9, sender.update(one).size)

        // Unticked right after a refresh became due: the box still has to hear about it.
        sender.forgetFrames()
        val none = CanboxPlanner.plan(emptySet(), radio, emptyMap())
        assertEquals(listOf(CanboxProtocol.release(slot(0x173))), sender.update(none))
    }

    @Test
    fun sender_pulsesOnceWhenTheStationChanges() {
        val sender = CanboxSender()
        fun flags(commands: List<CanboxProtocol.Command>) = commands.first { it.op == 1 }.value
        fun plan(frequency: Int) =
            CanboxPlanner.plan(setOf(CanboxExtra.AUDIO_SOURCE), radio.copy(frequency = frequency), emptyMap())

        assertEquals(0x81, flags(sender.update(plan(9980))))
        assertEquals(0x85, flags(sender.update(plan(10050))))
        assertEquals(0x81, flags(sender.update(plan(10050))))
        assertTrue(sender.update(plan(10050)).isEmpty())
    }

    @Test
    fun sender_clearsATextThatIsUnticked() {
        val sender = CanboxSender()
        val car = CarSnapshot(mediaTitle = "Onassis")
        sender.update(CanboxPlanner.plan(setOf(CanboxExtra.TRACK_TITLE), car, emptyMap()))
        val cleared = sender.update(CanboxPlanner.plan(emptySet(), car, emptyMap()))
        assertEquals(CanboxProtocol.text(slot(0x4F6), byteArrayOf(0, 0)), cleared)
    }

    @Test
    fun sender_sendsTheBootEventThreeTimes() {
        val sender = CanboxSender()
        val plan = CanboxPlanner.plan(setOf(CanboxExtra.IDENTITY), radio, emptyMap())
        val commit = CanboxProtocol.Command(CanboxProtocol.OP_COMMIT, slot(0x0FA))
        val commits = (1..5).sumOf { sender.update(plan).count { it == commit } }
        assertEquals(3, commits)
    }

    @Test
    fun reply_isReadFromTheForwardedFrame() {
        val data = intArrayOf(2, 32, 1, 1, 0x04, 0, 0, 0x02, 0x10, 0x01, 7, 0, 0, 0, 1)
        val reply = CanboxProtocol.parseReply(intArrayOf(19, 0xB5) + data)!!
        assertEquals(CanboxProtocol.Reply(2, true, 100, 0x02000004L, 272, 7, 0, 1), reply)
        assertEquals(listOf(0x122, 0x485), reply.heldIds)
        // An earlier patched firmware is recognised as such.
        assertEquals(1, CanboxProtocol.parseReply(intArrayOf(8, 0xB5, 1, 32, 1, 1))?.version)
        assertNull(CanboxProtocol.parseReply(intArrayOf(8, 0x7F, 1, 32, 1, 1)))
    }

    // ---- Titles, tests and the apps that are read ----

    @Test
    fun bluetoothMusic_takesTheTitleTheHeadUnitReports() {
        val car = CarSnapshot(appId = CarSnapshot.APP_BT_AUDIO, bluetoothTitle = "Phone song")
        assertEquals("Phone song", car.title)
        val plan = CanboxPlanner.plan(setOf(CanboxExtra.TRACK_TITLE), car, emptyMap())
        assertArrayEquals(CanboxFrames.text("Phone song"), plan.texts[slot(0x4F6)])
        // Left over from the phone while something else plays.
        assertEquals("", car.copy(appId = CarSnapshot.APP_RADIO).title)
    }

    @Test
    fun everyFeature_hasATestThatSendsSomething() {
        for (extra in CanboxExtra.entries) {
            val car = CanboxTest.snapshot(extra, TestValues(), CarSnapshot(language = "de"))
            val plan = CanboxPlanner.plan(setOf(extra), car, mapOf(Maneuver.U_TURN_LEFT to ArrowAngle.left(7).direction))
            val ids = (plan.frames.keys + plan.texts.keys + plan.events.keys).map { CanboxProtocol.SLOT_IDS[it] }
            assertEquals(extra.name, extra.ids.toSet(), ids.toSet())
            // Not just the empty text that clears the cluster.
            plan.texts.values.forEach { assertTrue(extra.name, it.size > 3) }
        }
    }

    @Test
    fun test_sendsWhatTheOemUnitSendsAlong() {
        val codes = mapOf(Maneuver.U_TURN_LEFT to ArrowAngle.left(7).direction)
        fun ids(extra: CanboxExtra): Set<Int> {
            val car = CanboxTest.snapshot(extra, TestValues(), CarSnapshot(language = "de"))
            val plan = CanboxPlanner.plan(setOf(extra) + CanboxTest.companions(extra), car, codes)
            return (plan.frames.keys + plan.texts.keys + plan.events.keys).map { CanboxProtocol.SLOT_IDS[it] }.toSet()
        }
        // Every view needs the head unit's identity; the phone view also the call source and call flag.
        assertTrue(ids(CanboxExtra.SPEED_LIMIT).containsAll(listOf(0x1E5, 0x100)))
        assertTrue(ids(CanboxExtra.CALL_NUMBER).containsAll(listOf(0x485, 0x173, 0x122, 0x100)))
        assertTrue(ids(CanboxExtra.FM_NAME).containsAll(listOf(0x4E8, 0x122, 0x100)))
        assertTrue(ids(CanboxExtra.DESTINATION).containsAll(listOf(0x49B, 0x115, 0x123, 0x1E7, 0x100)))
        // The identity test stands alone, and none takes a frame of another feature's test.
        assertEquals(CanboxExtra.IDENTITY.ids.toSet(), ids(CanboxExtra.IDENTITY))
        assertTrue(CanboxTest.companions(CanboxExtra.CALL_NAME).none { it == CanboxExtra.CALL_NAME })
        // The call source of a phone test says "call", not whatever the head unit plays.
        val call = CanboxTest.snapshot(CanboxExtra.CALL_NUMBER, TestValues(), CarSnapshot())
        val plan = CanboxPlanner.plan(setOf(CanboxExtra.AUDIO_SOURCE), call, codes)
        assertEquals(CanboxFrames.Source.CALL_ACTIVE.code, plan.frames[slot(0x122)]!![0].toInt())
    }

    @Test
    fun bothGoogleMapsBuilds_areRead() {
        assertTrue(CanboxNotificationListener.isNavigationApp("com.google.android.apps.maps"))
        assertTrue(CanboxNotificationListener.isNavigationApp("org.ungoogled.android.apps.maps"))
        assertTrue(CanboxNotificationListener.isNavigationApp("net.osmand.plus"))
        assertFalse(CanboxNotificationListener.isNavigationApp("com.spotify.music"))
    }

    @Test
    fun sender_sendsTextsAgainAfterTheCarSlept() {
        val sender = CanboxSender()
        val plan = CanboxPlanner.plan(setOf(CanboxExtra.TRACK_TITLE), CarSnapshot(mediaTitle = "A"), emptyMap())
        sender.update(plan)
        assertTrue(sender.update(plan).isEmpty())
        sender.resend()
        assertEquals(CanboxProtocol.text(slot(0x4F6), CanboxFrames.text("A")), sender.update(plan))
    }

    // ---- Navigation notifications ----

    @Test
    fun parser_readsEnglishGuidance() {
        val state = NavigationParser.parse("200 m", "Turn left onto Main Street", "12 min · 5.4 km · 14:30 ETA")!!
        assertEquals(NavigationState(200, Maneuver.LEFT, "Main Street", 5400, 12), state)
    }

    @Test
    fun parser_readsGermanGuidance() {
        val state = NavigationParser.parse("1,2 km – Leicht rechts auf B75", "", "1 Std. 5 Min. · 84 km")!!
        assertEquals(1200, state.metersToTurn)
        assertEquals(Maneuver.SLIGHT_RIGHT, state.maneuver)
        assertEquals("B75", state.road)
        assertEquals(84_000, state.metersLeft)
        assertEquals(65, state.minutesLeft)
    }

    @Test
    fun parser_takesATextThatIsOnlyTheStreetAsRoad() {
        val state = NavigationParser.parse("300 m", "Hauptstraße", "8 min · 3,1 km")!!
        assertEquals("Hauptstraße", state.road)
        assertNull(state.maneuver)
    }

    /** As Google Maps 26.44 posted them during guidance. */
    @Test
    fun parser_readsTheNotificationsOfGoogleMaps() {
        val start = NavigationParser.parse("", "toward Am bhf", "4 hr 9 min · 361 km · 6:06 AM ETA")!!
        assertEquals(NavigationState(null, null, "Am bhf", 361_000, 249), start)

        val turn = NavigationParser.parse("1.4 km", "Turn left", "2 min · 2.2 km · 1:57 AM ETA")!!
        assertEquals(NavigationState(1400, Maneuver.LEFT, "", 2200, 2), turn)

        val road = NavigationParser.parse("10 m", "Bassumer Str.", "2 min · 2.3 km · 1:57 AM ETA")!!
        assertEquals(NavigationState(10, null, "Bassumer Str.", 2300, 2), road)
        // The arrow picture learned from a step like the second one names the third.
        assertEquals(Maneuver.LEFT, road.copy(icon = 7L).withIcon(mapOf(7L to Maneuver.LEFT)).maneuver)
    }

    @Test
    fun learnedPictures_neverTurnAnOnRampIntoAnExitOrTheOtherWayRound() {
        // Maps uses one picture for "keep right" on ramps, at exits and at forks.
        val exit = NavigationState(300, Maneuver.EXIT_RIGHT, icon = 7L)
        assertEquals(Maneuver.EXIT_RIGHT, exit.withIcon(emptyMap(), mapOf(7L to Maneuver.SLIGHT_RIGHT)).maneuver)
        val ramp = NavigationState(300, Maneuver.MERGE, icon = 7L)
        assertEquals(Maneuver.MERGE, ramp.withIcon(emptyMap(), mapOf(7L to Maneuver.EXIT_RIGHT)).maneuver)
        // The text names nothing: only the side is known.
        val unnamed = NavigationState(300, icon = 7L)
        assertEquals(Maneuver.SLIGHT_RIGHT, unnamed.withIcon(emptyMap(), mapOf(7L to Maneuver.EXIT_RIGHT)).maneuver)
        assertEquals(Maneuver.LEFT, unnamed.withIcon(emptyMap(), mapOf(7L to Maneuver.LEFT)).maneuver)
        // What the user chose still beats everything.
        assertEquals(Maneuver.FORK_RIGHT, exit.withIcon(mapOf(7L to Maneuver.FORK_RIGHT), mapOf(7L to Maneuver.LEFT)).maneuver)
    }

    @Test
    fun parser_ignoresOtherNotifications() {
        assertNull(NavigationParser.parse("Searching for GPS", "", ""))
    }

    @Test
    fun drivebyState_mapsTurnEventsToArrows() {
        val values = mapOf<String, Any?>(
            "active" to true, "turnEvent" to 4, "turnSide" to 1, "meters" to 250, "road" to "Essener Str.",
            "metersLeft" to 361000, "secondsLeft" to 14890L, "destination" to "Berlin",
        )
        assertEquals(
            NavigationState(250, Maneuver.LEFT, "Essener Str.", 361000, 248, destination = "Berlin"),
            drivebyState(values),
        )
        assertNull(drivebyState(values + ("active" to false)))
        assertNull(drivebyState(mapOf("active" to true)))
        assertEquals(Maneuver.ROUNDABOUT, drivebyManeuver(13, 3))
        assertEquals(Maneuver.SLIGHT_RIGHT, drivebyManeuver(7, 2))
        assertEquals(Maneuver.ARRIVE, drivebyManeuver(19, 3))
        assertEquals(Maneuver.ARRIVE_RIGHT, drivebyManeuver(19, 2))
        assertNull(drivebyManeuver(0, 1))
        assertEquals(30 to true, drivebySpeedLimit(mapOf("active" to false, "speedLimit" to 30, "speedLimitMph" to true)))
        assertNull(drivebySpeedLimit(mapOf("active" to true)))
    }

    @Test
    fun mergeNavigation_takesEachFieldFromTheFirstThatHasIt() {
        val screen = NavigationState(maneuver = Maneuver.ROUNDABOUT, destination = "Berlin")
        val notification = NavigationState(400, Maneuver.STRAIGHT, "Bassumer Str.", 2300, 3)
        assertEquals(
            NavigationState(400, Maneuver.ROUNDABOUT, "Bassumer Str.", 2300, 3, destination = "Berlin"),
            mergeNavigation(listOf(screen, notification)),
        )
        assertNull(mergeNavigation(emptyList()))
    }

    @Test
    fun mapsScreen_readsInstructionsAndSigns() {
        assertEquals(Maneuver.ROUNDABOUT, NavigationParser.maneuver("Exit the roundabout onto Bassumer Straße in 50 ft"))
        assertEquals(Maneuver.LEFT, NavigationParser.maneuver("Turn left onto Bahnhofstraße"))
        assertEquals(Maneuver.STRAIGHT, NavigationParser.maneuver("Head toward Bassumer Straße"))
        assertNull(NavigationParser.maneuver("Bassumer Straße"))
        assertEquals(50, MapsScreen.limit("50 "))
        assertEquals(30, MapsScreen.limit("Speed limit 30 "))
        assertNull(MapsScreen.limit("-- km/h"))
    }

    @Test
    fun languageVolume_choosesConfirmedOrPicked() {
        assertEquals(0x0B, CanboxFrames.languageVolume("de", 0)[0].toInt())
        // A system language whose value is a guess goes out as English; picked, it is sent.
        assertEquals(0x03, CanboxFrames.languageVolume("nl", 0)[0].toInt())
        assertEquals(13, CanboxFrames.languageVolume("nl", 0, isChosen = true)[0].toInt())
        assertEquals(0x03, CanboxFrames.languageVolume("xx", 0, isChosen = true)[0].toInt())
    }

    @Test
    fun roundaboutExit_followsTheExitAngle() {
        // Anti-clockwise (traffic keeps right): 180 straight on, 90 right, 270 left, 360 back.
        assertEquals(0, TurnViews.roundaboutExit(180, false).direction)
        assertEquals(0x0C, TurnViews.roundaboutExit(90, false).direction)
        assertEquals(0x24, TurnViews.roundaboutExit(270, false).direction)
        assertEquals(0x18, TurnViews.roundaboutExit(360, false).direction)
        // Clockwise: the same angles mirrored.
        assertEquals(0x24, TurnViews.roundaboutExit(90, true).direction)
        assertEquals(0x0C, TurnViews.roundaboutExit(270, true).direction)
    }

    @Test
    fun drivingSide_followsThePosition() {
        assertEquals(true, DrivingSide.isLeftHand(51.5, -0.12))   // London
        assertEquals(false, DrivingSide.isLeftHand(50.73, 1.61))  // Boulogne
        assertEquals(false, DrivingSide.isLeftHand(52.52, 13.4))  // Berlin
        assertEquals(true, DrivingSide.isLeftHand(35.68, 139.7))  // Tokyo
        assertEquals(true, DrivingSide.isLeftHand(-33.9, 151.2))  // Sydney
    }

    @Test
    fun drivebyEvents_pickTheirOwnDisplays() {
        assertEquals(Maneuver.EXIT_RIGHT, drivebyManeuver(8, 2))
        assertEquals(Maneuver.FORK_LEFT, drivebyManeuver(9, 1))
        assertEquals(Maneuver.FERRY, drivebyManeuver(16, 3))
        val nav = { m: Maneuver -> NavigationState(metersToTurn = 50, maneuver = m) }
        assertEquals(CanboxFrames.HighwayNext.HIGHWAY_EXIT_CURVED_LEFT, TurnViews.of(nav(Maneuver.EXIT_LEFT), emptyMap(), false)!!.displayType)
        assertEquals(CanboxFrames.Display.FORWARD_STREET, TurnViews.of(nav(Maneuver.LEFT), emptyMap(), false)!!.displayType)
    }

    @Test
    fun mergeOntoAHighway_isDrawnStraightOnAndNotAsAnExit() {
        // On-ramps (7) and merges (10) without a side (3).
        for (event in listOf(7, 10)) {
            val nav = drivebyState(mapOf("active" to true, "turnEvent" to event, "turnSide" to 3, "meters" to 400))!!
            assertEquals(Maneuver.MERGE, nav.maneuver)
            val turn = CanboxPlanner.plan(setOf(CanboxExtra.TURN_ARROWS), CarSnapshot(navigation = nav), emptyMap()).frames[slot(0x115)]!!
            assertEquals(CanboxFrames.Display.HIGHWAY_NEXT_FORWARD, turn[0].toInt() and 0xFF)
        }
    }

    @Test
    fun roundaboutWithoutAnAngle_showsAStreetWithoutArrow() {
        val nav = NavigationState(metersToTurn = 120, maneuver = Maneuver.ROUNDABOUT, roundaboutExitNumber = 1)
        val turn = CanboxPlanner.plan(setOf(CanboxExtra.TURN_ARROWS), CarSnapshot(navigation = nav), emptyMap()).frames[slot(0x115)]!!
        assertEquals(CanboxFrames.Display.FORWARD_STREET, turn[0].toInt() and 0xFF)
        assertEquals(ArrowAngle.NONE.direction, turn[3].toInt() and 0xFF)
    }

    @Test
    fun roundaboutSide_isOnlyTheTrafficSideOnEvent13() {
        fun clockwise(event: Int, extra: Map<String, Any> = emptyMap()) =
            drivebyState(mapOf("active" to true, "turnEvent" to event, "turnSide" to 1) + extra)!!.isRoundaboutClockwise
        assertEquals(true, clockwise(13))
        assertNull(clockwise(11))
        assertNull(clockwise(12))
        assertEquals(false, clockwise(11, mapOf("roundaboutClockwise" to false)))
    }

    @Test
    fun miles_setTheScaleAndTheTripUnit() {
        // Recorded in miles mode: 3.0 km shown as 1.9 mi, scale nibble 4 with the distance still 10.
        assertFrame("1f 00 00 24 00 0a 40 10", CanboxFrames.turn(TurnView.UTurn(Branch.LEFT), 10, isImperial = true))
        assertFrame("29 00 0b 24 00 01 0a 00", CanboxFrames.destination(3000, 11, 0x24, 10, isImperial = true))
        val values = mapOf("active" to true, "turnEvent" to 14, "distanceUnit" to 5)
        assertEquals(true, drivebyState(values)!!.isImperial)
        assertEquals(false, drivebyState(values + ("distanceUnit" to 1))!!.isImperial)
    }

    @Test
    fun heading_doesNotOverwriteReroutingInTurnFrame() {
        val car = CarSnapshot(
            heading = 90f,
            navigation = NavigationState(progress = RouteProgress.REROUTING, metersToTurn = null),
        )
        for (order in listOf(setOf(CanboxExtra.HEADING, CanboxExtra.TURN_ARROWS), setOf(CanboxExtra.TURN_ARROWS, CanboxExtra.HEADING))) {
            val plan = CanboxPlanner.plan(order, car, emptyMap())
            assertEquals(CanboxFrames.Display.RECALCULATING, plan.frames[slot(0x115)]!![0].toInt() and 0xFF)
        }
    }

    @Test
    fun arrival_usesArrivedAtZeroMetersAndWaypointDisplayWhenPresent() {
        val waypoint = NavigationState(metersToTurn = 40, maneuver = Maneuver.ARRIVE_RIGHT, waypoint = 2)
        val planWp = CanboxPlanner.plan(setOf(CanboxExtra.TURN_ARROWS, CanboxExtra.TRIP), CarSnapshot(navigation = waypoint), emptyMap())
        assertEquals(CanboxFrames.HighwayNext.arriveAtPoint(2, 1), planWp.frames[slot(0x115)]!![0].toInt() and 0xFF)
        assertEquals(Branch.RIGHT.direction, planWp.frames[slot(0x1E7)]!![3].toInt() and 0xFF)

        val arrived = NavigationState(metersToTurn = 0, maneuver = Maneuver.ARRIVE)
        val planArrived = CanboxPlanner.plan(setOf(CanboxExtra.TURN_ARROWS), CarSnapshot(navigation = arrived), emptyMap())
        assertEquals(CanboxFrames.Display.ARRIVED, planArrived.frames[slot(0x115)]!![0].toInt() and 0xFF)
        assertEquals(0, planArrived.frames[slot(0x115)]!![3].toInt() and 0xFF)
    }

    @Test
    fun destinationText_fallsBackToCurrentRoadAndTripIgnoresNegativeValues() {
        val car = CarSnapshot(navigation = NavigationState(currentRoad = "Bundesstraße 1", metersLeft = -5, minutesLeft = -2, metersToTurn = -1))
        val plan = CanboxPlanner.plan(setOf(CanboxExtra.DESTINATION, CanboxExtra.TRIP), car, emptyMap())
        assertArrayEquals(CanboxFrames.text("Bundesstraße 1", isDestination = true), plan.texts[slot(0x49B)])
        assertFrame("f0 ff ff 18 ff ff ff 00", plan.frames[slot(0x1E7)]!!)
    }

    @Test
    fun drivebyState_handlesReroutingMergeLeftHandUTurnAndNewFields() {
        assertEquals(NavigationState(progress = RouteProgress.REROUTING), drivebyState(mapOf("active" to true, "rerouting" to true)))
        assertEquals(Maneuver.SLIGHT_LEFT, drivebyManeuver(10, 1))
        assertEquals(Maneuver.SLIGHT_RIGHT, drivebyManeuver(10, 2))
        assertEquals(Maneuver.U_TURN_LEFT, drivebyManeuver(6, 3, isLeftHand = false))
        assertEquals(Maneuver.U_TURN_RIGHT, drivebyManeuver(6, 3, isLeftHand = true))

        val roundabout = drivebyState(
            mapOf(
                "active" to true,
                "turnEvent" to 13,
                "turnSide" to 2,
                "turnAngle" to 90,
                "turnNumber" to 1,
                "meters" to 180,
                "currentRoad" to "Ringstraße",
                "waypoint" to 2,
                "destination" to "   ",
                "metersLeft" to -10,
                "secondsLeft" to -5L,
            ),
        )!!
        assertEquals(Maneuver.ROUNDABOUT, roundabout.maneuver)
        assertEquals(90, roundabout.roundaboutExitAngle)
        assertEquals(false, roundabout.isRoundaboutClockwise)
        assertEquals(1, roundabout.roundaboutExitNumber)
        assertEquals("Ringstraße", roundabout.currentRoad)
        assertEquals(2, roundabout.waypoint)
        assertNull(roundabout.destination)
        assertNull(roundabout.metersLeft)
        assertNull(roundabout.minutesLeft)
    }

    @Test
    fun parser_readsNewManeuversFiveDigitDistancesAndExitNumbers() {
        val exit = NavigationParser.parse("10,000 ft", "Take the exit on the right onto I-95", "10 min · 12.000 m")!!
        assertEquals(3048, exit.metersToTurn)
        assertEquals(Maneuver.EXIT_RIGHT, exit.maneuver)
        assertEquals("I-95", exit.road)
        assertEquals(12_000, exit.metersLeft)

        val roundabout = NavigationParser.parse("250 m", "At the roundabout, take the 2nd exit onto Oak Ave", "5 min · 2 km")!!
        assertEquals(Maneuver.ROUNDABOUT, roundabout.maneuver)
        assertEquals(2, roundabout.roundaboutExitNumber)

        assertEquals(Maneuver.FORK_LEFT, NavigationParser.maneuver("Keep left at the fork"))
        assertEquals(Maneuver.FERRY, NavigationParser.maneuver("Board the ferry"))
        assertEquals(Maneuver.ARRIVE_LEFT, NavigationParser.maneuver("Your destination is on the left"))
        assertEquals(Maneuver.SLIGHT_RIGHT, NavigationParser.maneuver("Merge right onto A1"))
    }

    @Test
    fun mergeNavigation_preservesExtendedFieldsAndOtherNavAppsAreRecognised() {
        val primary = NavigationState(metersToTurn = 100, roundaboutExitAngle = 90, progress = RouteProgress.REROUTING, currentRoad = "Main")
        val secondary = NavigationState(
            maneuver = Maneuver.ROUNDABOUT,
            isRoundaboutClockwise = false,
            roundaboutExitNumber = 3,
            waypoint = 2,
        )
        val merged = mergeNavigation(listOf(primary, secondary))!!
        assertEquals(90, merged.roundaboutExitAngle)
        assertTrue(merged.isRerouting)
        assertEquals(false, merged.isRoundaboutClockwise)
        assertEquals("Main", merged.currentRoad)
        assertEquals(3, merged.roundaboutExitNumber)
        assertEquals(2, merged.waypoint)

        assertTrue(CanboxNotificationListener.isNavigationApp("com.tomtom.gplay.navapp"))
        assertTrue(CanboxNotificationListener.isNavigationApp("com.here.app.maps"))
        assertTrue(CanboxNotificationListener.isNavigationApp("app.organicmaps"))
    }

    @Test
    fun routeProgress_mapsToCorrectDisplayTypesInPlanner() {
        val prep = CanboxPlanner.plan(setOf(CanboxExtra.TURN_ARROWS), CarSnapshot(navigation = NavigationState(progress = RouteProgress.PREPARING)), emptyMap())
        assertEquals(CanboxFrames.Display.PREPARING, prep.frames[slot(0x115)]!![0].toInt() and 0xFF)

        val calc = CanboxPlanner.plan(setOf(CanboxExtra.TURN_ARROWS), CarSnapshot(navigation = NavigationState(progress = RouteProgress.CALCULATING)), emptyMap())
        assertEquals(CanboxFrames.Display.CALCULATING, calc.frames[slot(0x115)]!![0].toInt() and 0xFF)

        val reroute = CanboxPlanner.plan(setOf(CanboxExtra.TURN_ARROWS), CarSnapshot(navigation = NavigationState(progress = RouteProgress.REROUTING)), emptyMap())
        assertEquals(CanboxFrames.Display.RECALCULATING, reroute.frames[slot(0x115)]!![0].toInt() and 0xFF)

        val parsedPrep = NavigationParser.parse("Preparing route...", "", "")
        assertNotNull(parsedPrep)
        assertEquals(RouteProgress.PREPARING, parsedPrep?.progress)
        assertTrue(parsedPrep?.isPreparing == true)

        val parsedCalc = NavigationParser.parse("Route wird berechnet...", "", "")
        assertNotNull(parsedCalc)
        assertEquals(RouteProgress.CALCULATING, parsedCalc?.progress)
        assertTrue(parsedCalc?.isCalculating == true)
    }

    @Test
    fun roundaboutExit_isKeptWhileLeavingIt() {
        // As Maps sent it on an emulated drive: 13 on the way there, 12 with -1 inside.
        val approach = mapOf("active" to true, "turnEvent" to 13, "turnSide" to 2, "turnAngle" to 90, "turnNumber" to 1, "roundaboutClockwise" to false)
        val inside = mapOf("active" to true, "turnEvent" to 12, "turnSide" to 2, "turnAngle" to -1, "turnNumber" to -1)
        val kept = roundaboutToKeep(roundaboutToKeep(null, approach), inside)
        val state = drivebyState(withRoundabout(inside, kept))!!
        assertEquals(90, state.roundaboutExitAngle)
        assertEquals(false, state.isRoundaboutClockwise)
        // Forgotten after the next turn: a later roundabout doesn't inherit it.
        assertNull(roundaboutToKeep(kept, mapOf("active" to true, "turnEvent" to 4)))
        assertNull(roundaboutToKeep(kept, inside + ("rerouting" to true)))
    }
}
