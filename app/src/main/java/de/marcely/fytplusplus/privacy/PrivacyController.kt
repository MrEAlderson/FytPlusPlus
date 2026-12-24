package de.marcely.fytplusplus.privacy

import android.content.Context
import android.telephony.TelephonyManager
import android.util.Log
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.privacy.gnss.AssistanceBuilder
import de.marcely.fytplusplus.privacy.gnss.AssistanceData
import de.marcely.fytplusplus.privacy.gnss.AgnssServer
import de.marcely.fytplusplus.privacy.gnss.EphemerisStore
import de.marcely.fytplusplus.privacy.gnss.StationCatalog
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.AppScope
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Applies the Privacy choices and keeps them applied.
 *
 * Everything here is safe to repeat and to fail: when FYT++ isn't running, the redirect points at
 * a closed port, so the daemon's requests simply stay on the unit and the GPS works without
 * assistance, as it does today. Stock undoes every change.
 */
object PrivacyController {
    private const val TAG = "Privacy"

    /** Loopback ports tried for the provider, the last one used first. */
    private val PORTS = 38211..38220

    /** Data older than this is replaced on the next request. */
    private const val REFRESH_AFTER_MS = 45 * 60_000L
    private const val RETRY_AFTER_FAILURE_MS = 3 * 60_000L
    private const val RETRY_AFTER_SUCCESS_MS = 10 * 60_000L
    private const val WATCHDOG_INTERVAL_MS = 3 * 60_000L

    @Volatile private var appContext: Context? = null
    @Volatile private var store: EphemerisStore? = null

    val server = AgnssServer(provider = { now -> provide(now) }, onRequest = { _revision.update { it + 1 } })

    private val isRefreshing = AtomicBoolean(false)
    /** Fresh data was asked for while a refresh was running, which may be getting the wrong country's. */
    private val isRefreshPending = AtomicBoolean(false)
    @Volatile private var lastRefreshAttempt = 0L
    @Volatile private var lastRefreshFailed = false
    @Volatile var downloadProblem: String? = null
        private set
    @Volatile var lastSource: String? = null
        private set

    private var watchdog: Job? = null

    /** Bumped when something the status shows changes in the background. */
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    /** How many changes are being applied (or are about to be), and how many are done. */
    data class ApplyState(val running: Int = 0, val finished: Int = 0)

    private val _applyState = MutableStateFlow(ApplyState())

    /** While something is running, or if this changed during a read, a device status may be outdated. */
    val applyState: StateFlow<ApplyState> = _applyState.asStateFlow()

    /** Announces a change before it is applied. Each call needs one [endApply]. */
    fun beginApply() = _applyState.update { it.copy(running = it.running + 1) }

    fun endApply() = _applyState.update { ApplyState(it.running - 1, it.finished + 1) }

    private fun init(context: Context): EphemerisStore {
        val app = context.applicationContext
        appContext = app
        return store ?: synchronized(this) {
            store ?: EphemerisStore(File(app.filesDir, "agnss")).also { store = it }
        }
    }

    /** The country whose stations are used: the user's choice, or the one the unit is in. */
    fun country(context: Context): String =
        PrivacySettings(context).agnssCountry ?: autoCountry(context).iso3

    fun autoCountry(context: Context): StationCatalog.Country {
        val zone = TimeZone.getDefault().id
        val telephony = try {
            (context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager)?.networkCountryIso
        } catch (_: RuntimeException) {
            null
        }
        // The head unit's language is often not its country; the time zone usually is.
        val zoneRegion = try {
            android.icu.util.TimeZone.getRegion(zone)
        } catch (_: RuntimeException) {
            null
        }?.takeIf { it.length == 2 && it != "001" }
        val iso2 = telephony?.takeIf { it.length == 2 } ?: zoneRegion ?: Locale.getDefault().country
        return StationCatalog.defaultFor(iso2, zone)
    }

    /**
     * Applies every choice (blocking; needs root). Returns a problem to show, or null if all
     * went well.
     */
    fun apply(context: Context): String? {
        beginApply()
        try {
            return applyChoices(context)
        } finally {
            endApply()
        }
    }

    @Synchronized
    private fun applyChoices(context: Context): String? {
        val settings = PrivacySettings(context)
        init(context)
        val problems = ArrayList<String>()

        when (settings.agnssMode) {
            AgnssMode.STOCK -> {
                server.stop()
                root(PrivacyShell.redirectRemove())
                root(PrivacyShell.daemonStart())
            }
            AgnssMode.OFF -> {
                server.stop()
                root(PrivacyShell.redirectRemove())
                root(PrivacyShell.daemonStop())
            }
            AgnssMode.OWN -> {
                val port = server.start(listOf(settings.lastPort).filter { it in PORTS } + PORTS)
                if (port == 0) {
                    problems += str(R.string.privacy_no_free_local_port_provider)
                } else {
                    settings.lastPort = port
                    val result = root(PrivacyShell.redirectAdd(port))
                    if (!result.isSuccess) {
                        problems += str(R.string.privacy_redirect_could_not_be_set, result.stderr.trim().ifEmpty { str(R.string.privacy_exit, result.exitCode) })
                    }
                    root(PrivacyShell.daemonStart())
                    refreshAsync(force = false)
                }
            }
        }

        val current = DeviceStatus.parse(root(PrivacyShell.status()).stdout)
        when (settings.probeMode) {
            ProbeMode.GOOGLE -> if (!current.isGoogleProbe) {
                if (settings.probeOriginal == null) settings.probeOriginal = current.probeUrl
                val result = root(PrivacyShell.probeSet(PrivacyShell.GOOGLE_PROBE_URL))
                if (!result.isSuccess) {
                    problems += if (result.exitCode == 7) str(R.string.privacy_changing_connectivity_check_needs_magisk) else str(R.string.privacy_connectivity_check_could_not_be)
                }
            }
            ProbeMode.STOCK -> if (current.isGoogleProbe && settings.probeOriginal != null) {
                val original = settings.probeOriginal.orEmpty()
                root(PrivacyShell.probeSet(original.ifEmpty { null }))
                settings.probeOriginal = null
            }
        }

        when (settings.fileServerMode) {
            FileServerMode.STOCK -> root(PrivacyShell.fileServerUnblock())
            FileServerMode.BLOCK -> {
                val result = root(PrivacyShell.fileServerBlock())
                if (!result.isSuccess) {
                    problems += str(R.string.privacy_file_managers_server_could_not, result.stderr.trim().ifEmpty { str(R.string.privacy_exit, result.exitCode) })
                }
            }
        }

        if (needsWatchdog(settings)) startWatchdog() else stopWatchdog()

        if (settings.isAllStock) {
            root(PrivacyShell.bootScriptRemove())
        } else if (current.canUseBootScripts) {
            val script = PrivacyShell.bootScript(settings.agnssMode, settings.probeMode, settings.lastPort, settings.fileServerMode)
            root(PrivacyShell.bootScriptWrite(script))
        }

        _revision.update { it + 1 }
        return problems.takeIf { it.isNotEmpty() }?.joinToString(". ")
    }

    /** What the device reports (blocking; null without root access). */
    fun readDeviceStatus(): DeviceStatus? {
        if (!SUExecutor.isAccessActive.value) return null
        val result = root(PrivacyShell.status())
        if (result.stdout.isBlank()) return null
        return DeviceStatus.parse(result.stdout)
    }

    fun ownInfo(context: Context, nowMillis: Long): OwnProviderInfo {
        val store = init(context)
        val data = try {
            AssistanceBuilder.build(store.records(), nowMillis)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Can't read the cached data", e)
            null
        }
        return OwnProviderInfo(
            isServerRunning = server.isRunning,
            serverPort = server.port,
            availableSatellites = data?.satelliteCount ?: 0,
            satellitesBySystem = data?.satellites.orEmpty(),
            source = lastSource ?: store.newestSource(),
            dataStoredMillis = store.newestFileMillis(),
            downloadProblem = downloadProblem,
            isDownloading = isRefreshing.get(),
            lastRequest = server.lastRequest,
            lastServed = server.lastServed
        )
    }

    /** Gets fresh data now, e.g. after the country changed (asynchronous). */
    fun refreshAsync(force: Boolean) {
        val context = appContext ?: return
        val store = store ?: return
        val now = System.currentTimeMillis()
        if (!force) {
            val wait = if (lastRefreshFailed) RETRY_AFTER_FAILURE_MS else RETRY_AFTER_SUCCESS_MS
            if (now - lastRefreshAttempt < wait) return
        }
        if (!isRefreshing.compareAndSet(false, true)) {
            if (!force) return
            isRefreshPending.set(true)
            // The running one may have ended just before that, and would not see it any more.
            if (!isRefreshing.compareAndSet(false, true)) return
            isRefreshPending.set(false)
        }
        lastRefreshAttempt = now
        _revision.update { it + 1 }
        AppScope.scope.launch(Dispatchers.IO) {
            try {
                when (val result = store.refresh(country(context), System.currentTimeMillis())) {
                    is EphemerisStore.Result.Downloaded -> {
                        lastSource = result.source
                        downloadProblem = null
                        lastRefreshFailed = false
                        Log.i(TAG, "Downloaded ${result.bytes} bytes from ${result.source}")
                    }
                    is EphemerisStore.Result.UpToDate -> {
                        lastSource = result.source
                        downloadProblem = null
                        lastRefreshFailed = false
                    }
                    // A refresh for the new country follows.
                    EphemerisStore.Result.Outdated -> Unit
                    is EphemerisStore.Result.Failed -> {
                        downloadProblem = result.reason
                        lastRefreshFailed = true
                        Log.w(TAG, "Download failed: ${result.reason}")
                    }
                }
            } catch (e: Exception) {
                downloadProblem = e.message ?: e.javaClass.simpleName
                lastRefreshFailed = true
                Log.w(TAG, "Download failed", e)
            } finally {
                isRefreshing.set(false)
                _revision.update { it + 1 }
                if (isRefreshPending.getAndSet(false)) refreshAsync(force = true)
            }
        }
    }

    /** Throws the cached data away (the country changed) and downloads anew (asynchronous). */
    fun resetData() {
        AppScope.scope.launch(Dispatchers.IO) {
            store?.clear()
            lastSource = null
            downloadProblem = null
            refreshAsync(force = true)
        }
    }

    /** Called by the server for every request of the daemon: must answer within milliseconds. */
    private fun provide(nowMillis: Long): AssistanceData? {
        val store = store ?: return null
        val data = AssistanceBuilder.build(store.records(), nowMillis)
        val newest = store.newestFileMillis()
        if (data.isEmpty || newest == null || nowMillis - newest > REFRESH_AFTER_MS) refreshAsync(force = false)
        return data.takeUnless { it.isEmpty }
    }

    /** Re-applies when something removed a firewall rule or the provider stopped. */
    private fun startWatchdog() {
        if (watchdog?.isActive == true) return
        watchdog = AppScope.scope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(WATCHDOG_INTERVAL_MS)
                val context = appContext ?: continue
                val settings = PrivacySettings(context)
                if (!needsWatchdog(settings)) break
                if (!SUExecutor.isAccessActive.value) continue
                val device = readDeviceStatus() ?: continue
                val providerBroken = settings.agnssMode == AgnssMode.OWN &&
                    (!server.isRunning || !device.isRedirectActive || device.redirectPort != server.port)
                val blockMissing = settings.fileServerMode == FileServerMode.BLOCK && !device.isFileServerBlocked
                if (providerBroken || blockMissing) {
                    Log.i(TAG, "Watchdog: re-applying (provider broken $providerBroken, file server block missing $blockMissing)")
                    apply(context)
                }
            }
        }
    }

    /**
     * Runs a script as root in a subshell of its own: the root shell is shared with the rest of the
     * app, so a script's `exit` or variables must not reach it.
     */
    private fun root(script: String) = SUExecutor.execute("(\n$script\n)", asRootUser = true)

    /** Choices that a firewall flush or a dead server can undo, so they are checked now and then. */
    private fun needsWatchdog(settings: PrivacySettings) =
        settings.agnssMode == AgnssMode.OWN || settings.fileServerMode == FileServerMode.BLOCK

    private fun stopWatchdog() {
        watchdog?.cancel()
        watchdog = null
    }
}
