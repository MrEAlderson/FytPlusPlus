package de.marcely.fytplusplus.privacy

import de.marcely.fytplusplus.privacy.gnss.AgnssServer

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
        "Applying...",
        Level.WAITING,
        checks.map { if (it.state == Check.State.PROBLEM) Check(it.title, Check.State.WAITING, "Checking...") else it }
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
        if (device == null) return Verdict("Status unknown", Verdict.Level.NEUTRAL, detail = "Needs root access.")
        if (!device.serviceExists) {
            return Verdict(
                "Nothing to change",
                Verdict.Level.NEUTRAL,
                detail = "This unit has no GPS assistance service (unicore_service)."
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
            successes > 0 -> "The firmware's provider answered recently."
            failures > 0 -> "$failures failed attempts in the recent log and no success: the provider in China answers too slowly for this unit."
            else -> "No recent attempts in the log."
        }
        return Verdict(
            "Uses Rx Networks (China)",
            Verdict.Level.NEUTRAL,
            listOf(
                Check("Assistance service", if (device.isDaemonRunning) Check.State.OK else Check.State.WAITING,
                    if (device.isDaemonRunning) "Running" else "Not running"),
                Check("Downloads", if (successes > 0) Check.State.OK else Check.State.WAITING, detail)
            )
        )
    }

    private fun off(device: DeviceStatus): Verdict {
        val stopped = !device.isDaemonRunning
        return Verdict(
            if (stopped) "Off" else "Not off yet",
            if (stopped) Verdict.Level.WORKING else Verdict.Level.PROBLEM,
            listOf(
                Check(
                    "Assistance service",
                    if (stopped) Check.State.OK else Check.State.PROBLEM,
                    if (stopped) "Stopped. GPS works on its own; the first fix after a long stop can take longer." else "Still running"
                )
            ),
            detail = if (stopped) "Nothing is downloaded." else "The service is still running."
        )
    }

    private fun own(device: DeviceStatus, own: OwnProviderInfo, nowMillis: Long): Verdict {
        val checks = ArrayList<Check>()

        checks += Check(
            "Assistance service",
            if (device.isDaemonRunning) Check.State.OK else Check.State.PROBLEM,
            if (device.isDaemonRunning) "Running" else "Not running (${device.serviceState.ifEmpty { "unknown" }})"
        )

        val redirectOk = device.isRedirectActive && device.redirectPort == own.serverPort && own.serverPort > 0
        checks += Check(
            "Redirect to FYT++",
            if (redirectOk) Check.State.OK else Check.State.PROBLEM,
            when {
                redirectOk -> "Active"
                !device.isRedirectActive -> "Missing"
                else -> "Points at port ${device.redirectPort}, FYT++ listens on ${own.serverPort}"
            }
        )

        checks += Check(
            "FYT++ provider",
            if (own.isServerRunning) Check.State.OK else Check.State.PROBLEM,
            if (own.isServerRunning) "Listening (127.0.0.1:${own.serverPort})" else "Not running"
        )

        val hasData = own.availableSatellites > 0
        checks += Check(
            "Satellite data",
            when {
                hasData -> Check.State.OK
                own.isDownloading -> Check.State.WAITING
                own.downloadProblem == null -> Check.State.WAITING
                else -> Check.State.PROBLEM
            },
            when {
                hasData -> buildString {
                    append("${own.availableSatellites} satellites (${systems(own.satellitesBySystem)})")
                    own.source?.let { append(" from ${sourceTitle(it)}") }
                    own.dataStoredMillis?.let { append(", downloaded ${ago(nowMillis - it)}") }
                    own.downloadProblem?.let { append(". Last update failed: $it") }
                }
                own.isDownloading -> "Downloading..."
                own.downloadProblem != null -> own.downloadProblem
                else -> "Downloaded on the first request"
            }
        )

        val request = own.lastRequest
        checks += Check(
            "Requests from the GPS",
            if (request != null) Check.State.OK else Check.State.WAITING,
            if (request != null) "Last one ${ago(nowMillis - request.atMillis)}" else "None yet. The GPS asks when an app needs location."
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
            "Accepted by the GPS service",
            if (isConfirmed) Check.State.OK else Check.State.WAITING,
            when {
                isConfirmed -> "Confirmed ${ago(nowMillis - confirmedAt!!)} (${served!!.satellites} satellites)"
                served != null -> "Data sent ${ago(nowMillis - served.atMillis)}; no confirmation yet"
                else -> "Nothing sent yet"
            }
        )

        val problem = checks.firstOrNull { it.state == Check.State.PROBLEM }
        return when {
            problem != null -> Verdict("Not working", Verdict.Level.PROBLEM, checks, "${problem.title}: ${problem.detail}")
            isConfirmed -> Verdict(
                "Working", Verdict.Level.WORKING, checks,
                "The GPS got ${served!!.satellites} satellites ${ago(nowMillis - served.atMillis)}."
            )
            served != null -> Verdict(
                "Waiting for confirmation", Verdict.Level.WAITING, checks,
                "The data was sent to the GPS ${ago(nowMillis - served.atMillis)}."
            )
            request != null && !hasData -> Verdict("Waiting for satellite data", Verdict.Level.WAITING, checks, "The GPS has already asked for it.")
            else -> Verdict("Ready", Verdict.Level.WAITING, checks, "Waiting for the GPS to ask.")
        }
    }

    fun probe(mode: ProbeMode, device: DeviceStatus?): Verdict {
        if (device == null) return Verdict("Status unknown", Verdict.Level.NEUTRAL, detail = "Needs root access.")
        val current = if (device.isGoogleProbe) "Google only" else if (device.probeUrl.isEmpty()) "Huawei + Google" else device.probeUrl
        return when (mode) {
            ProbeMode.STOCK -> Verdict("Asks $current", Verdict.Level.NEUTRAL)
            ProbeMode.GOOGLE -> when {
                device.isGoogleProbe -> Verdict("Working", Verdict.Level.WORKING, detail = "Only Google is asked.")
                device.resetprop == null -> Verdict(
                    "Not working",
                    Verdict.Level.PROBLEM,
                    detail = "Needs Magisk, KernelSU or APatch (resetprop)."
                )
                else -> Verdict("Not applied yet", Verdict.Level.PROBLEM, detail = "Still asks $current.")
            }
        }
    }

    fun fileServer(mode: FileServerMode, device: DeviceStatus?): Verdict {
        if (device == null) return Verdict("Status unknown", Verdict.Level.NEUTRAL, detail = "Needs root access.")
        val running = if (device.isFileServerListening) "running" else "not running"
        return when (mode) {
            FileServerMode.STOCK -> Verdict(
                if (device.isFileServerListening) "Open to the network" else "Open when started",
                Verdict.Level.NEUTRAL,
                detail = "The server is $running right now."
            )
            FileServerMode.BLOCK -> if (device.isFileServerBlocked) {
                Verdict("Working", Verdict.Level.WORKING, detail = "Blocked from the network. The server is $running.")
            } else {
                Verdict("Not working", Verdict.Level.PROBLEM, detail = "The block rule is missing.")
            }
        }
    }

    fun sourceTitle(source: String): String = when (source) {
        "worldwide" -> "the worldwide file"
        else -> "station ${source.take(4)}"
    }

    private fun systems(counts: Map<Char, Int>): String = listOf('G' to "GPS", 'E' to "Galileo", 'C' to "BeiDou", 'R' to "GLONASS", 'J' to "QZSS")
        .mapNotNull { (key, name) -> counts[key]?.takeIf { it > 0 }?.let { "$name $it" } }
        .joinToString(", ")

    fun ago(ms: Long): String {
        val minutes = ms / 60_000
        return when {
            ms < 60_000 -> "just now"
            minutes < 60 -> "$minutes min ago"
            minutes < 48 * 60 -> "${minutes / 60} h ago"
            else -> "${minutes / 1440} days ago"
        }
    }
}
