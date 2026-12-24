package de.marcely.fytplusplus

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.StrictMode
import com.topjohnwu.superuser.Shell
import de.marcely.fytplusplus.assistant.AssistantButton
import de.marcely.fytplusplus.battery.BatteryMonitor
import de.marcely.fytplusplus.canbus.tunnel.CanboxEngine
import de.marcely.fytplusplus.deepsleep.SleepMonitor
import de.marcely.fytplusplus.events.EventLog
import de.marcely.fytplusplus.privacy.PrivacyController
import de.marcely.fytplusplus.privacy.PrivacySettings
import de.marcely.fytplusplus.shell.RootImpl
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.soundchip.SoundChipMonitor
import de.marcely.fytplusplus.speedfusion.SpeedFusionEngine
import de.marcely.fytplusplus.ui.audio.AudioDsp
import de.marcely.fytplusplus.ui.audio.SpeedVolume
import de.marcely.fytplusplus.ui.autostart.AutoStartReceiver
import de.marcely.fytplusplus.ui.launcher.DuduCoexist
import de.marcely.fytplusplus.ui.features.androidauto.AndroidAutoReject
import de.marcely.fytplusplus.ui.features.wifi.WifiBluetoothReceiver
import de.marcely.fytplusplus.util.AccListenerService
import de.marcely.fytplusplus.util.AppScope
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.SleepCleanupExemption
import de.marcely.fytplusplus.util.SleepProtection
import de.marcely.fytplusplus.util.Strings
import kotlinx.coroutines.launch

class FytApplication : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // Before any component of the app, content providers included.
        Strings.init(this)
    }

    override fun onCreate() {
        super.onCreate()

        // Debug builds: log main-thread disk/network access and leaked closeables (log only, no crash).
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().detectNetwork().penaltyLog().build())
            StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().detectLeakedClosableObjects().detectLeakedRegistrationObjects().penaltyLog().build())
        }

        // Must run before the first Shell is created. Bounds how long a root request may wait for
        // su (e.g. an unanswered prompt at boot) so callers are never stuck on it.
        try {
            Shell.setDefaultBuilder(Shell.Builder.create().setTimeout(RootImpl.ROOT_SHELL_TIMEOUT_SECONDS))
        } catch (_: Throwable) {
            // A shell already exists (should not happen this early); keep libsu defaults.
        }

        EventLog.init(this)
        SUExecutor.init(this)

        // The firmware's ACC ON/OFF and Bluetooth events are implicit broadcasts that a manifest
        // receiver doesn't get.
        AutoStartReceiver.registerRuntimeReceiver(this)
        WifiBluetoothReceiver.registerRuntimeReceiver(this)
        SleepMonitor.register(this)

        // Both receivers only hear anything while the process lives.
        AccListenerService.sync(this)

        val prefs = PreferenceManager.getInstance(this)

        // Every cold start (full boot, process restarted after sleep cleanup, app opened):
        // add the sleep cleanup exemption if it is missing.
        AppScope.scope.launch {
            if (SUExecutor.awaitAccess(KEEP_ALIVE_ACCESS_WAIT_MS)) {
                SleepCleanupExemption.ensureExempt(this@FytApplication)
            }
        }

        // Android forgets the button's default when apps with an assistant come or go.
        if (prefs.isAssistantButtonFixEnabled || prefs.isScreenReadingSwitchedOff) {
            AppScope.scope.launch {
                if (SUExecutor.awaitAccess(KEEP_ALIVE_ACCESS_WAIT_MS)) {
                    AssistantButton.claimButton(this@FytApplication)
                }
            }
        }

        // The AA rejection responder is a detached root daemon that dies on reboot:
        // relaunch it on every cold start if the user opted in (the script is idempotent).
        if (prefs.isAndroidAutoRejectEnabled) {
            AppScope.scope.launch {
                if (SUExecutor.awaitAccess(KEEP_ALIVE_ACCESS_WAIT_MS)) {
                    AndroidAutoReject.ensureRunning(this@FytApplication)
                }
            }
        }

        // Experimental DUDU coexistence overlay is a detached root daemon that dies on reboot:
        // relaunch it on every cold start if the user opted in (the script is idempotent).
        if (prefs.isDuduCoexistEnabled) {
            AppScope.scope.launch {
                if (SUExecutor.awaitAccess(KEEP_ALIVE_ACCESS_WAIT_MS)) {
                    DuduCoexist.ensureRunning(this@FytApplication)
                }
            }
        }

        // Privacy: the local GPS assistance provider lives in this process, and the firewall
        // redirect and properties are gone after a reboot. Idempotent, so just apply again.
        if (!PrivacySettings(this).isAllStock) {
            // Announced right away, so the status doesn't report what isn't applied yet as broken.
            PrivacyController.beginApply()
            AppScope.scope.launch {
                try {
                    if (SUExecutor.awaitAccess(KEEP_ALIVE_ACCESS_WAIT_MS)) {
                        PrivacyController.apply(this@FytApplication)
                    }
                } finally {
                    PrivacyController.endApply()
                }
            }
        }

        // Re-attach the audio DSP chain (de-esser / leveler / loudness) if any is opted in. A global
        // effect is torn down with the process, so it is re-added on every cold start. No root needed.
        if (prefs.isAnyAudioDspEnabled) {
            AppScope.scope.launch { AudioDsp.apply(this@FytApplication) }
        }

        // Also takes back volume that a previous process added for the speed.
        if (prefs.isSpeedVolumeEnabled) {
            AppScope.scope.launch { SpeedVolume.apply(this@FytApplication) }
        }

        if (prefs.isSoundChipMonitorEnabled) {
            SoundChipMonitor.apply(this)
        }

        if (prefs.isLowBatteryWarningEnabled) {
            BatteryMonitor.update(this)
        }

        // The canbox forgets the frames it was given a few seconds after the process is gone.
        if (prefs.canboxExtras.isNotEmpty()) {
            CanboxEngine.apply(this)
        }

        // Also gives GPS back if a previous process died while standing in for it.
        if (prefs.isSpeedFusionEnabled || prefs.isSpeedFusionReplacing) {
            SpeedFusionEngine.apply(this)
        }

        // The notification access can get lost (e.g. reinstall). The keyboard service stands in until
        // there is access to grant it again.
        AppScope.scope.launch {
            SleepProtection.ensure(this@FytApplication, hasAccess = false)
            if (prefs.sleepProtection == SleepProtection.LISTENER && SUExecutor.awaitAccess(KEEP_ALIVE_ACCESS_WAIT_MS)) {
                SleepProtection.ensure(this@FytApplication, hasAccess = true)
            }
        }

        if (prefs.isAutoStartPeriodicEnabled) {
            AutoStartReceiver.schedulePeriodicCheck(
                this,
                prefs.autoStartPeriodicIntervalSeconds,
                true
            )
        }
    }

    private companion object {
        const val KEEP_ALIVE_ACCESS_WAIT_MS = 45_000L
    }
}
