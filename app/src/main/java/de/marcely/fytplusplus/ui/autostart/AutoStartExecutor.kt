package de.marcely.fytplusplus.ui.autostart

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Display
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.events.EventApp
import de.marcely.fytplusplus.events.EventCategory
import de.marcely.fytplusplus.events.EventLevel
import de.marcely.fytplusplus.events.EventLog
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.DeviceState
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.plural
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

data class ForegroundApp(
    val packageName: String,
    val className: String? = null
)

object AutoStartExecutor {
    private const val TAG = "AutoStartExecutor"

    private const val WIFI_POLL_MS = 2_000L

    /**
     * @param waitForWifiMs if > 0 and Wi-Fi is not ready yet, Wi-Fi dependent items wait up to this
     *   long for it (used after ACC ON / boot, when Wi-Fi is still reconnecting). The wait stops early
     *   when the display goes off again (car switched off) to save power.
     */
    suspend fun executeAll(
        context: Context,
        items: List<AutoStartItem>,
        source: AutoStartSource,
        waitForWifiMs: Long = 0L
    ) {
        if (items.isEmpty()) return

        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        @Suppress("DEPRECATION")
        val wakeLock = powerManager?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FytPlusPlus:AutoStartWakeLock")
        try {
            // Always bounded: the lock times out on its own even if this coroutine were stuck.
            // Two batches, each may wait for its apps to appear and then watch focus for a while.
            wakeLock?.acquire(30_000L + 2 * (APPEAR_TIMEOUT_MS + WATCH_AFTER_RESTORE_MS) + waitForWifiMs.coerceAtLeast(0L))
        } catch (_: Exception) {}

        try {
            val immediate = items.filter { !it.requireWifi }
            val wifiRequired = items.filter { it.requireWifi }

            val immediateToStart = withContext(Dispatchers.IO) {
                planLaunches(context, immediate, source)
            }

            // Each batch restores the app that was in front right before it, as soon as it is done.
            // Previously focus came back only after the Wi-Fi batch, i.e. up to a minute later.
            launchBatchInBackground(context, immediateToStart, label = "immediate", source = source)

            var wifiRequiredToStart = withContext(Dispatchers.IO) {
                planLaunches(context, wifiRequired, source)
            }

            if (wifiRequiredToStart.isNotEmpty()) {
                var wifiReady = isWifiReady(context)
                // After a wait (up to waitForWifiMs) an app may have been started meanwhile: check again.
                val waitedForWifi = !wifiReady && waitForWifiMs > 0
                if (waitedForWifi) {
                    Log.i(TAG, "Wi-Fi not ready yet; waiting up to ${waitForWifiMs}ms for it to reconnect.")
                    val deadline = System.nanoTime() + waitForWifiMs * 1_000_000L
                    while (!wifiReady && System.nanoTime() < deadline) {
                        if (!DeviceState.isCarOn(context)) {
                            Log.i(TAG, "Car switched off (display off or ACC OFF) while waiting for Wi-Fi; giving up to save power.")
                            break
                        }
                        delay(WIFI_POLL_MS)
                        wifiReady = isWifiReady(context)
                    }
                }
                if (wifiReady) {
                    Log.i(TAG, "Wi-Fi connected and internet reachable. Launching Wi-Fi dependent items.")
                    if (waitedForWifi) {
                        wifiRequiredToStart = withContext(Dispatchers.IO) { planLaunches(context, wifiRequired, source) }
                    }
                    launchBatchInBackground(context, wifiRequiredToStart, label = "Wi-Fi", source = source)
                } else {
                    Log.i(TAG, "Wi-Fi not connected or internet unreachable. Skipping Wi-Fi dependent items for current check cycle.")
                    // Only after a real wait (ACC ON / boot): the periodic check would repeat it endlessly.
                    if (waitedForWifi && DeviceState.isCarOn(context)) {
                        EventLog.add(
                            EventCategory.AUTO_START,
                            EventLevel.WARNING,
                            plural(R.plurals.auto_start_waiting_wi_fi_items_not, wifiRequiredToStart.size, wifiRequiredToStart.size),
                            str(R.string.auto_start_no_wi_fi_internet_within, waitForWifiMs / 1000, source.label),
                            wifiRequiredToStart.map { it.item.toEventApp(null) }
                        )
                    }
                }
            }
        } finally {
            try {
                if (wakeLock?.isHeld == true) {
                    wakeLock.release()
                }
            } catch (_: Exception) {}
        }
    }

    /**
     * How long a launched app stays in front before the previous app returns. Short on purpose:
     * focus is only checked once the app's window is in front, and by then its process and
     * activity have already been created, so it keeps initializing in the background.
     */
    private const val RESTORE_DELAY_MS = 200L

    /**
     * `am start` flags for auto-start launches: no transition animation (less visible flicker) and
     * no "user leaving" callback for the app in front, so it is not paused into PiP etc.
     */
    private const val QUIET_START_FLAGS = "--activity-no-animation --activity-no-user-action"

    /** FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_RESET_TASK_IF_NEEDED, what a launcher icon tap uses. */
    private const val LAUNCHER_TAP_FLAGS = "0x10200000"

    /**
     * Launches [items] and puts the app that was in front before them back on top. Android has no
     * public way to start another app's activity behind the current one, so "background" means:
     * start it (so it initializes exactly as if opened by hand), then return focus right away.
     */
    private suspend fun launchBatchInBackground(
        context: Context,
        items: List<PlannedLaunch>,
        label: String,
        source: AutoStartSource
    ) {
        if (items.isEmpty()) return

        // Looked up only when something will be launched: the lookup is a dumpsys through the shell.
        val previousApp = withContext(Dispatchers.IO) { getForegroundApp(context) }

        // Experimental: start apps on an invisible display first (only if something opens a screen).
        val hiddenDisplay = if (
            PreferenceManager.getInstance(context).isAutoStartHiddenDisplayEnabled &&
            items.any { it.item.type != AutoStartType.SERVICE }
        ) {
            withContext(Dispatchers.IO) { HiddenLaunchDisplay.create(context) }
        } else null

        try {
            val launchedPackages = mutableSetOf<String>()
            val started = mutableListOf<PlannedLaunch>()
            val failed = mutableListOf<PlannedLaunch>()
            for (planned in items) {
                val item = planned.item
                try {
                    val outcome = startItem(context, item, hiddenDisplay?.displayId)
                    if (outcome.opensScreen) launchedPackages += item.packageName
                    if (outcome.isStarted) started += planned else failed += planned
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Error launching $label auto-start item ${item.appName}", e)
                    failed += planned
                }
                delay(300)
            }
            recordEvents(started, failed, source)
            rememberStarted(context, started)
            // Never "restore away from" the app we are restoring to.
            previousApp?.let { launchedPackages -= it.packageName }
            if (launchedPackages.isEmpty()) return

            withContext(Dispatchers.IO) {
                restoreFocusWhenLaunched(context, previousApp, launchedPackages, label, hiddenDisplay)
            }
            // Slow apps may not have had a process yet. The others keep their record: a different
            // process by now would mean they were killed again.
            rememberStarted(context, started, onlyMissing = true)
        } finally {
            hiddenDisplay?.release()
        }
    }

    /**
     * Experimental hidden-display mode: how long launched apps stay on the invisible display
     * before it is released and Android moves them to the main display. Long enough for slow apps
     * to get through their splash screen and start-up.
     */
    const val HIDDEN_HOLD_MS = 10_000L

    /** How long to wait for a slow app to come to the front before giving up on it. */
    private const val APPEAR_TIMEOUT_MS = 30_000L

    /** How long after a restore a launched app is pushed back again if it jumps to the front once more. */
    private const val WATCH_AFTER_RESTORE_MS = 15_000L

    private const val FOCUS_POLL_MS = 400L

    /**
     * Returns focus to [previousApp] (home screen if unknown) as soon as one of [launchedPackages]
     * is really in front, instead of after a fixed delay: slow apps appeared only after the old
     * one-shot check and then stayed in front. After restoring, keeps watching for a while because
     * slow apps often bring themselves to the front again (splash screen -> main activity).
     *
     * Stops as soon as something else is in front (the user switched apps on purpose).
     *
     * With [hiddenDisplay], the apps start out on that invisible display: this waits
     * [HIDDEN_HOLD_MS] (still restoring focus if an app ended up on the main display anyway),
     * then releases the display, which moves the apps to the main display, possibly on top, and
     * restores focus straight away.
     */
    private suspend fun restoreFocusWhenLaunched(
        context: Context,
        previousApp: ForegroundApp?,
        launchedPackages: Set<String>,
        label: String,
        hiddenDisplay: HiddenLaunchDisplay? = null
    ) {
        val target = previousApp?.packageName ?: "home screen"
        var restoredAt = 0L
        var lastFg: String? = null
        var hiddenReleased = hiddenDisplay == null
        var deadline = SystemClock.elapsedRealtime() + if (hiddenDisplay != null) HIDDEN_HOLD_MS else APPEAR_TIMEOUT_MS

        while (true) {
            val now = SystemClock.elapsedRealtime()
            val carOn = DeviceState.isCarOn(context)
            if (now >= deadline || !carOn) {
                if (!hiddenReleased && hiddenDisplay != null) {
                    logHiddenDisplayContent(hiddenDisplay.displayId, label)
                    hiddenDisplay.release()
                    hiddenReleased = true
                    if (!carOn) {
                        // Car switched off: one check so the app isn't on top at the next ACC ON.
                        delay(FOCUS_POLL_MS)
                        val fg = getForegroundApp(context)?.packageName
                        if (fg != null && fg in launchedPackages) bringToForeground(context, previousApp)
                        break
                    }
                    // Released apps may land on top of the main display: check again right away.
                    deadline = SystemClock.elapsedRealtime() + WATCH_AFTER_RESTORE_MS
                    continue
                }
                break
            }

            val fg = getForegroundApp(context)?.packageName
            lastFg = fg
            when {
                fg != null && fg in launchedPackages -> {
                    if (restoredAt == 0L && hiddenDisplay == null) {
                        // First appearance: give it a moment so it can initialize while resumed.
                        delay(RESTORE_DELAY_MS)
                        Log.i(TAG, "Auto-start ($label): $fg is in front; restoring $target.")
                    } else {
                        Log.i(TAG, "Auto-start ($label): $fg came to the front; restoring $target.")
                    }
                    bringToForeground(context, previousApp)
                    restoredAt = SystemClock.elapsedRealtime()
                    // While the hidden display is still held, keep holding it for the full time.
                    if (hiddenReleased) deadline = restoredAt + WATCH_AFTER_RESTORE_MS
                }
                fg != null && previousApp != null && fg != previousApp.packageName &&
                    !isHomeLauncher(context, fg) && restoredAt != 0L -> {
                    // After our restore, someone opened another app: leave the user alone.
                    Log.i(TAG, "Auto-start ($label): user switched to $fg; stop watching focus.")
                    return
                }
            }
            delay(FOCUS_POLL_MS)
        }

        if (restoredAt == 0L) {
            Log.i(TAG, "Auto-start ($label): launched apps never came to the front (last seen: $lastFg); nothing to restore.")
        }
    }

    /** Logs what the hidden display shows, to tell from logcat whether launching there worked. */
    private fun logHiddenDisplayContent(displayId: Int, label: String) {
        try {
            val result = SUExecutor.execute("dumpsys window displays$WINDOW_FOCUS_FILTER")
            val app = if (result.isSuccess) parseForegroundFromDumpsysWindow(result.stdout, displayId) else null
            Log.i(TAG, "Auto-start ($label): hidden display $displayId shows ${app?.packageName ?: "nothing"}; releasing it.")
        } catch (_: Exception) {}
    }

    /**
     * Keeps only the lines the window parser looks at, so the full dump never crosses the shell.
     * `mDisplayId=` marks which display the following focus lines belong to.
     */
    private const val WINDOW_FOCUS_FILTER = " | grep -E 'mDisplayId=|mFocusedApp|mCurrentFocus'"

    fun getForegroundApp(context: Context): ForegroundApp? {
        try {
            val shellResult = SUExecutor.execute("dumpsys window displays$WINDOW_FOCUS_FILTER")
            if (shellResult.isSuccess && shellResult.stdout.isNotEmpty()) {
                val app = parseForegroundFromDumpsysWindow(shellResult.stdout)
                if (app != null) return app
            }
        } catch (_: Exception) {}

        try {
            val shellResult = SUExecutor.execute("dumpsys window$WINDOW_FOCUS_FILTER")
            if (shellResult.isSuccess && shellResult.stdout.isNotEmpty()) {
                val app = parseForegroundFromDumpsysWindow(shellResult.stdout)
                if (app != null) return app
            }
        } catch (_: Exception) {}

        try {
            val actResult = SUExecutor.execute("dumpsys activity top")
            if (actResult.isSuccess && actResult.stdout.isNotEmpty()) {
                val app = parseForegroundFromDumpsysActivity(actResult.stdout)
                if (app != null) return app
            }
        } catch (_: Exception) {}

        try {
            val actResult = SUExecutor.execute("dumpsys activity activities")
            if (actResult.isSuccess && actResult.stdout.isNotEmpty()) {
                val app = parseForegroundFromDumpsysActivity(actResult.stdout)
                if (app != null) return app
            }
        } catch (_: Exception) {}

        try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            @Suppress("DEPRECATION")
            val tasks = am?.getRunningTasks(1)
            val top = tasks?.firstOrNull()?.topActivity
            if (top != null) {
                return ForegroundApp(top.packageName, top.className)
            }
        } catch (_: Exception) {}

        return null
    }

    /**
     * Finds the focused app of [displayId] (the main display by default). Focus lines that come
     * before any `mDisplayId=` header count for every display, as in dumps without display sections.
     * Needed once a second display exists (hidden-display auto-start): each display has its own
     * `mFocusedApp`.
     */
    internal fun parseForegroundFromDumpsysWindow(stdout: String, displayId: Int = Display.DEFAULT_DISPLAY): ForegroundApp? {
        val displayHeader = Regex("""\bmDisplayId=(\d+)""")
        var currentDisplay: Int? = null
        val lines = mutableListOf<String>()
        for (line in stdout.lineSequence()) {
            if (!line.contains("mFocusedApp") && !line.contains("mCurrentFocus")) {
                displayHeader.find(line)?.let { currentDisplay = it.groupValues[1].toIntOrNull() }
                continue
            }
            if (currentDisplay == null || currentDisplay == displayId) lines += line
        }
        val candidateLine = lines.firstOrNull { it.contains("mFocusedApp") }
            ?: lines.firstOrNull { it.contains("mCurrentFocus") }

        if (candidateLine != null) {
            val match = Regex("""([a-zA-Z0-9_.]+)/(\.?[a-zA-Z0-9_.]+)""").find(candidateLine)
            if (match != null) {
                val pkg = match.groupValues[1]
                var cls = match.groupValues[2]
                if (cls.startsWith(".")) {
                    cls = pkg + cls
                }
                if (pkg != "com.android.systemui") {
                    return ForegroundApp(pkg, cls)
                }
            }
        }
        return null
    }

    private fun parseForegroundFromDumpsysActivity(stdout: String): ForegroundApp? {
        val lines = stdout.lineSequence()
        val candidateLine = lines.firstOrNull { it.contains("mResumedActivity") || it.contains("topActivity") }

        if (candidateLine != null) {
            val match = Regex("""([a-zA-Z0-9_.]+)/(\.?[a-zA-Z0-9_.]+)""").find(candidateLine)
            if (match != null) {
                val pkg = match.groupValues[1]
                var cls = match.groupValues[2]
                if (cls.startsWith(".")) {
                    cls = pkg + cls
                }
                return ForegroundApp(pkg, cls)
            }
        }
        return null
    }

    private fun isHomeLauncher(context: Context, packageName: String): Boolean {
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
        }
        val resolveInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.resolveActivity(intent, 0)
        }
        val defaultHomePkg = resolveInfo?.activityInfo?.packageName
        if (defaultHomePkg == packageName) return true

        val homeActivities = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.queryIntentActivities(intent, 0)
        }
        return homeActivities.any { it.activityInfo?.packageName == packageName }
    }

    /**
     * Brings [targetApp] (or the home screen if null) back to the front.
     *
     * Everything goes through the shell first: FYT++ runs this from a broadcast, and Android 10+
     * silently drops `context.startActivity` from the background (no exception), which is why focus
     * was never restored before. `context.startActivity` stays only as the last fallback, for runs
     * started from the FYT++ UI.
     */
    fun bringToForeground(context: Context, targetApp: ForegroundApp?) {
        try {
            if (targetApp == null || isHomeLauncher(context, targetApp.packageName)) {
                Log.i(TAG, "Restoring focus to the home screen (${targetApp?.packageName ?: "default"})")
                goHome(context, targetApp?.packageName)
                return
            }

            val pkg = targetApp.packageName
            Log.i(TAG, "Restoring focus to previous app: $pkg")

            // Same intent as a launcher icon tap: brings the existing task to the front unchanged
            // instead of stacking a new activity instance on top of it.
            val launcherComponent = context.packageManager.getLaunchIntentForPackage(pkg)?.component
            if (launcherComponent != null &&
                runAm("am start $QUIET_START_FLAGS -a android.intent.action.MAIN -c android.intent.category.LAUNCHER " +
                    "-f $LAUNCHER_TAP_FLAGS -n $pkg/${launcherComponent.className}")
            ) return

            // No launcher entry (or it failed): the exact activity that was in front, if exported.
            if (targetApp.className != null &&
                runAm("am start $QUIET_START_FLAGS -n $pkg/${targetApp.className}")
            ) return

            val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)
            if (launchIntent != null) {
                context.startActivity(launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } else {
                goHome(context, null)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to restore focus to ${targetApp?.packageName}", e)
        }
    }

    private fun goHome(context: Context, preferredPackage: String?) {
        val homeComponent = resolveHomeActivity(context, preferredPackage)
        val cmd = buildString {
            append("am start $QUIET_START_FLAGS -a android.intent.action.MAIN -c android.intent.category.HOME -f 0x10000000")
            if (homeComponent != null) append(" -n ").append(homeComponent.flattenToShortString())
        }
        if (runAm(cmd)) return
        try {
            context.startActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch home intent fallback", e)
        }
    }

    /** The HOME activity of [preferredPackage] if it is a launcher, otherwise the default launcher. */
    private fun resolveHomeActivity(context: Context, preferredPackage: String?): ComponentName? {
        return try {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val pm = context.packageManager
            if (preferredPackage != null) {
                val homes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryIntentActivities(intent, 0)
                }
                homes.firstOrNull { it.activityInfo?.packageName == preferredPackage }?.activityInfo?.let {
                    return ComponentName(it.packageName, it.name)
                }
            }
            val default = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.resolveActivity(intent, 0)
            }?.activityInfo
            // "android" means no default is set (the chooser would open): let the system pick.
            default?.takeIf { it.packageName != "android" }?.let { ComponentName(it.packageName, it.name) }
        } catch (_: Exception) {
            null
        }
    }

    private fun isWifiConnected(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val network = cm.activeNetwork ?: return false
                val caps = cm.getNetworkCapabilities(network) ?: return false
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                        (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
            } else {
                @Suppress("DEPRECATION")
                val netInfo = cm.activeNetworkInfo
                @Suppress("DEPRECATION")
                netInfo != null && netInfo.type == ConnectivityManager.TYPE_WIFI && netInfo.isConnected
            }
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun isWifiReady(context: Context): Boolean = withContext(Dispatchers.IO) {
        // Android's own validation first; the raw DNS-port probe is only a fallback because
        // some hotspots/networks block port 53 to public resolvers.
        isWifiConnected(context) && (isActiveNetworkValidated(context) || checkInternetReachability())
    }

    /** True if Android has verified internet access on the active network (NET_CAPABILITY_VALIDATED). */
    private fun isActiveNetworkValidated(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
            val network = cm.activeNetwork ?: return false
            cm.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        } catch (_: Exception) {
            false
        }
    }

    private fun checkInternetReachability(): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress("1.1.1.1", 53), 1000)
                true
            }
        } catch (_: Exception) {
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress("8.8.8.8", 53), 1000)
                    true
                }
            } catch (_: Exception) {
                false
            }
        }
    }

    fun isAppRunning(context: Context, packageName: String): Boolean {
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val runningProcesses = am?.runningAppProcesses
            if (runningProcesses != null && runningProcesses.any { it.processName == packageName }) {
                return true
            }
            // pidof matches the exact process name. `pgrep -f` was removed: under Shizuku/ADB the
            // command runs via `sh -c "pgrep -f <pkg>"`, whose own command line contains the package
            // name, so it reported apps as running and they were never auto-started.
            val shellResult = SUExecutor.execute("pidof $packageName")
            shellResult.isSuccess && shellResult.stdout.trim().isNotEmpty()
        } catch (_: Exception) {
            false
        }
    }

    /** An item that has to be started, and why. */
    internal class PlannedLaunch(val item: AutoStartItem, val reason: LaunchReason)

    /** How long to wait before judging apps again that are just starting up or handling a broadcast. */
    private const val UNDECIDED_RECHECK_MS = 6_000L

    private suspend fun planLaunches(
        context: Context,
        items: List<AutoStartItem>,
        source: AutoStartSource
    ): List<PlannedLaunch> {
        val undecided = mutableSetOf<String>()
        val planned = items.mapNotNull { item ->
            launchReason(context, item) { undecided += item.id }?.let { PlannedLaunch(item, it) }
        }
        // Right after ACC ON / boot most apps are busy with that broadcast. The periodic check comes
        // around again by itself.
        if (undecided.isEmpty() || source == AutoStartSource.PERIODIC) return planned
        delay(UNDECIDED_RECHECK_MS)
        return planned + items.filter { it.id in undecided }.mapNotNull { item ->
            launchReason(context, item)?.let { PlannedLaunch(item, it) }
        }
    }

    /** Null = nothing to do: the app is running and healthy (see [AppHealth]). */
    internal fun launchReason(
        context: Context,
        item: AutoStartItem,
        onUndecided: () -> Unit = {}
    ): LaunchReason? {
        if (item.type != AutoStartType.APP) return LaunchReason.CONFIGURED
        val pkg = item.packageName
        val command = AppHealth.snapshotCommand(pkg) ?: return null
        val result = SUExecutor.execute(command)
        if (!result.isSuccess) {
            // With access this is a hiccup (timeout): starting apps on a guess would steal focus.
            if (SUExecutor.isAccessActive.value) return null
            return if (isAppRunning(context, pkg)) null else LaunchReason.NOT_RUNNING
        }
        val prefs = PreferenceManager.getInstance(context)
        val boot = bootCount(context)
        val verdict = synchronized(healthLock) {
            val records = AppHealth.parseRecords(prefs.autoStartHealthJson)
            val verdict = AppHealth.evaluate(AppHealth.parseSnapshot(result.stdout), records[pkg], boot) {
                getForegroundApp(context)?.packageName == pkg
            }
            saveRecord(prefs, records, pkg, verdict.record)
            verdict
        }
        if (verdict.isUndecided) onUndecided()
        if (verdict.launch == null) {
            Log.i(TAG, "App ${item.appName} ($pkg) is running. Skipping launch to preserve active UI focus.")
        } else {
            Log.i(TAG, "App ${item.appName} ($pkg) needs a launch: ${verdict.launch}.")
        }
        return verdict.launch
    }

    private val healthLock = Any()

    private fun saveRecord(
        prefs: PreferenceManager,
        records: Map<String, AppHealth.Record>,
        packageName: String,
        record: AppHealth.Record?
    ) {
        if (records[packageName] == record) return
        val updated = if (record == null) records - packageName else records + (packageName to record)
        prefs.autoStartHealthJson = AppHealth.serializeRecords(updated)
    }

    /** Remembers the processes of apps that were just started, to notice when they get replaced. */
    private suspend fun rememberStarted(
        context: Context,
        started: List<PlannedLaunch>,
        onlyMissing: Boolean = false
    ) = withContext(Dispatchers.IO) {
        val prefs = PreferenceManager.getInstance(context)
        val boot = bootCount(context)
        for (planned in started.filter { it.item.type == AutoStartType.APP }) {
            val pkg = planned.item.packageName
            val result = SUExecutor.execute(AppHealth.snapshotCommand(pkg) ?: continue)
            if (!result.isSuccess) continue
            synchronized(healthLock) {
                val records = AppHealth.parseRecords(prefs.autoStartHealthJson)
                if (onlyMissing && records[pkg]?.boot == boot) return@synchronized
                val record = AppHealth.recordAfterLaunch(
                    AppHealth.parseSnapshot(result.stdout), records[pkg], planned.reason, boot
                )
                saveRecord(prefs, records, pkg, record)
            }
        }
    }

    private fun bootCount(context: Context): Int =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

    private fun AutoStartItem.toEventApp(note: String?) = EventApp(packageName, appName, note)

    private fun recordEvents(started: List<PlannedLaunch>, failed: List<PlannedLaunch>, source: AutoStartSource) {
        // The periodic check restarts activities and services every time: not worth an entry each.
        fun relevant(list: List<PlannedLaunch>) =
            if (source == AutoStartSource.PERIODIC) list.filter { it.item.type == AutoStartType.APP } else list

        fun add(list: List<PlannedLaunch>, level: EventLevel, title: String) {
            if (list.isEmpty()) return
            EventLog.add(
                EventCategory.AUTO_START, level, title, str(R.string.auto_start_trigger, source.label),
                list.map { it.item.toEventApp(it.reason.note) }
            )
        }

        val (killed, normal) = relevant(started).partition { it.reason.wasKilled }
        add(normal, EventLevel.SUCCESS, plural(R.plurals.auto_start_started_items, normal.size, normal.size))
        add(killed, EventLevel.WARNING, if (killed.size == 1) str(R.string.auto_start_restarted_killed_app) else plural(R.plurals.auto_start_restarted_killed_apps, killed.size, killed.size))
        val relevantFailed = relevant(failed)
        add(relevantFailed, EventLevel.ERROR, plural(R.plurals.auto_start_could_not_start_items, relevantFailed.size, relevantFailed.size))
    }

    /** @param opensScreen it brought up an activity, so focus has to be restored afterwards. */
    private class StartOutcome(val isStarted: Boolean, val opensScreen: Boolean)

    /**
     * @param hiddenDisplayId if set, apps and activities are started on this display first
     *   ([HiddenLaunchDisplay]); if that fails they are launched normally.
     */
    private fun startItem(context: Context, item: AutoStartItem, hiddenDisplayId: Int?): StartOutcome {
        // `am start` on the hidden display, or false if there is none or it didn't work.
        fun startHidden(component: String): Boolean {
            if (hiddenDisplayId == null) return false
            val ok = runAm("am start $QUIET_START_FLAGS --display $hiddenDisplayId -n $component")
            if (ok) Log.i(TAG, "Started $component on hidden display $hiddenDisplayId")
            else Log.w(TAG, "Starting $component on hidden display $hiddenDisplayId failed; launching normally.")
            return ok
        }

        Log.i(TAG, "Launching auto-start item: ${item.appName} (${item.type}) component=${item.componentName}")

        val pkg = item.packageName
        return when (item.type) {
            AutoStartType.APP -> {
                val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)
                val comp = launchIntent?.component
                val started = comp != null && (
                    startHidden("$pkg/${comp.className}") ||
                        runAm("am start $QUIET_START_FLAGS -n $pkg/${comp.className}")
                    )
                val ok = if (started) {
                    true
                } else if (launchIntent != null) {
                    // Only works while FYT++ is in the foreground (background activity starts
                    // are blocked on Android 10+), e.g. for runs triggered from the UI.
                    startActivitySafely(context, launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), item)
                } else {
                    Log.w(TAG, "No launch activity for ${item.appName} ($pkg)")
                    false
                }
                StartOutcome(ok, ok)
            }
            AutoStartType.ACTIVITY -> {
                val cls = item.className ?: item.componentName
                val ok = if (startHidden("$pkg/$cls") || runAm("am start $QUIET_START_FLAGS -n $pkg/$cls")) {
                    true
                } else {
                    val intent = Intent().setComponent(ComponentName(pkg, cls))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivitySafely(context, intent, item)
                }
                StartOutcome(ok, ok)
            }
            AutoStartType.SERVICE -> {
                val cls = item.className ?: item.componentName
                var ok = runAm("am start-service -n $pkg/$cls") ||
                    runAm("am start-foreground-service -n $pkg/$cls")
                if (!ok) {
                    try {
                        ok = context.startService(Intent().setComponent(ComponentName(pkg, cls))) != null
                    } catch (e: Exception) {
                        // Background service starts throw IllegalStateException on Android 8+.
                        Log.w(TAG, "Failed to start service ${item.appName} ($pkg/$cls)", e)
                    }
                }
                StartOutcome(ok, opensScreen = false)
            }
        }
    }

    /**
     * Runs an `am` command and reports whether it really succeeded. `am` may exit 0 while only
     * printing an error (unknown component, service not found), so its output is checked as well.
     */
    private fun runAm(cmd: String): Boolean {
        val result = SUExecutor.execute(cmd)
        if (!result.isSuccess) return false
        val output = result.stdout + '\n' + result.stderr
        val failed = output.contains("Error:") || output.contains("Error type") || output.contains("Exception")
        if (failed) Log.w(TAG, "'$cmd' reported a failure: ${output.trim()}")
        return !failed
    }

    private fun startActivitySafely(context: Context, intent: Intent, item: AutoStartItem): Boolean {
        return try {
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to start activity for ${item.appName} (${item.packageName})", e)
            false
        }
    }

    suspend fun forceKillConfiguredApps(context: Context, items: List<AutoStartItem>): ForceKillExecutionResult {
        val uniqueApps = items.associateBy { it.packageName }.values
        val killed = mutableListOf<ForceKillAppResult>()
        val alreadyKilled = mutableListOf<ForceKillAppResult>()

        for (item in uniqueApps) {
            val pkg = item.packageName
            val appName = item.appName
            val isRunning = withContext(Dispatchers.IO) { isAppRunning(context, pkg) }
            if (isRunning) {
                val result = withContext(Dispatchers.IO) { SUExecutor.execute("am force-stop $pkg") }
                val stillRunning = withContext(Dispatchers.IO) { isAppRunning(context, pkg) }
                val success = result.isSuccess || !stillRunning
                killed.add(ForceKillAppResult(pkg, appName, success))
            } else {
                alreadyKilled.add(ForceKillAppResult(pkg, appName, false))
            }
        }
        if (killed.isNotEmpty()) {
            EventLog.add(
                EventCategory.AUTO_START,
                if (killed.all { it.wasKilled }) EventLevel.INFO else EventLevel.WARNING,
                str(R.string.auto_start_force_killed_configured_apps),
                str(R.string.auto_start_started_by_hand_auto_start),
                killed.map { EventApp(it.packageName, it.appName, if (it.wasKilled) null else str(R.string.auto_start_could_not_be_stopped)) }
            )
        }
        return ForceKillExecutionResult(killed, alreadyKilled)
    }
}

data class ForceKillAppResult(
    val packageName: String,
    val appName: String,
    val wasKilled: Boolean
)

data class ForceKillExecutionResult(
    val killedApps: List<ForceKillAppResult>,
    val alreadyKilledApps: List<ForceKillAppResult>
)

