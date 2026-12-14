package de.marcely.fytplusplus.canbus.tunnel

/** The made up values the test screen puts on the cluster. */
data class TestValues(
    val title: String = "FYT++ Test Title",
    val stationName: String = "FYT++ FM",
    val frequency: Int = 9980,
    val preset: Int = 1,
    val callerName: String = "Max Mustermann",
    val callerNumber: String = "+49 170 1234567",
    val road: String = "Teststraße 1",
    val metersToTurn: Int = 200,
    val metersLeft: Int = 5400,
    val minutesLeft: Int = 12,
    val speedLimit: Int = 50,
    val heading: Int = 90,
    val volume: Int = 20,
)

/** What a test of one checkbox feeds the planner, and what should be seen then. */
object CanboxTest {

    fun snapshot(extra: CanboxExtra, values: TestValues, car: CarSnapshot): CarSnapshot {
        val base = CarSnapshot(language = car.language, volumeMax = 36)
        val radio = base.copy(
            appId = CarSnapshot.APP_RADIO,
            frequency = values.frequency,
            channel = values.preset - 1,
            stationName = values.stationName,
        )
        val media = base.copy(mediaTitle = values.title, mediaPackage = "test.player")
        val call = base.copy(
            phoneState = CarSnapshot.PHONE_TALK,
            phoneName = values.callerName,
            phoneNumber = values.callerNumber,
        )
        val navigation = NavigationState(
            metersToTurn = values.metersToTurn,
            maneuver = Maneuver.U_TURN,
            road = values.road,
            metersLeft = values.metersLeft,
            minutesLeft = values.minutesLeft,
        )
        return when (extra) {
            CanboxExtra.AUDIO_SOURCE, CanboxExtra.RADIO_PRESET, CanboxExtra.FM_NAME -> radio
            CanboxExtra.DAB_NAME -> base.copy(mediaTitle = values.title, mediaPackage = "test.dab")
            CanboxExtra.TRACK_TITLE -> media
            CanboxExtra.USB_TITLE -> media.copy(appId = CarSnapshot.APP_AUDIO_PLAYER)
            CanboxExtra.CALL_STATE, CanboxExtra.CALL_NUMBER, CanboxExtra.CALL_NAME -> call
            CanboxExtra.TURN_ARROWS, CanboxExtra.TRIP, CanboxExtra.DESTINATION -> base.copy(navigation = navigation)
            CanboxExtra.SPEED_LIMIT -> base.copy(speedLimit = values.speedLimit)
            CanboxExtra.SPEED_CAMERA -> base.copy(speedCamera = SpeedCamera(SpeedCamera.Kind.FIXED, values.speedLimit, 300))
            CanboxExtra.HEADING -> base.copy(heading = values.heading.toFloat())
            CanboxExtra.LANGUAGE_VOLUME -> base.copy(volume = values.volume)
            CanboxExtra.IDENTITY, CanboxExtra.IDLE_FRAMES, CanboxExtra.NETWORK_MANAGEMENT -> base
        }
    }

    /** What to look for on the cluster. Assumed where the OEM recordings can't tell. */
    fun expectation(extra: CanboxExtra, values: TestValues): String {
        val mhz = "%.2f".format(values.frequency / 100.0)
        return when (extra) {
            CanboxExtra.AUDIO_SOURCE -> "Audio view shows FM $mhz MHz."
            CanboxExtra.RADIO_PRESET -> "Audio view shows station button ${values.preset}. Test with audio source ticked."
            CanboxExtra.FM_NAME -> "Audio view shows \"${values.stationName}\"."
            CanboxExtra.DAB_NAME, CanboxExtra.TRACK_TITLE, CanboxExtra.USB_TITLE ->
                "Audio view shows \"${values.title}\". Test with audio source ticked if nothing appears."
            CanboxExtra.CALL_STATE -> "The car treats this as a running call."
            CanboxExtra.CALL_NUMBER -> "Phone view shows ${values.callerNumber}."
            CanboxExtra.CALL_NAME -> "Phone view shows ${values.callerName}."
            CanboxExtra.TURN_ARROWS -> "Navigation view shows a U-turn in ${values.metersToTurn} m with its bar."
            CanboxExtra.TRIP ->
                "Navigation view shows ${"%.1f".format(values.metersLeft / 1000.0)} km and ${values.minutesLeft} min left."
            CanboxExtra.DESTINATION -> "Navigation view shows \"${values.road}\"."
            CanboxExtra.SPEED_LIMIT -> "A ${values.speedLimit} km/h sign."
            CanboxExtra.SPEED_CAMERA -> "A fixed camera warning at ${values.speedLimit} km/h (unconfirmed)."
            CanboxExtra.HEADING -> "The compass points to ${values.heading} degrees (90 is east)."
            CanboxExtra.LANGUAGE_VOLUME -> "Cluster shows the system language; a volume popup may appear."
            CanboxExtra.IDENTITY -> "No visible change expected."
            CanboxExtra.IDLE_FRAMES -> "No visible change expected. Watch for warnings."
            CanboxExtra.NETWORK_MANAGEMENT -> "No visible change expected. The car may stay awake longer."
        }
    }
}
