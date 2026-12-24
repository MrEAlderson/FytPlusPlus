package de.marcely.fytplusplus.util

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.ui.features.extradim.ExtraDimResync
import de.marcely.fytplusplus.ui.features.wifi.WifiFastConnect
import android.util.Log
import de.marcely.fytplusplus.events.EventCategory
import de.marcely.fytplusplus.events.EventLevel
import de.marcely.fytplusplus.events.EventLog
import de.marcely.fytplusplus.shell.SUExecutor

/**
 * A notification listener that does nothing with notifications. Android itself binds to an enabled
 * listener and normally reconnects it after the process died, which holds on to the process far
 * better than the app's own [AccListenerService]. The manifest tells Android not to send it any
 * notification types.
 *
 * One of the two [SleepProtection] methods. Disabled in the manifest: it takes access to switch it on.
 */
class KeepAliveListener : NotificationListenerService() {

    override fun onListenerConnected() {
        // Android may have just started the process: bring the rest back with it.
        AccListenerService.sync(this)
        // Android binds enabled listeners while the system is still booting, well before BOOT_COMPLETED
        // reaches the receiver: start Extra Dim's re-apply then (no-op unless on, once per boot).
        if (SystemClock.elapsedRealtime() < ExtraDimResync.FRESH_BOOT_MS) {
            ExtraDimResync.start(this, ExtraDimResync.Trigger.WAKE, coldBoot = true)
            // Same for the hotspot search (no-op unless "Wi-Fi with Bluetooth" is configured).
            WifiFastConnect.start(this, WifiFastConnect.Trigger.WAKE, coldBoot = true)
        }
    }

    override fun onListenerDisconnected() {
        // No effect if the access was taken away.
        requestRebind(component(this))
    }

    companion object {
        private const val TAG = "KeepAliveListener"

        private fun component(context: Context) = ComponentName(context, KeepAliveListener::class.java)

        internal fun isGranted(context: Context): Boolean = context.getSystemService(NotificationManager::class.java)
            ?.isNotificationListenerAccessGranted(component(context)) == true

        /**
         * Grants or revokes the notification access. Blocking (shell I/O); needs an active access mode.
         *
         * @return whether it is now as asked for
         */
        fun setAccess(context: Context, enabled: Boolean): Boolean {
            if (isGranted(context) == enabled) return true
            val verb = if (enabled) "allow_listener" else "disallow_listener"
            val result = SUExecutor.execute("cmd notification $verb ${component(context).flattenToString()}")
            if (!result.isSuccess) {
                Log.w(TAG, "$verb failed: exit=${result.exitCode} ${result.stderr}")
                return false
            }
            // The command also succeeds where it does nothing.
            if (isGranted(context) != enabled) return false
            if (enabled) {
                EventLog.add(
                    EventCategory.SYSTEM, EventLevel.INFO, str(R.string.keep_alive_listener_notification_access_granted),
                    str(R.string.keep_alive_listener_helps_android_keep_fyt_plus)
                )
            }
            return true
        }
    }
}
