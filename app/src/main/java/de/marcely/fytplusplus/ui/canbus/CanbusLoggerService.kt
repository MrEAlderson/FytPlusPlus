package de.marcely.fytplusplus.ui.canbus

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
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
import de.marcely.fytplusplus.util.str

/**
 * Keeps the process, and with it [CanbusLogger], alive while the user has the logger record in the
 * background. Started and stopped only by [CanbusLogger.setInBackground].
 */
class CanbusLoggerService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Every startForegroundService needs startForeground, even the one that asks to stop.
        val inForeground = goForeground()
        // A null intent is a restart by the system: the log in memory is gone, so don't go on.
        if (!inForeground || intent == null || intent.action == ACTION_STOP || !CanbusLogger.isInBackground.value) {
            if (intent?.action == ACTION_STOP) CanbusLogger.setInBackground(this, false)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // Stopped from outside (e.g. by the system): the logger must not believe it still runs.
        if (CanbusLogger.isInBackground.value) CanbusLogger.setInBackground(this, false)
        super.onDestroy()
    }

    private fun goForeground(): Boolean = try {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, str(R.string.common_canbox_logger), NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, CanbusLoggerActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, CanbusLoggerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle(str(R.string.canbus_logger_service_canbox_logger_recording))
            .setContentText(str(R.string.canbus_logger_service_open_logger_see_or_save))
            .setContentIntent(open)
            .addAction(0, str(R.string.common_stop), stop)
            .setOngoing(true)
            .build()
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
        )
        true
    } catch (e: Exception) {
        Log.e(TAG, "Could not run in the foreground", e)
        false
    }

    companion object {
        private const val TAG = "CanbusLoggerService"
        private const val CHANNEL_ID = "canbus_logger"
        private const val NOTIFICATION_ID = 4711
        private const val ACTION_STOP = "de.marcely.fytplusplus.STOP_CANBUS_LOGGER"

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, CanbusLoggerService::class.java))
            } catch (e: Exception) {
                Log.e(TAG, "Could not start", e)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, CanbusLoggerService::class.java))
        }
    }
}
