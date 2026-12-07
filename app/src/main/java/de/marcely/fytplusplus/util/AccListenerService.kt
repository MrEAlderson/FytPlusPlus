package de.marcely.fytplusplus.util

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.events.EventCategory
import de.marcely.fytplusplus.events.EventLevel
import de.marcely.fytplusplus.events.EventLog
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.ui.autostart.AutoStartStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Keeps the process alive so that the receivers registered in [de.marcely.fytplusplus.FytApplication]
 * hear the firmware's ACC ON/OFF and Bluetooth events. Those are implicit broadcasts, which a
 * manifest receiver does not get, and without a foreground service Android kills the idle process
 * while the car is off.
 *
 * The service itself does nothing and holds no wake lock, so the unit sleeps as usual. It only runs
 * while a feature that depends on those events is set up.
 */
class AccListenerService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // Right away: a stop that comes before onStartCommand would otherwise crash the app.
        goForeground()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Needed for every startForegroundService call. A null intent is a restart by the system,
        // and the features may have been switched off since.
        if (!goForeground() || !isNeeded(PreferenceManager.getInstance(this))) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun goForeground(): Boolean = try {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.acc_listener_channel),
                NotificationManager.IMPORTANCE_MIN
            )
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle(getString(R.string.acc_listener_title))
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .build()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else 0
        )
        true
    } catch (e: Exception) {
        Log.e(TAG, "Could not run in the foreground", e)
        false
    }

    companion object {
        private const val TAG = "AccListenerService"
        private const val CHANNEL_ID = "acc_listener"
        private const val NOTIFICATION_ID = 1

        private const val ACCESS_WAIT_MS = 45_000L
        private const val ALLOW_START_MS = 10_000L

        /** Whether anything depends on ACC or Bluetooth events. */
        internal fun isNeeded(prefs: PreferenceManager): Boolean =
            prefs.isWifiWithBluetoothEnabled ||
                prefs.isExtraDimResyncEnabled ||
                AutoStartStore.parse(prefs.autoStartItemsJson).isNotEmpty()

        /**
         * Starts or stops the service to match the settings. Cheap and safe to call repeatedly:
         * on every process start, wake-up and settings change.
         */
        fun sync(context: Context) {
            val appContext = context.applicationContext ?: context
            val intent = Intent(appContext, AccListenerService::class.java)
            try {
                if (!isNeeded(PreferenceManager.getInstance(appContext))) {
                    appContext.stopService(intent)
                    return
                }
                ContextCompat.startForegroundService(appContext, intent)
            } catch (e: Exception) {
                // Android 12+ refuses this from the background, e.g. when only the periodic check
                // brought the process back.
                Log.w(TAG, "Foreground service start refused", e)
                retryWithShell(appContext, intent)
            }
        }

        /** The shell may put an app on the temporary allowlist, which permits the start. */
        private fun retryWithShell(context: Context, intent: Intent) {
            AppScope.scope.launch(Dispatchers.IO) {
                try {
                    if (SUExecutor.awaitAccess(ACCESS_WAIT_MS)) {
                        SUExecutor.execute("cmd deviceidle tempwhitelist -d $ALLOW_START_MS ${context.packageName}")
                    }
                    ContextCompat.startForegroundService(context, intent)
                } catch (e: Exception) {
                    Log.w(TAG, "Foreground service start failed", e)
                    EventLog.add(
                        EventCategory.SYSTEM, EventLevel.WARNING, "Could not stay running in the background",
                        "ACC ON may be missed until FYT++ is opened."
                    )
                }
            }
        }
    }
}
