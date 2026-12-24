package de.marcely.fytplusplus.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import de.marcely.fytplusplus.MainActivity
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.events.EventCategory
import de.marcely.fytplusplus.events.EventLevel
import de.marcely.fytplusplus.events.EventLog
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.ui.autostart.AutoStartReceiver
import de.marcely.fytplusplus.util.AppScope
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.str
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
                    UpdateInstaller.report(InstallResult.Failed(str(R.string.update_androids_installer_could_not_be)))
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateInstaller.report(InstallResult.Cancelled)
            else -> {
                val message = failureMessage(status)
                EventLog.add(
                    EventCategory.SYSTEM, EventLevel.ERROR, str(R.string.common_update_failed),
                    intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: message
                )
                UpdateInstaller.report(InstallResult.Failed(message))
            }
        }
    }

    private fun onUpdated(context: Context) {
        val prefs = PreferenceManager.getInstance(context)
        val requestedAt = prefs.updateRelaunchRequestedAt
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        if (noteVersion(prefs, version)) {
            EventLog.add(EventCategory.SYSTEM, EventLevel.SUCCESS, str(R.string.update_updated_version, version))
        }
        // Not for updates installed some other way (Android Studio, a file manager).
        val relaunch = System.currentTimeMillis() - requestedAt in 0..RELAUNCH_WINDOW_MS

        val pending = goAsync()
        val work = AppScope.scope.launch {
            // Written to disk at once, so not on the main thread.
            prefs.updateRelaunchRequestedAt = 0L
            // Opening FYT++ runs auto-start itself. Running it here as well would race the relaunch
            // and could put another app back over FYT++.
            if (!relaunch || !reopen(context)) AutoStartReceiver.runAfterUpdate(context)
        }
        // Release the broadcast before the system's receiver timeout; the work keeps running.
        AppScope.scope.launch {
            try {
                withTimeoutOrNull(RECEIVER_WAIT_MS) { work.join() }
            } finally {
                pending?.finish()
            }
        }
    }

    /** A background receiver may not open activities, but the shell may. */
    private suspend fun reopen(context: Context): Boolean = withTimeoutOrNull(RELAUNCH_TIMEOUT_MS) {
        SUExecutor.awaitAccess(RELAUNCH_TIMEOUT_MS) &&
            SUExecutor.execute("am start -n ${context.packageName}/${MainActivity::class.java.name}").isSuccess
    } == true

    private fun failureMessage(status: Int): String = when (status) {
        PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
            str(R.string.update_update_doesnt_fit_installed_app)
        PackageInstaller.STATUS_FAILURE_STORAGE -> str(R.string.update_there_not_enough_free_storage)
        PackageInstaller.STATUS_FAILURE_BLOCKED -> str(R.string.update_system_blocked_installation)
        else -> str(R.string.common_update_could_not_be_installed)
    }

    companion object {
        const val ACTION_INSTALL_STATUS = "de.marcely.fytplusplus.INSTALL_STATUS"

        /** Remembers [version]. False if it was only installed again, as while developing. */
        internal fun noteVersion(prefs: PreferenceManager, version: String?): Boolean {
            if (version == prefs.lastInstalledVersion) return false
            prefs.lastInstalledVersion = version
            return true
        }
        private const val RELAUNCH_WINDOW_MS = 10 * 60_000L
        private const val RELAUNCH_TIMEOUT_MS = 8_000L
        private const val RECEIVER_WAIT_MS = 8_000L
    }
}
