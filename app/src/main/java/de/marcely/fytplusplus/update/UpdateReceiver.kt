package de.marcely.fytplusplus.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import de.marcely.fytplusplus.MainActivity
import de.marcely.fytplusplus.events.EventCategory
import de.marcely.fytplusplus.events.EventLevel
import de.marcely.fytplusplus.events.EventLog
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.AppScope
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Receives the package installer's answer, and notices that this app was replaced. For the latter,
 * merely being started is what matters: FytApplication brings the background work back.
 */
class UpdateReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_INSTALL_STATUS -> onInstallStatus(context, intent)
            Intent.ACTION_MY_PACKAGE_REPLACED -> onUpdated(context.applicationContext)
        }
    }

    private fun onInstallStatus(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                try {
                    context.startActivity(confirm!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Exception) {
                    UpdateInstaller.report(InstallResult.Failed("Android's installer could not be opened."))
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateInstaller.report(InstallResult.Cancelled)
            else -> {
                val message = failureMessage(status)
                EventLog.add(
                    EventCategory.SYSTEM, EventLevel.ERROR, "Update failed",
                    intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: message
                )
                UpdateInstaller.report(InstallResult.Failed(message))
            }
        }
    }

    private fun onUpdated(context: Context) {
        val prefs = PreferenceManager.getInstance(context)
        val requestedAt = prefs.updateRelaunchRequestedAt
        prefs.updateRelaunchRequestedAt = 0L
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        EventLog.add(EventCategory.SYSTEM, EventLevel.SUCCESS, "Updated to version $version")
        // Not for updates installed some other way (Android Studio, a file manager).
        if (System.currentTimeMillis() - requestedAt !in 0..RELAUNCH_WINDOW_MS) return

        val pending = goAsync()
        AppScope.scope.launch {
            try {
                // A background receiver may not open activities, but the shell may.
                withTimeoutOrNull(RELAUNCH_TIMEOUT_MS) {
                    if (SUExecutor.awaitAccess(RELAUNCH_TIMEOUT_MS)) {
                        SUExecutor.execute("am start -n ${context.packageName}/${MainActivity::class.java.name}")
                    }
                }
            } finally {
                pending?.finish()
            }
        }
    }

    private fun failureMessage(status: Int): String = when (status) {
        PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
            "The update doesn't fit the installed app (for example a differently signed build)."
        PackageInstaller.STATUS_FAILURE_STORAGE -> "There is not enough free storage."
        PackageInstaller.STATUS_FAILURE_BLOCKED -> "The system blocked the installation."
        else -> "The update could not be installed."
    }

    companion object {
        const val ACTION_INSTALL_STATUS = "de.marcely.fytplusplus.INSTALL_STATUS"
        private const val RELAUNCH_WINDOW_MS = 10 * 60_000L
        private const val RELAUNCH_TIMEOUT_MS = 8_000L
    }
}
