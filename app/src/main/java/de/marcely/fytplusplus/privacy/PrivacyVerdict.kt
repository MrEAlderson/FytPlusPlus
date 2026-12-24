package de.marcely.fytplusplus.privacy

import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.privacy.gnss.AgnssServer
import de.marcely.fytplusplus.util.plural
import de.marcely.fytplusplus.util.str

/** One line of the status checklist. */
data class Check(val title: String, val state: State, val detail: String) {
    enum class State { OK, PROBLEM, WAITING }
}

/** The answer to "does it work?": a few words, a sentence more if needed, and the checks behind it. */
data class Verdict(
    val headline: String,
    val level: Level,
    val checks: List<Check> = emptyList(),
    val detail: String? = null
) {
    enum class Level { WORKING, WAITING, PROBLEM, NEUTRAL }

    /**
     * While a change is being applied the device's status is still the old one, so what looks
     * like a problem is only "not done yet".
     */
    fun whileApplying(): Verdict = if (level != Level.PROBLEM) this else Verdict(
        str(R.string.common_applying),
        Level.WAITING,
        checks.map { if (it.state == Check.State.PROBLEM) Check(it.title, Check.State.WAITING, str(R.string.common_checking)) else it }
    )
}

/** What FYT++ itself knows about its own provider. */
data class OwnProviderInfo(
    val isServerRunning: Boolean,
    val serverPort: Int,
    /** Satellites that could be sent right now. */
    val availableSatellites: Int,
    val satellitesBySystem: Map<Char, Int>,
    /** Where the newest data came from ("WTZR00DEU", "worldwide"), null if there is none. */
    val source: String?,
    /** When the newest data file was stored. */
    val dataStoredMillis: Long?,
    /** Why the last download failed, null if it didn't. */
    val downloadProblem: String?,
    val isDownloading: Boolean,
    val lastRequest: AgnssServer.Served?,
    val lastServed: AgnssServer.Served?
)

object PrivacyVerdict {
    /** A confirmation older than this no longer shows the current state. */
    private const val CONFIRMATION_WINDOW_MS = 6 * 3_600_000L

    fun agnss(mode: AgnssMode, device: DeviceStatus?, own: OwnProviderInfo, nowMillis: Long): Verdict {
        if (device == null) return Verdict(str(R.string.privacy_status_unknown), Verdict.Level.NEUTRAL, detail = str(R.string.privacy_needs_root_access))
        if (!device.serviceExists) {
            return Verdict(
                str(R.string.privacy_nothing_change),
                Verdict.Level.NEUTRAL,
                detail = str(R.string.privacy_this_unit_has_no_gps)
            )
        }
        return when (mode) {
            AgnssMode.STOCK -> stock(device)
            AgnssMode.OFF -> off(device)
            AgnssMode.OWN -> own(device, own, nowMillis)
        }
    }

    private fun stock(device: DeviceStatus): Verdict {
        val failures = device.log.count { it.isFailure }
        val successes = device.log.count { it.isSuccess }
        val detail = when {
            successes > 0 -> str(R.string.privacy_firmwares_provider_answered_recently)
            failures > 0 -> str(R.string.privacy_failed_attempts_recent_log_no, failures)
            else -> str(R.string.privacy_no_recent_attempts_log)
        }
        return Verdict(
            str(R.string.privacy_uses_rx_networks_china),
            Verdict.Level.NEUTRAL,
            listOf(
                Check(str(R.string.privacy_assistance_service), if (device.isDaemonRunning) Check.State.OK else Check.State.WAITING,
                    if (device.isDaemonRunning) str(R.string.privacy_running) else str(R.string.privacy_not_running)),
                Check(str(R.string.privacy_downloads), if (successes > 0) Check.State.OK else Check.State.WAITING, detail)
            )
        )
    }

    private fun off(device: DeviceStatus): Verdict {
        val stopped = !device.isDaemonRunning
        return Verdict(
            if (stopped) str(R.string.common_off) else str(R.string.privacy_not_off_yet),
            if (stopped) Verdict.Level.WORKING else Verdict.Level.PROBLEM,
            listOf(
                Check(
                    str(R.string.privacy_assistance_service),
                    if (stopped) Check.State.OK else Check.State.PROBLEM,
                    if (stopped) str(R.string.privacy_stopped_gps_works_own_first) else str(R.string.privacy_still_running)
                )
            ),
            detail = if (stopped) str(R.string.privacy_nothing_downloaded) else str(R.string.privacy_service_still_running)
        )
    }

    private fun own(device: DeviceStatus, own: OwnProviderInfo, nowMillis: Long): Verdict {
        val checks = ArrayList<Check>()

        checks += Check(
            str(R.string.privacy_assistance_service),
            if (device.isDaemonRunning) Check.State.OK else Check.State.PROBLEM,
            if (device.isDaemonRunning) str(R.string.privacy_running) else str(R.string.privacy_not_running_2, device.serviceState.ifEmpty { str(R.string.common_unknown) })
        )

        val redirectOk = device.isRedirectActive && device.redirectPort == own.serverPort && own.serverPort > 0
        checks += Check(
            str(R.string.privacy_redirect_fyt),
            if (redirectOk) Check.State.OK else Check.State.PROBLEM,
            when {
                redirectOk -> str(R.string.common_active)
                !device.isRedirectActive -> str(R.string.privacy_missing)
                else -> str(R.string.privacy_points_at_port_fyt_plus, device.redirectPort, own.serverPort)
            }
        )

        checks += Check(
            str(R.string.privacy_fyt_plus_plus_provider),
            if (own.isServerRunning) Check.State.OK else Check.State.PROBLEM,
            if (own.isServerRunning) str(R.string.privacy_listening_127_0_0_1, own.serverPort) else str(R.string.privacy_not_running)
        )

        val hasData = own.availableSatellites > 0
        checks += Check(
            str(R.string.privacy_satellite_data),
            when {
                hasData -> Check.State.OK
                own.isDownloading -> Check.State.WAITING
                own.downloadProblem == null -> Check.State.WAITING
                else -> Check.State.PROBLEM
            },
            when {
                hasData -> buildString {
                    append(str(R.string.privacy_satellites, own.availableSatellites, systems(own.satellitesBySystem)))
                    own.source?.let { append(str(R.string.privacy_from, sourceTitle(it))) }
                    own.dataStoredMillis?.let { append(str(R.string.privacy_downloaded, ago(nowMillis - it))) }
                    own.downloadProblem?.let { append(str(R.string.privacy_last_update_failed, it)) }
                }
                own.isDownloading -> str(R.string.privacy_downloading)
                own.downloadProblem != null -> own.downloadProblem
                else -> str(R.string.privacy_downloaded_first_request)
            }
        )

        val request = own.lastRequest
        checks += Check(
            str(R.string.privacy_requests_from_gps),
            if (request != null) Check.State.OK else Check.State.WAITING,
            if (request != null) str(R.string.privacy_last_one, ago(nowMillis - request.atMillis)) else str(R.string.privacy_none_yet_gps_asks_when)
        )

        val served = own.lastServed
        val confirmedAt = served?.let { s ->
            val earliest = s.atMillis - 2_000
            device.log.lastOrNull { it.isSuccess && it.atMillis >= earliest }?.atMillis
                // The log is soon overwritten; the daemon's copy of exactly this reply stays.
                ?: device.storedReply?.takeIf { it.atMillis >= earliest && it.bytes == s.bytes }?.atMillis
        }
        val isConfirmed = confirmedAt != null && nowMillis - confirmedAt < CONFIRMATION_WINDOW_MS
        checks += Check(
            str(R.string.privacy_accepted_by_gps_service),
            if (isConfirmed) Check.State.OK else Check.State.WAITING,
            when {
                isConfirmed -> str(R.string.privacy_confirmed_satellites, ago(nowMillis - confirmedAt!!), served!!.satellites)
                served != null -> str(R.string.privacy_data_sent_no_confirmation_yet, ago(nowMillis - served.atMillis))
                else -> str(R.string.privacy_nothing_sent_yet)
            }
        )

        val problem = checks.firstOrNull { it.state == Check.State.PROBLEM }
        return when {
            problem != null -> Verdict(str(R.string.common_not_working), Verdict.Level.PROBLEM, checks, "${problem.title}: ${problem.detail}")
            isConfirmed -> Verdict(
                str(R.string.common_working), Verdict.Level.WORKING, checks,
                str(R.string.privacy_gps_got_satellites, served!!.satellites, ago(nowMillis - served.atMillis))
            )
            served != null -> Verdict(
                str(R.string.privacy_waiting_confirmation), Verdict.Level.WAITING, checks,
                str(R.string.privacy_data_was_sent_gps, ago(nowMillis - served.atMillis))
            )
            request != null && !hasData -> Verdict(str(R.string.privacy_waiting_satellite_data), Verdict.Level.WAITING, checks, str(R.string.privacy_gps_has_already_asked))
            else -> Verdict(str(R.string.common_ready), Verdict.Level.WAITING, checks, str(R.string.privacy_waiting_gps_ask))
        }
    }

    fun probe(mode: ProbeMode, device: DeviceStatus?): Verdict {
        if (device == null) return Verdict(str(R.string.privacy_status_unknown), Verdict.Level.NEUTRAL, detail = str(R.string.privacy_needs_root_access))
        val current = if (device.isGoogleProbe) str(R.string.common_google_only) else if (device.probeUrl.isEmpty()) "Huawei + Google" else device.probeUrl
        return when (mode) {
            ProbeMode.STOCK -> Verdict(str(R.string.privacy_asks, current), Verdict.Level.NEUTRAL)
            ProbeMode.GOOGLE -> when {
                device.isGoogleProbe -> Verdict(str(R.string.common_working), Verdict.Level.WORKING, detail = str(R.string.privacy_only_google_asked))
                device.resetprop == null -> Verdict(
                    str(R.string.common_not_working),
                    Verdict.Level.PROBLEM,
                    detail = str(R.string.privacy_needs_magisk_kernelsu_or_apatch)
                )
                else -> Verdict(str(R.string.privacy_not_applied_yet), Verdict.Level.PROBLEM, detail = str(R.string.privacy_still_asks, current))
            }
        }
    }

    fun fileServer(mode: FileServerMode, device: DeviceStatus?): Verdict {
        if (device == null) return Verdict(str(R.string.privacy_status_unknown), Verdict.Level.NEUTRAL, detail = str(R.string.privacy_needs_root_access))
        val running = if (device.isFileServerListening) str(R.string.privacy_running_2) else str(R.string.privacy_not_running_3)
        return when (mode) {
            FileServerMode.STOCK -> Verdict(
                if (device.isFileServerListening) str(R.string.privacy_open_network) else str(R.string.privacy_open_when_started),
                Verdict.Level.NEUTRAL,
                detail = str(R.string.privacy_server_right_now, running)
            )
            FileServerMode.BLOCK -> if (device.isFileServerBlocked) {
                Verdict(str(R.string.common_working), Verdict.Level.WORKING, detail = str(R.string.privacy_blocked_from_network_server, running))
            } else {
                Verdict(str(R.string.common_not_working), Verdict.Level.PROBLEM, detail = str(R.string.privacy_block_rule_missing))
            }
        }
    }

    fun sourceTitle(source: String): String = when (source) {
        "worldwide" -> str(R.string.privacy_worldwide_file)
        else -> str(R.string.privacy_station, source.take(4))
    }

    private fun systems(counts: Map<Char, Int>): String = listOf('G' to "GPS", 'E' to "Galileo", 'C' to "BeiDou", 'R' to "GLONASS", 'J' to "QZSS")
        .mapNotNull { (key, name) -> counts[key]?.takeIf { it > 0 }?.let { "$name $it" } }
        .joinToString(", ")

    fun ago(ms: Long): String {
        val minutes = ms / 60_000
        return when {
            ms < 60_000 -> str(R.string.common_just_now)
            minutes < 60 -> str(R.string.privacy_min_ago, minutes)
            minutes < 48 * 60 -> str(R.string.privacy_h_ago, minutes / 60)
            else -> plural(R.plurals.privacy_days_ago, (minutes / 1440).toInt(), (minutes / 1440).toInt())
        }
    }
}
