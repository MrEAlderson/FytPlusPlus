package de.marcely.fytplusplus.ui.features.wifi

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.SupplicantState
import android.net.wifi.WifiManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.annotation.StringRes
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.events.EventCategory
import de.marcely.fytplusplus.events.EventLevel
import de.marcely.fytplusplus.events.EventLog
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.AppScope
import de.marcely.fytplusplus.util.DeviceState
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.plural
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Gets the head unit onto one of the configured hotspots as fast as Android allows.
 *
 * Why the stock behavior is slow or flaky on a FYT 7870 (Android 13):
 *  - While disconnected, Android scans by itself only after 20, 40, 80, then every 160 s. A hotspot
 *    that comes up just after one of those scans is found minutes later.
 *  - App scan requests (`WifiManager.startScan()`, Automate's "find nearby networks") are throttled
 *    to 4 per 2 minutes in the foreground and 1 per 30 minutes in the background. A throttled request
 *    fails silently and the app keeps getting the old results, which is why spamming scans finds
 *    nothing new until the Settings app (which is exempt) scans again.
 *    The shell holds NETWORK_SETTINGS, so `cmd wifi start-scan` is exempt in the same way.
 *  - The results of every scan feed Android's auto-join. One privileged scan is enough to connect
 *    to a saved network as soon as the hotspot is visible.
 *  - After failed attempts (hotspot still starting, DHCP timeout), Android blocks the BSSID or the
 *    whole network for 5 minutes, doubling on repeats. Connecting by hand in Settings lifts that.
 *    `cmd wifi connect-network` would need the passphrase and root, and overwrites the saved
 *    network, so FYT++ toggles Wi-Fi instead, which also clears those temporary blocks (once, with
 *    a cooldown).
 *
 * Power: runs only while the car is on (display on, no ACC OFF), takes no wake lock, is bounded in
 * time and number of scans, and switches Wi-Fi back off if it switched it on and the car is switched off.
 */
object WifiFastConnect {
    private const val TAG = "WifiFastConnect"

    enum class Trigger(@param:StringRes private val labelRes: Int, val mayEnableWifi: Boolean) {
        /** FYT Bluetooth event (phone connected). Switching Wi-Fi on is part of the feature. */
        BLUETOOTH(R.string.wifi_fast_connect_bluetooth_event, true),

        /** ACC ON / boot. The firmware restores Wi-Fi itself; this only speeds up the search. */
        WAKE(R.string.wifi_fast_connect_wake_up_acc_boot, false),

        /** "Connect now" in the Features screen. */
        MANUAL(R.string.wifi_fast_connect_manual_start, true);

        val label: String get() = str(labelRes)
    }

    data class Status(val isRunning: Boolean, val message: String, val atMillis: Long)

    /** Offsets from the (re)start of a search at which a privileged scan is requested: dense first, then backing off. */
    internal val SCAN_SCHEDULE_MS = longArrayOf(
        0, 4_000, 8_000, 13_000, 19_000, 26_000, 34_000, 44_000, 56_000, 70_000, 85_000, 100_000, 120_000
    )

    /** A search ends this long after its (re)start; the last scan still gets time to be acted on. */
    private const val SEARCH_WINDOW_MS = 130_000L

    /** Hard cap for one session, including restarts by later triggers. */
    private const val MAX_SESSION_MS = 5 * 60_000L

    /** Upper bound on scans per session. Scans briefly share the radio with Bluetooth audio. */
    private const val MAX_SCANS_PER_SESSION = 24

    private const val POLL_MS = 500L

    private const val COLD_BOOT_DEDUPE_MS = 3 * 60_000L

    /** Guarded by [lock]. elapsedRealtime of the last cold-boot start; 0 = none in this process. */
    private var lastColdBootStartAt = 0L

    /** A full 2.4 + 5 GHz scan (passive on DFS channels) usually takes 2-5 s. */
    private const val SCAN_SETTLE_MS = 4_000L
    private const val SCAN_RESULT_MAX_AGE_S = 15.0

    private const val ACCESS_WAIT_MS = 15_000L

    /** After ACC ON (or with airplane mode on) the firmware restores Wi-Fi by itself; don't race it. */
    private const val FIRMWARE_GRACE_MS = 15_000L
    private const val WIFI_ENABLE_TIMEOUT_MS = 12_000L
    private const val WIFI_DISABLE_TIMEOUT_MS = 6_000L

    /** Target seen in scans for this long without Android joining it means it is blocked: reset Wi-Fi. */
    private const val VISIBLE_NOT_JOINING_MS = 20_000L
    private const val MIN_SIGHTINGS_BEFORE_RESET = 2

    /** Never toggle Wi-Fi more often than this, across sessions. */
    private const val WIFI_RESET_COOLDOWN_MS = 10 * 60_000L

    /** Without shell access: how long to wait for Android's own auto-join after the single app scan. */
    private const val NO_ACCESS_WAIT_MS = 20_000L

    private val CONNECTING_STATES = setOf(
        SupplicantState.AUTHENTICATING,
        SupplicantState.ASSOCIATING,
        SupplicantState.ASSOCIATED,
        SupplicantState.FOUR_WAY_HANDSHAKE,
        SupplicantState.GROUP_HANDSHAKE,
        // L2 done, IP not yet assigned (the session checks for a full connection first).
        SupplicantState.COMPLETED
    )

    private val lock = Any()

    /** The current session; guarded by [lock]. */
    private var active: Session? = null

    /** elapsedRealtime of the last Wi-Fi reset; 0 = never. */
    @Volatile
    private var lastWifiResetAt = 0L

    private val _status = MutableStateFlow<Status?>(null)

    /** Live progress and the outcome of the latest session in this process. */
    val status: StateFlow<Status?> = _status.asStateFlow()

    /**
     * Starts a session, or, if one is already running, restarts its scan schedule: a later trigger
     * (the phone connecting via Bluetooth during the ACC ON search) means the hotspot is probably
     * starting right now. Returns the new session's job, or null if none was started.
     */
    fun start(context: Context, trigger: Trigger, coldBoot: Boolean = false): Job? {
        if (de.marcely.fytplusplus.ui.features.wifi.lab.WifiLab.isBusy) {
            Log.d(TAG, "Wi-Fi lab is measuring; ignoring $trigger.")
            return null
        }
        val appContext = context.applicationContext ?: context
        val prefs = PreferenceManager.getInstance(appContext)
        if (!prefs.isWifiWithBluetoothEnabled) return null
        val ssids = prefs.wifiWithBluetoothSsids
        if (ssids.isEmpty()) {
            Log.d(TAG, "No SSID configured; ignoring $trigger.")
            return null
        }
        if (!DeviceState.isCarOn(appContext)) {
            Log.d(TAG, "Car is off; ignoring $trigger.")
            return null
        }
        synchronized(lock) {
            if (coldBoot) {
                // The notification listener and BOOT_COMPLETED both report the same boot: search once.
                val nowMs = SystemClock.elapsedRealtime()
                if (lastColdBootStartAt != 0L && nowMs - lastColdBootStartAt in 0 until COLD_BOOT_DEDUPE_MS) return null
                lastColdBootStartAt = nowMs
            }
            val current = active
            if (current != null && !current.closing) {
                current.restartRequested = true
                if (trigger.mayEnableWifi) current.enableWifiRequested = true
                Log.i(TAG, "$trigger: search already running; restarting its scan schedule.")
                return null
            }
            val session = Session(appContext, trigger, ssids)
            active = session
            val job = AppScope.scope.launch { session.execute() }
            session.job = job
            return job
        }
    }

    /** Stops a running session (ACC OFF). If it had switched Wi-Fi on, it switches it back off. */
    fun abort(reason: String) {
        val session = synchronized(lock) { active } ?: return
        Log.i(TAG, "Aborting: $reason")
        session.job?.cancel(CancellationException(reason))
    }

    /**
     * True if the head unit has a Wi-Fi network with an IP address. All networks are checked, not
     * only the default one: with a 4G SIM the default network can stay cellular while Wi-Fi is
     * connected but not (yet) validated.
     */
    fun isWifiConnected(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
            @Suppress("DEPRECATION")
            val networks = cm.allNetworks
            networks.any { network ->
                cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
                    cm.getLinkProperties(network)?.linkAddresses?.any {
                        !it.address.isLinkLocalAddress && !it.address.isLoopbackAddress
                    } == true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun publish(isRunning: Boolean, message: String) {
        _status.value = Status(isRunning, message, System.currentTimeMillis())
    }

    private fun now(): Long = SystemClock.elapsedRealtime()

    /** `"A"`, or `"A" or "B"`, for status messages. */
    private fun quoted(ssids: List<String>): String = ssids.joinToString(str(R.string.wifi_fast_connect_or)) { "\"$it\"" }

    private class CarOffException : Exception("the car was switched off")

    private class Session(
        private val context: Context,
        private val trigger: Trigger,
        private val ssids: List<String>
    ) {
        @Volatile
        var job: Job? = null

        // Guarded by WifiFastConnect.lock.
        var closing = false
        var restartRequested = false
        var enableWifiRequested = false

        private val startedAt = now()
        private val wifiManager = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        private var scans = 0
        private var enabledByUs = false
        private var resetDone = false
        private var resetSkippedByCooldown = false

        /** Nothing had to be done, or the run was cut short. */
        private var isUneventful = false

        suspend fun execute() {
            var message: String? = null
            try {
                publish(true, str(R.string.wifi_fast_connect_looking, quoted(ssids), trigger.label))
                message = run()
            } catch (_: CarOffException) {
                isUneventful = true
                message = str(R.string.wifi_fast_connect_stopped_car_was_switched_off)
            } catch (e: CancellationException) {
                isUneventful = true
                message = str(R.string.common_stopped, e.message ?: "cancelled")
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "Fast connect failed", e)
                message = str(R.string.common_failed, e.message ?: e.javaClass.simpleName)
            } finally {
                restoreWifiIfCarOff()
                synchronized(lock) {
                    closing = true
                    if (active === this) active = null
                }
                val text = message ?: str(R.string.common_stopped_2)
                Log.i(TAG, text)
                publish(false, text)
                recordEvent(text)
                val prefs = PreferenceManager.getInstance(context)
                prefs.wifiFastConnectLastStatus = text
                prefs.wifiFastConnectLastAt = System.currentTimeMillis()
            }
        }

        private fun recordEvent(text: String) {
            // Automatic runs that had nothing to do or were cut short aren't worth an entry; a run
            // started by hand is always recorded.
            if (isUneventful && trigger != Trigger.MANUAL) return
            val isConnected = isWifiConnected(context)
            EventLog.add(
                EventCategory.WIFI,
                if (isConnected) EventLevel.SUCCESS else EventLevel.WARNING,
                if (isConnected) str(R.string.wifi_fast_connect_wi_fi_bluetooth_connected) else str(R.string.wifi_fast_connect_wi_fi_bluetooth_not_connected),
                str(R.string.common_trigger, text, trigger.label)
            )
        }

        private suspend fun run(): String {
            if (isWifiConnected(context)) {
                isUneventful = true
                return str(R.string.wifi_fast_connect_already_connected_wi_fi)
            }

            // Returns at once when no mode is selected; after a cold start su/Shizuku/adbd may still be coming up.
            val hasAccess = SUExecutor.awaitAccess(ACCESS_WAIT_MS)
            ensureCarOn()
            if (isWifiConnected(context)) return connectedMessage()

            ensureWifiEnabled(hasAccess)?.let { return it }
            if (isWifiConnected(context)) return connectedMessage()

            if (!hasAccess) return runWithoutAccess()

            // Auto-join only ever connects to saved networks; say so instead of scanning in vain.
            var targets = ssids
            val saved = WifiShellOutput.parseSavedNetworks(shellOutput("cmd wifi list-networks").orEmpty())
            if (saved != null) {
                targets = ssids.mapNotNull { WifiShellOutput.findSavedNetwork(saved, it)?.ssid }.distinct()
                if (targets.isEmpty()) {
                    return str(R.string.wifi_fast_connect_not_saved_androids_wi_fi, quoted(ssids))
                }
            } else {
                Log.w(TAG, "Could not read the saved networks; continuing without that check.")
            }
            return searchLoop(targets)
        }

        private suspend fun searchLoop(targets: List<String>): String {
            var searchStart = now()
            var nextSlot = 0
            var lastScanAt = 0L
            var resultsPending = false
            var firstSeenAt = -1L
            var sightings = 0
            var seenTarget: String? = null

            while (true) {
                ensureCarOn()
                if (isWifiConnected(context)) return connectedMessage()
                if (wifiState() != WifiManager.WIFI_STATE_ENABLED) {
                    isUneventful = true
                    return str(R.string.wifi_fast_connect_stopped_wi_fi_was_switched)
                }

                if (consumeRestart()) {
                    Log.i(TAG, "New trigger: restarting the scan schedule.")
                    searchStart = now()
                    nextSlot = 0
                    firstSeenAt = -1L
                    sightings = 0
                }

                if (nextSlot < SCAN_SCHEDULE_MS.size && now() - searchStart >= SCAN_SCHEDULE_MS[nextSlot]) {
                    nextSlot++
                    // Scanning during association/handshake can make that attempt fail; skip this slot.
                    if (!isConnecting() && scans < MAX_SCANS_PER_SESSION) {
                        requestScan()
                        lastScanAt = now()
                        resultsPending = true
                        publish(true, str(R.string.wifi_fast_connect_searching_scan, quoted(targets), scans))
                    }
                }

                if (resultsPending && now() - lastScanAt >= SCAN_SETTLE_MS) {
                    resultsPending = false
                    val output = shellOutput("cmd wifi list-scan-results").orEmpty()
                    val matches = targets.map { it to WifiShellOutput.isSsidInScanResults(output, it, SCAN_RESULT_MAX_AGE_S) }
                    val visible = matches.firstOrNull { it.second == true }?.first
                    when {
                        visible != null -> {
                            seenTarget = visible
                            sightings++
                            if (firstSeenAt < 0) firstSeenAt = now()
                        }
                        // Gone again (hotspot restarting): start counting anew.
                        matches.all { it.second == false } -> {
                            firstSeenAt = -1L
                            sightings = 0
                        }
                    }
                }

                val stuck = firstSeenAt >= 0 &&
                    sightings >= MIN_SIGHTINGS_BEFORE_RESET &&
                    now() - firstSeenAt >= VISIBLE_NOT_JOINING_MS &&
                    !isConnecting()
                val stuckTarget = seenTarget
                if (stuck && stuckTarget != null && !resetDone && isResetAllowed()) {
                    resetWifi(stuckTarget, now() - firstSeenAt)
                    if (isWifiConnected(context)) return connectedMessage()
                    if (wifiState() != WifiManager.WIFI_STATE_ENABLED) return str(R.string.wifi_fast_connect_wi_fi_did_not_come)
                    // Android scans by itself right after Wi-Fi comes up; continue with the next slot.
                    searchStart = now()
                    nextSlot = 1
                    firstSeenAt = -1L
                    sightings = 0
                    continue
                }

                if (now() - searchStart >= SEARCH_WINDOW_MS || now() - startedAt >= MAX_SESSION_MS) {
                    if (tryClose()) break
                    continue // A trigger arrived just now: the restart is handled at the top.
                }
                delay(POLL_MS)
            }

            val seen = seenTarget
            return if (seen != null) {
                val resetInfo = when {
                    resetDone -> str(R.string.wifi_fast_connect_even_after_wi_fi_reset)
                    resetSkippedByCooldown -> str(R.string.wifi_fast_connect_wi_fi_reset_skipped_last)
                    else -> ""
                }
                str(R.string.wifi_fast_connect_was_visible_but_android_did, seen, resetInfo)
            } else {
                str(R.string.wifi_fast_connect_was_not_found_scans_hotspot, quoted(targets), scans, (now() - startedAt) / 1000)
            }
        }

        private suspend fun runWithoutAccess(): String {
            scans++
            val accepted = appScan()
            publish(true, str(R.string.wifi_fast_connect_waiting_android_join, quoted(ssids)))
            val deadline = now() + NO_ACCESS_WAIT_MS
            while (now() < deadline) {
                ensureCarOn()
                if (isWifiConnected(context)) return connectedMessage()
                delay(POLL_MS)
            }
            return str(R.string.wifi_fast_connect_not_connected_yet_without_shell, if (accepted) "accepted" else "rejected")
        }

        /** Returns null once Wi-Fi is on, otherwise why it isn't. */
        private suspend fun ensureWifiEnabled(hasAccess: Boolean): String? {
            val start = now()
            val grace = if (trigger == Trigger.WAKE || isAirplaneModeOn()) FIRMWARE_GRACE_MS else 0L
            while (true) {
                val state = wifiState()
                if (state == WifiManager.WIFI_STATE_ENABLED) return null
                ensureCarOn()
                val waited = now() - start
                val keepWaiting = waited < grace ||
                    (state == WifiManager.WIFI_STATE_ENABLING && waited < WIFI_ENABLE_TIMEOUT_MS)
                if (!keepWaiting) break
                delay(250)
            }
            if (!mayEnableWifi()) {
                return str(R.string.wifi_fast_connect_wi_fi_off_after_wake)
            }
            if (isAirplaneModeOn()) {
                return str(R.string.wifi_fast_connect_wi_fi_off_airplane_mode)
            }
            if (!hasAccess) {
                return str(R.string.wifi_fast_connect_wi_fi_off_fyt_plus)
            }
            Log.i(TAG, "Wi-Fi is off: switching it on.")
            publish(true, str(R.string.wifi_fast_connect_switching_wi_fi))
            enabledByUs = true
            setWifiEnabled(true)
            if (awaitWifiState(WifiManager.WIFI_STATE_ENABLED, WIFI_ENABLE_TIMEOUT_MS)) return null
            return str(R.string.wifi_fast_connect_wi_fi_did_not_switch, WIFI_ENABLE_TIMEOUT_MS / 1000)
        }

        /** Wi-Fi off/on: clears Android's temporary BSSID and network blocks (same effect as a manual reconnect). */
        private suspend fun resetWifi(target: String, visibleForMs: Long) {
            resetDone = true
            lastWifiResetAt = now()
            Log.i(TAG, "\"$target\" visible for ${visibleForMs / 1000} s but not joined: resetting Wi-Fi to clear temporary blocks.")
            publish(true, str(R.string.wifi_fast_connect_visible_but_not_joined_resetting, target))
            setWifiEnabled(false)
            awaitWifiState(WifiManager.WIFI_STATE_DISABLED, WIFI_DISABLE_TIMEOUT_MS)
            ensureCarOn() // Car switched off meanwhile: leave Wi-Fi off.
            setWifiEnabled(true)
            awaitWifiState(WifiManager.WIFI_STATE_ENABLED, WIFI_ENABLE_TIMEOUT_MS)
        }

        private fun isResetAllowed(): Boolean {
            val last = lastWifiResetAt
            val allowed = last == 0L || now() - last >= WIFI_RESET_COOLDOWN_MS
            if (!allowed) resetSkippedByCooldown = true
            return allowed
        }

        /** Never leave Wi-Fi on during sleep because of FYT++. */
        private fun restoreWifiIfCarOff() {
            if (!enabledByUs || DeviceState.isCarOn(context)) return
            val state = wifiState()
            if (state == WifiManager.WIFI_STATE_ENABLED || state == WifiManager.WIFI_STATE_ENABLING) {
                Log.i(TAG, "Car switched off: switching Wi-Fi back off (FYT++ had switched it on).")
                setWifiEnabled(false)
            }
        }

        private fun requestScan() {
            scans++
            val result = SUExecutor.execute("cmd wifi start-scan")
            if (result.isSuccess && !WifiShellOutput.looksLikeError(result.stdout + "\n" + result.stderr)) return
            Log.w(TAG, "Privileged scan failed (${result.exitCode}: ${result.stderr.ifBlank { result.stdout }.take(200)}); using a throttled app scan.")
            appScan()
        }

        /** Throttled by Android (background apps: one per 30 minutes); only a fallback. */
        @Suppress("DEPRECATION")
        private fun appScan(): Boolean = try {
            wifiManager?.startScan() == true
        } catch (_: Exception) {
            false
        }

        private fun setWifiEnabled(enabled: Boolean) {
            val viaCmd = SUExecutor.execute("cmd wifi set-wifi-enabled ${if (enabled) "enabled" else "disabled"}")
            if (viaCmd.isSuccess && !WifiShellOutput.looksLikeError(viaCmd.stdout + "\n" + viaCmd.stderr)) return
            SUExecutor.execute("svc wifi ${if (enabled) "enable" else "disable"}")
        }

        private suspend fun awaitWifiState(wanted: Int, timeoutMs: Long): Boolean {
            val deadline = now() + timeoutMs
            while (now() < deadline) {
                if (wifiState() == wanted) return true
                ensureCarOn()
                delay(250)
            }
            return wifiState() == wanted
        }

        private fun shellOutput(cmd: String): String? {
            val result = SUExecutor.execute(cmd)
            if (!result.isSuccess) {
                Log.w(TAG, "'$cmd' failed (${result.exitCode}): ${result.stderr.take(200)}")
                return null
            }
            return if (result.stderr.isBlank()) result.stdout else result.stdout + "\n" + result.stderr
        }

        private fun wifiState(): Int = try {
            wifiManager?.wifiState ?: WifiManager.WIFI_STATE_UNKNOWN
        } catch (_: Exception) {
            WifiManager.WIFI_STATE_UNKNOWN
        }

        @Suppress("DEPRECATION")
        private fun isConnecting(): Boolean {
            val state = try {
                wifiManager?.connectionInfo?.supplicantState
            } catch (_: Exception) {
                null
            } ?: return false
            return state in CONNECTING_STATES
        }

        private fun isAirplaneModeOn(): Boolean = try {
            Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        } catch (_: Exception) {
            false
        }

        private fun ensureCarOn() {
            if (!DeviceState.isCarOn(context)) throw CarOffException()
        }

        private fun mayEnableWifi(): Boolean =
            trigger.mayEnableWifi || synchronized(lock) { enableWifiRequested }

        private fun consumeRestart(): Boolean = synchronized(lock) {
            if (restartRequested) {
                restartRequested = false
                true
            } else {
                false
            }
        }

        /** Ends the session unless a new trigger just asked for a restart. */
        private fun tryClose(): Boolean = synchronized(lock) {
            if (restartRequested) {
                false
            } else {
                closing = true
                true
            }
        }

        private fun connectedMessage(): String {
            val seconds = String.format(Locale.US, "%.1f", (now() - startedAt) / 1000.0)
            val details = buildList {
                if (scans > 0) add(plural(R.plurals.wifi_fast_connect_scans, scans, scans))
                if (enabledByUs) add(str(R.string.wifi_fast_connect_wi_fi_switched))
                if (resetDone) add(str(R.string.wifi_fast_connect_after_wi_fi_reset))
            }
            val suffix = if (details.isEmpty()) "." else " (${details.joinToString()})."
            return str(R.string.wifi_fast_connect_connected_wi_fi_after, seconds, trigger.label, suffix)
        }
    }
}
