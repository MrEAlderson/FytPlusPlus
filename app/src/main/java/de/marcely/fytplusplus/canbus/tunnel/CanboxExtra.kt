package de.marcely.fytplusplus.canbus.tunnel

import androidx.annotation.StringRes
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.util.str

/** What one checkbox of the canbox feature switches on. Each works on its own. */
enum class CanboxExtra(
    /** Saved in the preferences; keep stable. */
    val id: String,
    val group: Group,
    @param:StringRes private val titleRes: Int,
    @param:StringRes private val descriptionRes: Int,
    val ids: List<Int>,
) {
    AUDIO_SOURCE(
        "audio_source", Group.AUDIO, R.string.canbox_extra_audio_source_frequency,
        R.string.canbox_extra_radio_band_frequency_bluetooth_media,
        listOf(0x122),
    ),
    RADIO_PRESET("radio_preset", Group.AUDIO, R.string.canbox_extra_radio_preset_number, R.string.canbox_extra_station_button_use, listOf(0x195)),
    FM_NAME("fm_name", Group.AUDIO, R.string.canbox_extra_fm_station_name, R.string.canbox_extra_rds_name_station, listOf(0x4E8)),
    DAB_NAME("dab_name", Group.AUDIO, R.string.canbox_extra_dab_station_name, R.string.canbox_extra_what_dab_app_reports_as, listOf(0x4B7)),
    TRACK_TITLE("track_title", Group.AUDIO, R.string.canbox_extra_track_title, R.string.canbox_extra_title_what_playing, listOf(0x4F6)),
    USB_TITLE(
        "usb_title", Group.AUDIO, R.string.canbox_extra_usb_media_title,
        R.string.canbox_extra_title_again_id_usb_media,
        listOf(0x490),
    ),
    CALL_STATE("call_state", Group.PHONE, R.string.canbox_extra_phone_call_status, R.string.canbox_extra_tells_car_bluetooth_call_running, listOf(0x173)),
    CALL_NUMBER("call_number", Group.PHONE, R.string.common_caller_number, R.string.canbox_extra_number_current_call, listOf(0x485)),
    CALL_NAME("call_name", Group.PHONE, R.string.common_caller_name, R.string.canbox_extra_contact_name_current_call, listOf(0x4F8)),
    TURN_ARROWS(
        "turn_arrows", Group.NAVIGATION, R.string.canbox_extra_turn_by_turn_arrows,
        R.string.canbox_extra_distance_next_turn_bar_arrows,
        listOf(0x115, 0x123),
    ),
    TRIP("trip", Group.NAVIGATION, R.string.canbox_extra_distance_time_destination,
            R.string.canbox_extra_from_driveby_auto_else_navigation, listOf(0x1E7)),
    DESTINATION(
        "destination", Group.NAVIGATION, R.string.canbox_extra_destination_name,
        R.string.canbox_extra_where_route_goes_as_driveby,
        listOf(0x49B),
    ),
    SPEED_LIMIT(
        "speed_limit", Group.NAVIGATION, R.string.common_speed_limit,
        R.string.canbox_extra_limit_maps_sign_from_driveby,
        listOf(0x1E5),
    ),
    SPEED_CAMERA(
        "speed_camera", Group.NAVIGATION, R.string.canbox_extra_speed_cameras,
        R.string.canbox_extra_camera_warner_app_warns_limit,
        listOf(0x1E5),
    ),
    HEADING(
        "heading", Group.CAR, R.string.canbox_extra_gps_heading,
        R.string.canbox_extra_driving_direction_clusters_compass_while,
        listOf(0x115, 0x560, 0x570),
    ),
    LANGUAGE_VOLUME("language_volume", Group.CAR, R.string.common_language_volume, R.string.canbox_extra_cluster_language_systems_or_one, listOf(0x197)),
    IDENTITY(
        "identity", Group.CAR, R.string.canbox_extra_head_unit_identity_boot_message,
        R.string.canbox_extra_unit_type_as_oem_head,
        listOf(0x100, 0x0FA),
    ),
    IDLE_FRAMES(
        "idle_frames", Group.CAR, R.string.common_unused_oem_frames,
        R.string.canbox_extra_frames_oem_unit_sends_fixed,
        CanboxFrames.idle.keys.toList(),
    ),
    NETWORK_MANAGEMENT(
        "network_management", Group.CAR, R.string.canbox_extra_network_management,
        R.string.canbox_extra_replays_what_oem_unit_says,
        listOf(0x440),
    );

    val title: String get() = str(titleRes)
    val description: String get() = str(descriptionRes)

    enum class Group(@param:StringRes private val titleRes: Int) {
        AUDIO(R.string.canbox_extra_audio),
        PHONE(R.string.canbox_extra_phone),
        NAVIGATION(R.string.common_navigation),
        CAR(R.string.canbox_extra_car_head_unit);

        val title: String get() = str(titleRes)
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
