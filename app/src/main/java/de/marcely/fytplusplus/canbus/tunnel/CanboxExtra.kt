package de.marcely.fytplusplus.canbus.tunnel

/** What one checkbox of the canbox feature switches on. Each works on its own. */
enum class CanboxExtra(
    /** Saved in the preferences; keep stable. */
    val id: String,
    val group: Group,
    val title: String,
    val description: String,
    val ids: List<Int>,
) {
    AUDIO_SOURCE(
        "audio_source", Group.AUDIO, "Audio source and frequency",
        "Radio band and frequency, Bluetooth, media and call state on the cluster. Media apps show as Bluetooth audio.",
        listOf(0x122),
    ),
    RADIO_PRESET("radio_preset", Group.AUDIO, "Radio preset number", "The station button in use.", listOf(0x195)),
    FM_NAME("fm_name", Group.AUDIO, "FM station name", "The RDS name of the station.", listOf(0x4E8)),
    DAB_NAME("dab_name", Group.AUDIO, "DAB station name", "What a DAB app reports as its title.", listOf(0x4B7)),
    TRACK_TITLE("track_title", Group.AUDIO, "Track title", "The title of what is playing.", listOf(0x4F6)),
    USB_TITLE(
        "usb_title", Group.AUDIO, "USB media title",
        "The title again, on the ID for USB media, while the head unit's own player is in front.",
        listOf(0x490),
    ),
    CALL_STATE("call_state", Group.PHONE, "Phone call status", "Tells the car that a Bluetooth call is running.", listOf(0x173)),
    CALL_NUMBER("call_number", Group.PHONE, "Caller number", "The number of the current call.", listOf(0x485)),
    CALL_NAME("call_name", Group.PHONE, "Caller name", "The contact name of the current call.", listOf(0x4F8)),
    TURN_ARROWS(
        "turn_arrows", Group.NAVIGATION, "Turn-by-turn arrows",
        "Distance to the next turn, its bar, and the arrows you assigned below. From Driveby Auto, else the navigation " +
            "app's notification.",
        listOf(0x115, 0x123),
    ),
    TRIP("trip", Group.NAVIGATION, "Distance and time to destination",
            "From Driveby Auto, else the navigation app's notification.", listOf(0x1E7)),
    DESTINATION(
        "destination", Group.NAVIGATION, "Destination name",
        "Where the route goes, as Driveby Auto says; else the next road, or a destination another app sends to FYT++.",
        listOf(0x49B),
    ),
    SPEED_LIMIT(
        "speed_limit", Group.NAVIGATION, "Speed limit",
        "The limit on Maps' sign, from Driveby Auto, or one another app sends to FYT++. Maps on its own screen " +
            "shows it only with its speed limits setting on.",
        listOf(0x1E5),
    ),
    SPEED_CAMERA(
        "speed_camera", Group.NAVIGATION, "Speed cameras",
        "The camera a warner app warns of, with its limit (from the sources above). Unconfirmed: the cluster may " +
            "show nothing.",
        listOf(0x1E5),
    ),
    HEADING(
        "heading", Group.CAR, "GPS heading",
        "The driving direction: the cluster's compass while no route is shown, and to the telematics unit. The position itself is not sent. Sends the head unit identity along, as the cluster expects it.",
        listOf(0x115, 0x560, 0x570),
    ),
    LANGUAGE_VOLUME("language_volume", Group.CAR, "Language and volume", "The cluster language (the system's, or one you pick) and the head unit's volume step.", listOf(0x197)),
    IDENTITY(
        "identity", Group.CAR, "Head unit identity and boot message",
        "Unit type as the OEM head unit reports it, and its message after booting.",
        listOf(0x100, 0x0FA),
    ),
    IDLE_FRAMES(
        "idle_frames", Group.CAR, "Unused OEM frames",
        "Frames the OEM unit sends with fixed contents. Only try these if the car misses something.",
        CanboxFrames.idle.keys.toList(),
    ),
    NETWORK_MANAGEMENT(
        "network_management", Group.CAR, "Network management",
        "Replays what the OEM unit says when it is alone on the bus (\"limp home\"). This is not real network " +
            "management: in the car logs the cluster and the gateway keep their own ring without the head unit. " +
            "It may keep modules awake: watch the battery.",
        listOf(0x440),
    );

    enum class Group(val title: String) {
        AUDIO("Audio"),
        PHONE("Phone"),
        NAVIGATION("Navigation"),
        CAR("Car and head unit"),
    }

    val needsNotifications: Boolean
        get() = this == TURN_ARROWS || this == TRIP || this == DESTINATION || this == TRACK_TITLE ||
            this == USB_TITLE || this == DAB_NAME || this == AUDIO_SOURCE

    companion object {
        /**
         * What is sent along with [extras] without being ticked: the OEM unit announces itself on every view
         * and a cluster that gets a lone compass frame may show nothing (the connection test does the same).
         */
        fun withImplied(extras: Set<CanboxExtra>): Set<CanboxExtra> =
            if (HEADING in extras) extras + IDENTITY else extras

        fun fromIds(ids: Set<String>): Set<CanboxExtra> = entries.filterTo(mutableSetOf()) { it.id in ids }
    }
}
