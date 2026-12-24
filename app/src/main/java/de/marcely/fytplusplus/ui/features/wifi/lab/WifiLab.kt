package de.marcely.fytplusplus.ui.features.wifi.lab

import android.content.Context
import android.net.wifi.SupplicantState
import android.net.wifi.WifiManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.shell.CommandResult
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.shell.shellQuote
import de.marcely.fytplusplus.ui.features.wifi.WifiFastConnect
import de.marcely.fytplusplus.ui.features.wifi.WifiShellOutput
import de.marcely.fytplusplus.util.DeviceState
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Measurements for finding out what makes the hotspot connect faster, run by hand from
 * Settings > Developer > Wi-Fi lab.
 *
 * What keeps it from harming the unit:
 *  - It writes nothing persistent: no system setting, no property, no Wi-Fi config file, no reboot.
 *    The only commands that change anything are `cmd wifi start-scan` and `cmd wifi set-wifi-enabled`,
 *    which FYT++'s own fast connect already uses.
 *  - The checks and the scan benchmark only read, plus ask for scans.
 *  - The connect benchmark switches Wi-Fi off and on, so it is asked for separately. Wi-Fi is put back on in
 *    every case (done, cancelled, failed), also when the screen is left.
 *  - Every shell command has a time limit, every run a cap, and everything stops when the car is switched off.
 *  - While it runs, the Bluetooth-triggered fast connect stands aside ([isBusy]).
 */
object WifiLab {
    private const val TAG = "WifiLab"

    /** Fast connect starts nothing while the lab is measuring: both would toggle and scan the same radio. */
    @Volatile
    var isBusy: Boolean = false
        private set

    const val MAX_SCAN_RUNS = 10
    const val MAX_CONNECT_RUNS = 3

    private const val SCAN_GAP_MS = 6_000L
    private const val SCAN_RESULT_TIMEOUT_MS = 12_000L
    private const val CONNECT_TIMEOUT_MS = 60_000L
    private const val CONNECT_COOLDOWN_MS = 8_000L
    private const val WIFI_STATE_TIMEOUT_MS = 12_000L

    /** Scans of the driven connect mode, from the moment Wi-Fi is on. */
    private val DRIVEN_SCAN_OFFSETS_MS = longArrayOf(0, 2_000, 4_000, 6_000, 8_000, 11_000, 14_000, 18_000, 24_000, 32_000, 42_000)

    sealed interface Precondition {
        data object Ok : Precondition
        data class Blocked(val reason: String) : Precondition
    }

    /** Whether a measurement may start now. */
    fun check(context: Context, needsHotspot: Boolean, ssid: String?): Precondition {
        if (isBusy) return Precondition.Blocked(str(R.string.wifi_lab_another_measurement_running))
        if (WifiFastConnect.status.value?.isRunning == true) {
            return Precondition.Blocked(str(R.string.wifi_lab_fast_connect_searching_right_now))
        }
        if (!DeviceState.isCarOn(context)) return Precondition.Blocked(str(R.string.wifi_lab_car_off))
        if (needsHotspot && ssid.isNullOrBlank()) return Precondition.Blocked(str(R.string.wifi_lab_pick_hotspot_first))
        return Precondition.Ok
    }

    /** Runs [block] with the busy flag set, whatever happens. */
    suspend fun <T> exclusive(block: suspend () -> T): T {
        isBusy = true
        try {
            return block()
        } finally {
            isBusy = false
        }
    }

    // ---------------------------------------------------------------- 1. what the unit offers

    /** Read-only: tools, interfaces and the `cmd wifi` subcommands this Android has. */
    suspend fun probeCapabilities(log: (String) -> Unit): String = withContext(Dispatchers.IO) {
        val probes = listOf(
            "Android" to "getprop ro.build.version.release; getprop ro.build.version.sdk",
            "Model" to "getprop ro.product.model",
            "Wi-Fi properties" to "getprop | grep -iE 'wifi|wlan|wcn' | grep -viE 'mac|serial|addr'",
            "Tools" to "for b in iw wpa_cli wpa_supplicant ip tinymix; do if command -v \$b >/dev/null 2>&1; " +
                "then echo \$b=\$(command -v \$b); else echo \$b=missing; fi; done",
            "Supplicant sockets" to "ls -d /data/vendor/wifi/wpa/sockets /data/misc/wifi/sockets 2>&1",
            "Airplane mode" to "settings get global airplane_mode_on",
            "Scan throttling" to "settings get global wifi_scan_throttle_enabled",
            "Wi-Fi status" to "cmd wifi status 2>&1 | head -40",
            "Saved networks" to "cmd wifi list-networks 2>&1 | wc -l",
            "cmd wifi subcommands" to "cmd wifi -h 2>&1 | head -150"
        )
        buildString {
            probes.forEachIndexed { i, (label, command) ->
                log("Checking ${i + 1}/${probes.size}: $label")
                val result = sh(command, 10)
                appendLine("--- $label")
                appendLine(WifiLabParse.maskAddresses((result.stdout + result.stderr).trim().ifEmpty { "(no output)" }))
            }
        }
    }

    /** True if the Tools probe found `iw`. */
    fun hasIw(capabilities: String?): Boolean =
        capabilities?.lineSequence()?.any { it.startsWith("iw=") && !it.startsWith("iw=missing") } == true

    // ---------------------------------------------------------------- 2. scan speed

    /**
     * Asks for [runs] full scans, [SCAN_GAP_MS] apart, and times each until fresh results are there. Results
     * count as fresh when they are younger than the request, which the shell's scan-results age tells.
     * With [tryIw] and a known channel it also times a scan of just that channel.
     */
    suspend fun measureScans(
        context: Context,
        ssid: String?,
        runs: Int,
        tryIw: Boolean,
        log: (String) -> Unit,
        onScan: (ScanTrial) -> Unit,
        onChannel: (ChannelScanTrial) -> Unit
    ) = withContext(Dispatchers.IO) {
        var knownFrequency: Int? = null
        for (i in 1..runs.coerceIn(1, MAX_SCAN_RUNS)) {
            if (!DeviceState.isCarOn(context)) { log("Stopped: the car was switched off."); return@withContext }
            log("Scan $i of $runs...")
            val trial = scanOnce(i, ssid)
            if (trial.targetFrequency != null) knownFrequency = trial.targetFrequency
            onScan(trial)
            log("Scan $i: ${trial.latencyMs?.let { "$it ms" } ?: "no result"}, ${trial.accessPoints} APs")
            if (i < runs) delay(SCAN_GAP_MS)
        }
        if (tryIw) {
            val freq = knownFrequency
            if (freq == null) {
                log("Channel scan skipped: the hotspot was not seen, so its channel is unknown.")
            } else {
                for (i in 1..3) {
                    if (!DeviceState.isCarOn(context)) return@withContext
                    log("Channel scan $i of 3 ($freq MHz)...")
                    val trial = channelScanOnce(i, freq)
                    onChannel(trial)
                    log("Channel scan $i: ${trial.durationMs?.let { "$it ms" } ?: "failed"} · ${trial.note}")
                    delay(3_000)
                }
            }
        }
    }

    private suspend fun scanOnce(index: Int, ssid: String?): ScanTrial {
        val startedAt = SystemClock.elapsedRealtime()
        val start = sh("cmd wifi start-scan", 10)
        val startText = start.stdout + "\n" + start.stderr
        if (!start.isSuccess || WifiShellOutput.looksLikeError(startText)) {
            return ScanTrial(index, null, 0, 0, 0, null, null, null, "start-scan failed: ${startText.trim().take(120)}")
        }
        while (SystemClock.elapsedRealtime() - startedAt < SCAN_RESULT_TIMEOUT_MS) {
            delay(250)
            val out = sh("cmd wifi list-scan-results", 8)
            val elapsed = (SystemClock.elapsedRealtime() - startedAt) / 1000.0
            val rows = WifiLabParse.scanRows(out.stdout)
            val newest = rows.mapNotNull { it.ageSeconds }.minOrNull() ?: continue
            if (newest > elapsed + 0.3) continue // still the previous scan's results
            val target = ssid?.let { WifiLabParse.findRow(rows, it) }
            return ScanTrial(
                index = index,
                latencyMs = ((elapsed - newest) * 1000).toLong().coerceAtLeast(0),
                accessPoints = rows.size,
                on24 = rows.count { it.is24Ghz },
                on5 = rows.count { it.is5Ghz },
                targetSeen = if (ssid == null) null else target != null,
                targetFrequency = target?.frequency,
                targetRssi = target?.rssi
            )
        }
        return ScanTrial(index, null, 0, 0, 0, null, null, null, "no fresh results within ${SCAN_RESULT_TIMEOUT_MS / 1000} s (throttled?)")
    }

    /** Read-only for the system: asks the driver for one channel. A busy interface just answers with an error. */
    private suspend fun channelScanOnce(index: Int, frequency: Int): ChannelScanTrial {
        val t0 = SystemClock.elapsedRealtime()
        val result = sh("iw dev wlan0 scan freq $frequency 2>&1 | head -200", 15)
        val ms = SystemClock.elapsedRealtime() - t0
        val text = result.stdout + result.stderr
        val found = text.lineSequence().count { it.startsWith("BSS ") }
        return if (found > 0) {
            ChannelScanTrial(index, frequency, ms, "$found APs on that channel")
        } else {
            ChannelScanTrial(index, frequency, null, text.trim().lineSequence().firstOrNull().orEmpty().take(120).ifEmpty { "no output" })
        }
    }

    // ---------------------------------------------------------------- 3. connect speed

    /**
     * Switches Wi-Fi off and on [runsPerMode] times in each of two modes and times how long the hotspot takes:
     *  - STOCK: nothing but Android's own search after Wi-Fi is up.
     *  - DRIVEN: the same plus a dense schedule of privileged scans, like fast connect does.
     * The hotspot has to be on at the phone. Wi-Fi is on again at the end, always.
     */
    suspend fun measureConnect(
        context: Context,
        runsPerMode: Int,
        log: (String) -> Unit,
        onTrial: (ConnectTrial) -> Unit
    ) = withContext(Dispatchers.IO) {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (wifi == null) { log("No Wi-Fi service."); return@withContext }
        if (isAirplaneModeOn(context)) { log("Airplane mode is on; not touching Wi-Fi."); return@withContext }
        try {
            val runs = runsPerMode.coerceIn(1, MAX_CONNECT_RUNS)
            // Alternating, so that a slow phone minute doesn't land on one mode only.
            for (i in 1..runs) {
                for (mode in listOf("STOCK", "DRIVEN")) {
                    if (!DeviceState.isCarOn(context)) { log("Stopped: the car was switched off."); return@withContext }
                    log("$mode run $i of $runs: Wi-Fi off...")
                    val trial = connectOnce(context, wifi, mode, i, log)
                    onTrial(trial)
                    log("$mode run $i: ${trial.connectedMs?.let { "connected after $it ms" } ?: (trial.note ?: "not connected")}")
                    if (trial.connectedMs == null && trial.enabledMs == null) return@withContext // Wi-Fi won't come up: stop here
                    delay(CONNECT_COOLDOWN_MS)
                }
            }
        } catch (e: CancellationException) {
            log("Cancelled.")
            throw e
        } finally {
            withContext(NonCancellable) {
                if (wifi.wifiState != WifiManager.WIFI_STATE_ENABLED && wifi.wifiState != WifiManager.WIFI_STATE_ENABLING) {
                    Log.i(TAG, "Putting Wi-Fi back on.")
                    setWifiEnabled(true)
                    awaitWifiState(wifi, WifiManager.WIFI_STATE_ENABLED, WIFI_STATE_TIMEOUT_MS)
                }
                log("Wi-Fi is on again.")
            }
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun connectOnce(context: Context, wifi: WifiManager, mode: String, index: Int, log: (String) -> Unit): ConnectTrial {
        setWifiEnabled(false)
        if (!awaitWifiState(wifi, WifiManager.WIFI_STATE_DISABLED, WIFI_STATE_TIMEOUT_MS)) {
            setWifiEnabled(true)
            return ConnectTrial(mode, index, null, null, null, 0, "Wi-Fi did not switch off")
        }
        delay(2_000) // let the stack settle so the run starts from a clean state

        val t0 = SystemClock.elapsedRealtime()
        setWifiEnabled(true)
        var enabledMs: Long? = null
        var associatingMs: Long? = null
        var scans = 0
        var nextScan = 0
        val driven = mode == "DRIVEN"
        while (SystemClock.elapsedRealtime() - t0 < CONNECT_TIMEOUT_MS) {
            val elapsed = SystemClock.elapsedRealtime() - t0
            if (!DeviceState.isCarOn(context)) return ConnectTrial(mode, index, enabledMs, associatingMs, null, scans, "car switched off")
            if (enabledMs == null && wifi.wifiState == WifiManager.WIFI_STATE_ENABLED) {
                enabledMs = elapsed
                log("$mode: Wi-Fi up after $elapsed ms")
            }
            if (associatingMs == null && enabledMs != null) {
                val state = try { wifi.connectionInfo?.supplicantState } catch (_: Exception) { null }
                if (state == SupplicantState.AUTHENTICATING || state == SupplicantState.ASSOCIATING ||
                    state == SupplicantState.ASSOCIATED || state == SupplicantState.FOUR_WAY_HANDSHAKE
                ) associatingMs = elapsed
            }
            if (WifiFastConnect.isWifiConnected(context)) {
                return ConnectTrial(mode, index, enabledMs, associatingMs, elapsed, scans)
            }
            if (driven && enabledMs != null && nextScan < DRIVEN_SCAN_OFFSETS_MS.size &&
                elapsed - enabledMs >= DRIVEN_SCAN_OFFSETS_MS[nextScan]
            ) {
                nextScan++
                if (associatingMs == null) { // a scan in the middle of an association can make it fail
                    sh("cmd wifi start-scan", 10)
                    scans++
                }
            }
            delay(200)
        }
        return ConnectTrial(mode, index, enabledMs, associatingMs, null, scans, "no connection within ${CONNECT_TIMEOUT_MS / 1000} s")
    }

    // ---------------------------------------------------------------- helpers

    /** Runs [command] through `sh -c` with a time limit; without `timeout` on the unit, without the limit. */
    private fun sh(command: String, timeoutSeconds: Int): CommandResult {
        val limited = SUExecutor.execute("timeout $timeoutSeconds sh -c ${shellQuote(command)}")
        if (limited.exitCode != 127) return limited
        return SUExecutor.execute("sh -c ${shellQuote(command)}")
    }

    private fun setWifiEnabled(enabled: Boolean) {
        val word = if (enabled) "enabled" else "disabled"
        val viaCmd = SUExecutor.execute("cmd wifi set-wifi-enabled $word")
        if (viaCmd.isSuccess && !WifiShellOutput.looksLikeError(viaCmd.stdout + "\n" + viaCmd.stderr)) return
        SUExecutor.execute("svc wifi ${if (enabled) "enable" else "disable"}")
    }

    private suspend fun awaitWifiState(wifi: WifiManager, wanted: Int, timeoutMs: Long): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (wifi.wifiState == wanted) return true
            delay(200)
        }
        return wifi.wifiState == wanted
    }

    private fun isAirplaneModeOn(context: Context): Boolean = try {
        Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
    } catch (_: Exception) {
        false
    }
}
