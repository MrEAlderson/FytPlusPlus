package de.marcely.fytplusplus.canbus.tunnel

import de.marcely.fytplusplus.canbus.tunnel.CanboxFrames.Source

/** Everything the head unit knows that the frames are built from. */
data class CarSnapshot(
    /** com.syu.ms' active app (`FinalMain.APP_ID_*`). */
    val appId: Int = APP_NONE,
    /** FM in 10 kHz, AM in kHz. */
    val frequency: Int? = null,
    /** com.syu.ms' channel number of the radio. */
    val channel: Int? = null,
    /** The RDS name of the station. */
    val stationName: String = "",
    /** The title a phone reports over Bluetooth; FYT's Bluetooth is outside Android's media sessions. */
    val bluetoothTitle: String = "",
    /** `FinalBt.PHONE_STATE_*`. */
    val phoneState: Int = 0,
    val phoneNumber: String = "",
    val phoneName: String = "",
    /** A call ended moments ago. */
    val isCallEnding: Boolean = false,
    val volume: Int = 0,
    val volumeMax: Int = 36,
    val language: String = "en",
    /** [language] was picked by the user, not taken from the system. */
    val isLanguageChosen: Boolean = false,
    /** Title of the media session that is playing, with its app; null = nothing plays. */
    val mediaTitle: String? = null,
    val mediaPackage: String? = null,
    val navigation: NavigationState? = null,
    /** A destination another app sent. */
    val destination: String? = null,
    val speedLimit: Int? = null,
    val isSpeedLimitMph: Boolean = false,
    val speedCamera: SpeedCamera? = null,
    val heading: Float? = null,
    /** The car is where traffic drives on the left (roundabouts go clockwise); see [DrivingSide]. */
    val isLeftHandTraffic: Boolean = false,
) {
    companion object {
        const val APP_NONE = 0
        const val APP_RADIO = 1
        const val APP_BT_PHONE = 2
        const val APP_BT_AUDIO = 3
        const val APP_AUDIO_PLAYER = 8
        const val APP_CAR_RADIO = 11

        const val PHONE_DIAL = 3
        const val PHONE_RING = 4
        const val PHONE_TALK = 5

        /** Anything higher than this can't be an AM frequency in kHz. */
        const val LOWEST_FM = 3000
    }

    /** The title of what is heard. */
    val title: String
        get() = bluetoothTitle.takeIf { appId == APP_BT_AUDIO && it.isNotBlank() } ?: mediaTitle.orEmpty()

    /** The head unit's music app is what plays. */
    val isOwnPlayer: Boolean get() = appId == APP_AUDIO_PLAYER || mediaPackage == "com.syu.music"

    val isInCall: Boolean get() = phoneState == PHONE_DIAL || phoneState == PHONE_RING || phoneState == PHONE_TALK
}

/**
 * What should be on the bus: a frame per claimed slot, a text per text slot, and the slots the box
 * should be left alone with (all others).
 */
data class CanboxPlan(
    val frames: Map<Int, ByteArray>,
    val texts: Map<Int, ByteArray>,
    /** Frames to send once per connection, three times in a row. */
    val events: Map<Int, ByteArray>,
    /** Frames with any ID, by custom slot (the position in the list). */
    val custom: List<CustomSend> = emptyList(),
)

/** A frame with an ID that has no slot of its own: [data] has 8 bytes. */
class CustomSend(val canId: Int, val data: ByteArray)

object CanboxPlanner {

    fun source(car: CarSnapshot): Source {
        when {
            car.phoneState == CarSnapshot.PHONE_RING -> return Source.CALL_RINGING
            car.phoneState == CarSnapshot.PHONE_DIAL -> return Source.CALL_DIALING
            car.phoneState == CarSnapshot.PHONE_TALK -> return Source.CALL_ACTIVE
            car.isCallEnding -> return Source.CALL_ENDING
        }
        val isDab = car.mediaPackage?.contains("dab", ignoreCase = true) == true
        return when {
            isRadio(car) -> if ((car.frequency ?: 0) >= CarSnapshot.LOWEST_FM) Source.FM else Source.AM
            isDab -> Source.DAB
            car.appId == CarSnapshot.APP_BT_AUDIO || car.mediaTitle != null -> Source.BLUETOOTH
            else -> Source.OFF
        }
    }

    private fun isRadio(car: CarSnapshot) =
        (car.appId == CarSnapshot.APP_RADIO || car.appId == CarSnapshot.APP_CAR_RADIO) && car.frequency != null

    /** The 0x115 frame of a route: the display type that fits the maneuver, with its direction. */
    private fun turnFrame(navigation: NavigationState, direction: Int, meters: Int, isLeftHand: Boolean): ByteArray {
        val d = CanboxFrames.Display
        val h = CanboxFrames.HighwayNext
        val angle = navigation.roundaboutExitAngle
        val clockwise = navigation.isRoundaboutClockwise ?: isLeftHand
        val maneuver = navigation.maneuver
        val progressDisplay = when (navigation.progress) {
            RouteProgress.PREPARING -> d.PREPARING
            RouteProgress.CALCULATING -> d.CALCULATING
            RouteProgress.REROUTING -> d.RECALCULATING
            RouteProgress.IDLE -> null
        }
        if (progressDisplay != null) return CanboxFrames.turn(0, 0, progressDisplay)

        return when {
            maneuver == Maneuver.ROUNDABOUT -> {
                val exitDirection = if (angle != null) {
                    CanboxFrames.roundaboutDirection(angle, clockwise)
                } else {
                    CanboxFrames.roundaboutFallbackDirection(navigation.roundaboutExitNumber, clockwise)
                }
                CanboxFrames.turn(
                    exitDirection,
                    meters,
                    if (clockwise) d.ROUNDABOUT_CLOCKWISE else d.ROUNDABOUT_ANTICLOCKWISE,
                )
            }
            maneuver == Maneuver.ARRIVE || maneuver == Maneuver.ARRIVE_LEFT || maneuver == Maneuver.ARRIVE_RIGHT -> {
                val waypoint = navigation.waypoint
                val display = when {
                    meters == 0 -> d.ARRIVED
                    waypoint != null -> {
                        val side = when (maneuver) {
                            Maneuver.ARRIVE_RIGHT -> 1
                            Maneuver.ARRIVE_LEFT -> 2
                            else -> 0
                        }
                        h.arriveAtPoint(waypoint, side)
                    }
                    else -> CanboxFrames.displayFor(maneuver) ?: d.ARRIVING
                }
                CanboxFrames.turn(if (meters == 0) 0 else direction, meters, display)
            }
            else -> CanboxFrames.turn(direction, meters, CanboxFrames.displayFor(maneuver) ?: d.FORWARD_STREET)
        }
    }

    fun plan(extras: Set<CanboxExtra>, car: CarSnapshot, arrows: Map<Maneuver, Int>): CanboxPlan {
        val frames = LinkedHashMap<Int, ByteArray>()
        val texts = LinkedHashMap<Int, ByteArray>()
        val events = LinkedHashMap<Int, ByteArray>()
        fun frame(id: Int, data: ByteArray) = frames.set(CanboxProtocol.slot(id), data)
        fun text(id: Int, value: String, isDestination: Boolean = false) =
            texts.set(CanboxProtocol.slot(id), CanboxFrames.text(value, isDestination))

        val source = source(car)
        val isMedia = source == Source.BLUETOOTH
        val title = car.title
        val navigation = car.navigation
        val direction = navigation?.maneuver?.let { arrows[it] } ?: CanboxFrames.TBT_NONE

        for (extra in extras) when (extra) {
            CanboxExtra.AUDIO_SOURCE -> frame(0x122, CanboxFrames.audioSource(source, car.frequency.takeIf { isRadio(car) }))
            CanboxExtra.RADIO_PRESET -> {
                // Assumed: the radio's channels are groups of six presets per band.
                val preset = car.channel?.takeIf { isRadio(car) && it in 0..29 }?.let { it % 6 + 1 }
                frame(0x195, CanboxFrames.radioPreset(preset))
            }
            CanboxExtra.FM_NAME -> text(0x4E8, if (source == Source.FM) car.stationName.trim() else "")
            CanboxExtra.DAB_NAME -> text(0x4B7, if (source == Source.DAB) title else "")
            CanboxExtra.TRACK_TITLE -> text(0x4F6, if (isMedia) title else "")
            CanboxExtra.USB_TITLE ->
                text(0x490, if (isMedia && car.isOwnPlayer) title else "")
            CanboxExtra.CALL_STATE -> frame(0x173, CanboxFrames.phoneStatus(car.isInCall))
            CanboxExtra.CALL_NUMBER -> text(0x485, if (car.isInCall) car.phoneNumber else "")
            CanboxExtra.CALL_NAME -> text(0x4F8, if (car.isInCall) car.phoneName else "")
            CanboxExtra.TURN_ARROWS -> {
                val meters = navigation?.metersToTurn
                val isLoading = navigation != null &&
                    (navigation.isPreparing || navigation.isCalculating || navigation.isRerouting)
                // Without a route 0x115 is left to the box, which shows its compass there.
                if (isLoading) frame(0x115, turnFrame(navigation!!, direction, meters ?: 0, car.isLeftHandTraffic))
                else if (meters != null) frame(0x115, turnFrame(navigation!!, direction, meters, car.isLeftHandTraffic))
                frame(0x123, CanboxFrames.turnBar(meters))
            }
            CanboxExtra.TRIP -> frame(
                0x1E7,
                if (navigation == null) CanboxFrames.noDestination
                else CanboxFrames.destination(
                    navigation.metersLeft,
                    navigation.minutesLeft,
                    CanboxFrames.tripDirection(navigation, arrows, car.isLeftHandTraffic),
                    navigation.metersToTurn,
                ),
            )
            CanboxExtra.DESTINATION -> {
                val dest = car.destination?.trim()?.ifEmpty { null }
                    ?: navigation?.destination?.trim()?.ifEmpty { null }
                    ?: navigation?.road?.trim()?.ifEmpty { null }
                    ?: navigation?.currentRoad?.trim().orEmpty()
                text(0x49B, dest, isDestination = true)
            }
            // Both share one frame, which each fills with what is ticked.
            CanboxExtra.SPEED_LIMIT, CanboxExtra.SPEED_CAMERA -> frame(
                0x1E5,
                CanboxFrames.speedInfo(
                    car.speedLimit.takeIf { CanboxExtra.SPEED_LIMIT in extras },
                    car.isSpeedLimitMph,
                    car.speedCamera.takeIf { CanboxExtra.SPEED_CAMERA in extras },
                ),
            )
            CanboxExtra.HEADING -> {
                // A route (including preparing/calculating/rerouting) owns 0x115; without one it is the compass.
                val routeOwnsTurnFrame = CanboxExtra.TURN_ARROWS in extras &&
                    navigation != null && (navigation.isPreparing || navigation.isCalculating || navigation.isRerouting || navigation.metersToTurn != null)
                // Without a heading the compass would stand still at north: better the box's own.
                if (!routeOwnsTurnFrame && car.heading != null) {
                    frame(0x115, CanboxFrames.compass(car.heading))
                }
                frame(0x560, CanboxFrames.heading(car.heading))
                frame(0x570, CanboxFrames.noPosition)
            }
            CanboxExtra.LANGUAGE_VOLUME -> frame(
                0x197,
                CanboxFrames.languageVolume(car.language, CanboxFrames.clusterVolume(car.volume, car.volumeMax), car.isLanguageChosen),
            )
            CanboxExtra.IDENTITY -> {
                frame(0x100, CanboxFrames.identity)
                events[CanboxProtocol.slot(0x0FA)] = CanboxFrames.bootEvent
            }
            CanboxExtra.IDLE_FRAMES -> CanboxFrames.idle.forEach { (id, data) -> frame(id, data) }
            CanboxExtra.NETWORK_MANAGEMENT -> frame(0x440, CanboxFrames.networkManagement)
        }
        return CanboxPlan(frames, texts, events)
    }
}
