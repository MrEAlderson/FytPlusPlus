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
import android.util.Log
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.DeviceState
import de.marcely.fytplusplus.util.PreferenceManager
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
    suspend fun executeAll(context: Context, items: List<AutoStartItem>, waitForWifiMs: Long = 0L) {
        if (items.isEmpty()) return

        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        @Suppress("DEPRECATION")
        val wakeLock = powerManager?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FytPlusPlus:AutoStartWakeLock")
        try {
            // Always bounded: the lock times out on its own even if this coroutine were stuck.
            wakeLock?.acquire(30_000L + waitForWifiMs.coerceAtLeast(0L))
        } catch (_: Exception) {}

        try {
            // The app in front before FYT++ launches anything, for the focus restore at the end.
            // Looked up only right before the first launch: most periodic runs launch nothing,
            // and the lookup is a dumpsys through the shell.
            var initialFgApp: ForegroundApp? = null
            var isFgAppCaptured = false
            suspend fun captureForegroundAppOnce() {
                if (isFgAppCaptured) return
                isFgAppCaptured = true
                initialFgApp = withContext(Dispatchers.IO) { getForegroundApp(context) }
            }

            val immediate = items.filter { !it.requireWifi }
            val wifiRequired = items.filter { it.requireWifi }

            var launchedAnyUi = false

            val immediateToStart = withContext(Dispatchers.IO) {
                immediate.filter { shouldLaunchItem(context, it) }
            }

            if (immediateToStart.isNotEmpty()) captureForegroundAppOnce()
            for (item in immediateToStart) {
                try {
                    val launched = launchItem(context, item, alreadyChecked = true)
                    if (launched) launchedAnyUi = true
                } catch (e: Exception) {
                    Log.e(TAG, "Error launching immediate auto-start item ${item.appName}", e)
                }
                delay(300)
            }

            val wifiRequiredToStart = withContext(Dispatchers.IO) {
                wifiRequired.filter { shouldLaunchItem(context, it) }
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
                    captureForegroundAppOnce()
                    for (item in wifiRequiredToStart) {
                        try {
                            val launched = launchItem(context, item, alreadyChecked = !waitedForWifi)
                            if (launched) launchedAnyUi = true
                        } catch (e: Exception) {
                            Log.e(TAG, "Error launching wifi auto-start item ${item.appName}", e)
                        }
                        delay(300)
                    }
                } else {
                    Log.i(TAG, "Wi-Fi not connected or internet unreachable. Skipping Wi-Fi dependent items for current check cycle.")
                }
            }

            val restoreTo = initialFgApp
            if (launchedAnyUi && restoreTo != null) {
                withContext(Dispatchers.IO) {
                    delay(1000)
                    val currentFg = getForegroundApp(context)
                    if (currentFg != null && currentFg.packageName != restoreTo.packageName) {
                        Log.i(TAG, "Auto-start batch completed. Restoring focus back to ${restoreTo.packageName}.")
                        bringToForeground(context, restoreTo)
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

    /** Keeps only the lines the window parser looks at, so the full dump never crosses the shell. */
    private const val WINDOW_FOCUS_FILTER = " | grep -E 'mFocusedApp|mCurrentFocus'"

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

    private fun parseForegroundFromDumpsysWindow(stdout: String): ForegroundApp? {
        val lines = stdout.lineSequence()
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

    fun bringToForeground(context: Context, targetApp: ForegroundApp?) {
        if (targetApp == null) {
            try {
                val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(homeIntent)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to launch home intent fallback", e)
            }
            return
        }

        try {
            if (isHomeLauncher(context, targetApp.packageName)) {
                Log.i(TAG, "Restoring focus to home launcher (${targetApp.packageName})")
                val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(homeIntent)
                return
            }

            Log.i(TAG, "Restoring focus to previous app: ${targetApp.packageName}")
            if (targetApp.className != null) {
                if (runAm("am start -n ${targetApp.packageName}/${targetApp.className}")) return
            }
            val launchIntent = context.packageManager.getLaunchIntentForPackage(targetApp.packageName)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launchIntent)
            } else {
                val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(homeIntent)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to restore focus to ${targetApp.packageName}", e)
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

    fun shouldLaunchItem(context: Context, item: AutoStartItem): Boolean {
        if (item.type == AutoStartType.APP) {
            val prefs = PreferenceManager.getInstance(context)
            if (prefs.isBroadcastBootOnAccEnabled && prefs.isBroadcastBootOnAccConfiguredAppsOnly) {
                Log.i(TAG, "App ${item.appName} (${item.packageName}) is configured for broadcast-only auto-start. Skipping direct intent launch.")
                return false
            }

            if (isAppRunning(context, item.packageName)) {
                Log.i(TAG, "App ${item.appName} (${item.packageName}) is already running in background. Skipping launch to preserve active UI focus.")
                return false
            }
        }
        return true
    }

    suspend fun launchItem(
        context: Context,
        item: AutoStartItem
    ): Boolean = launchItem(context, item, alreadyChecked = false)

    /**
     * @param alreadyChecked true when the caller has just run [shouldLaunchItem] for this item
     *   ([executeAll] filters first), so the `pidof` shell check is not run a second time.
     */
    private suspend fun launchItem(
        context: Context,
        item: AutoStartItem,
        alreadyChecked: Boolean
    ): Boolean {
        try {
            if (!alreadyChecked && !shouldLaunchItem(context, item)) {
                return false
            }

            Log.i(TAG, "Launching auto-start item: ${item.appName} (${item.type}) component=${item.componentName}")

            val pkg = item.packageName
            val launchedUi = when (item.type) {
                AutoStartType.APP -> {
                    val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)
                    val comp = launchIntent?.component
                    val started = comp != null && runAm("am start -n $pkg/${comp.className}")
                    if (started) {
                        true
                    } else if (launchIntent != null) {
                        // Only works while FYT++ is in the foreground (background activity starts
                        // are blocked on Android 10+), e.g. for runs triggered from the UI.
                        startActivitySafely(context, launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), item)
                    } else {
                        Log.w(TAG, "No launch activity for ${item.appName} ($pkg)")
                        false
                    }
                }
                AutoStartType.ACTIVITY -> {
                    val cls = item.className ?: item.componentName
                    if (runAm("am start -n $pkg/$cls")) {
                        true
                    } else {
                        val intent = Intent().setComponent(ComponentName(pkg, cls))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivitySafely(context, intent, item)
                    }
                }
                AutoStartType.SERVICE -> {
                    val cls = item.className ?: item.componentName
                    val started = runAm("am start-service -n $pkg/$cls") ||
                        runAm("am start-foreground-service -n $pkg/$cls")
                    if (!started) {
                        try {
                            context.startService(Intent().setComponent(ComponentName(pkg, cls)))
                        } catch (e: Exception) {
                            // Background service starts throw IllegalStateException on Android 8+.
                            Log.w(TAG, "Failed to start service ${item.appName} ($pkg/$cls)", e)
                        }
                    }
                    false
                }
            }

            return launchedUi
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch auto-start item ${item.appName}", e)
            return false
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

