package de.marcely.fytplusplus.ui.features.wifi.lab

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One row of `cmd wifi list-scan-results`. */
internal data class ScanRow(
    val bssid: String,
    val frequency: Int,
    val rssi: Int,
    /** Seconds since the access point was last seen; null if the column is unknown. */
    val ageSeconds: Double?,
    /** SSID column plus capability flags, as printed. */
    val rest: String
) {
    val is24Ghz: Boolean get() = frequency in 2400..2500
    val is5Ghz: Boolean get() = frequency in 4900..5900
}

/** Parsing and masking, free of Android so that it can be unit tested. */
internal object WifiLabParse {

    private val ROW = Regex(
        """^\s*([0-9a-fA-F]{2}(?::[0-9a-fA-F]{2}){5})\s+(\d+)\s+(-?\d+)(?:\([^)]*\))?\s+(\S+)\s+(.*)$"""
    )
    private val MAC = Regex("""(?i)\b[0-9a-f]{2}(?::[0-9a-f]{2}){5}\b""")

    fun scanRows(output: String): List<ScanRow> = output.lineSequence().mapNotNull { line ->
        val m = ROW.matchEntire(line) ?: return@mapNotNull null
        ScanRow(
            bssid = m.groupValues[1],
            frequency = m.groupValues[2].toIntOrNull() ?: return@mapNotNull null,
            rssi = m.groupValues[3].toIntOrNull() ?: return@mapNotNull null,
            ageSeconds = m.groupValues[4].toDoubleOrNull(),
            rest = m.groupValues[5]
        )
    }.toList()

    /** The row of [ssid], or null. Matches the quoted or the bare name at the start of the SSID column. */
    fun findRow(rows: List<ScanRow>, ssid: String): ScanRow? = rows.firstOrNull { row ->
        val rest = row.rest.trimStart()
        listOf("\"$ssid\"", ssid).any {
            rest.startsWith(it, ignoreCase = true) && (rest.length == it.length || rest[it.length].isWhitespace())
        }
    }

    /** Hardware addresses stay out of the exported file. */
    fun maskAddresses(text: String): String = MAC.replace(text, "xx:xx:xx:xx:xx:xx")

    fun median(values: List<Long>): Long? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        return if (sorted.size % 2 == 1) sorted[sorted.size / 2] else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2
    }
}

/** One `cmd wifi start-scan` and how long until fresh results showed up. */
data class ScanTrial(
    val index: Int,
    /** Request until the scan finished, estimated from the age of the results; null if none came. */
    val latencyMs: Long?,
    val accessPoints: Int,
    val on24: Int,
    val on5: Int,
    val targetSeen: Boolean?,
    val targetFrequency: Int?,
    val targetRssi: Int?,
    val note: String? = null
)

/** One `iw ... scan freq` on the hotspot's channel only. */
data class ChannelScanTrial(val index: Int, val frequency: Int, val durationMs: Long?, val note: String)

/** One Wi-Fi off/on cycle until the hotspot is joined. All times are from the moment Wi-Fi was switched on. */
data class ConnectTrial(
    val mode: String,
    val index: Int,
    val enabledMs: Long?,
    val associatingMs: Long?,
    val connectedMs: Long?,
    val scans: Int,
    val note: String? = null
)

/** Everything measured in this visit, in the order it was run. */
data class WifiLabData(
    val capabilities: String? = null,
    val targetSsid: String? = null,
    val scanTrials: List<ScanTrial> = emptyList(),
    val channelTrials: List<ChannelScanTrial> = emptyList(),
    val connectTrials: List<ConnectTrial> = emptyList()
) {
    val isEmpty: Boolean
        get() = capabilities == null && scanTrials.isEmpty() && channelTrials.isEmpty() && connectTrials.isEmpty()
}

/** The exported text file. */
object WifiLabReport {

    fun build(data: WifiLabData, now: Date = Date()): String = buildString {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(now)
        appendLine("FYT++ Wi-Fi lab report, $stamp")
        appendLine("Hotspot tested: ${data.targetSsid ?: "none selected"}")
        appendLine("Hardware addresses are masked. Other networks' names are not recorded.")
        appendLine()

        data.capabilities?.let {
            appendLine("===== What this unit offers =====")
            appendLine(it.trimEnd())
            appendLine()
        }

        if (data.scanTrials.isNotEmpty()) {
            appendLine("===== Scan speed (cmd wifi start-scan, full 2.4 + 5 GHz) =====")
            val ok = data.scanTrials.mapNotNull { it.latencyMs }
            appendLine("scans: ${data.scanTrials.size}, answered: ${ok.size}")
            if (ok.isNotEmpty()) {
                appendLine("latency ms: min ${ok.min()}, median ${WifiLabParse.median(ok)}, max ${ok.max()}")
            }
            data.scanTrials.forEach {
                appendLine(
                    "#${it.index}: ${it.latencyMs?.let { ms -> "$ms ms" } ?: "no result"}, ${it.accessPoints} APs " +
                        "(2.4 GHz ${it.on24}, 5 GHz ${it.on5}), hotspot " +
                        when (it.targetSeen) {
                            true -> "seen at ${it.targetFrequency} MHz, ${it.targetRssi} dBm"
                            false -> "not seen"
                            null -> "unknown"
                        } + (it.note?.let { n -> " · $n" } ?: "")
                )
            }
            appendLine()
        }

        if (data.channelTrials.isNotEmpty()) {
            appendLine("===== Channel-limited scan (iw, experimental) =====")
            val ok = data.channelTrials.mapNotNull { it.durationMs }
            if (ok.isNotEmpty()) appendLine("duration ms: min ${ok.min()}, median ${WifiLabParse.median(ok)}, max ${ok.max()}")
            data.channelTrials.forEach {
                appendLine("#${it.index}: ${it.frequency} MHz, ${it.durationMs?.let { ms -> "$ms ms" } ?: "failed"} · ${it.note}")
            }
            appendLine()
        }

        if (data.connectTrials.isNotEmpty()) {
            appendLine("===== Connect speed (Wi-Fi off, then on, until the hotspot is joined) =====")
            data.connectTrials.groupBy { it.mode }.forEach { (mode, trials) ->
                val joined = trials.mapNotNull { it.connectedMs }
                appendLine("$mode: ${trials.size} runs, joined ${joined.size}" +
                    (WifiLabParse.median(joined)?.let { ", median $it ms, best ${joined.min()} ms, worst ${joined.max()} ms" } ?: ""))
            }
            data.connectTrials.forEach {
                appendLine(
                    "${it.mode} #${it.index}: wifi on ${fmt(it.enabledMs)}, associating ${fmt(it.associatingMs)}, " +
                        "connected ${fmt(it.connectedMs)}, ${it.scans} scans" + (it.note?.let { n -> " · $n" } ?: "")
                )
            }
            appendLine()
        }
    }

    private fun fmt(ms: Long?): String = ms?.let { "$it ms" } ?: "-"
}
