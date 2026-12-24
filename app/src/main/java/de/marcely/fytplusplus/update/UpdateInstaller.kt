package de.marcely.fytplusplus.update

import android.app.ActivityManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.events.EventCategory
import de.marcely.fytplusplus.events.EventLevel
import de.marcely.fytplusplus.events.EventLog
import de.marcely.fytplusplus.shell.INSTALL_TIMEOUT_MS
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.shell.shellQuote
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** What became of an install that went through Android's package installer. */
sealed interface InstallResult {
    /** The user closed Android's confirmation. */
    data object Cancelled : InstallResult
    data class Failed(val message: String) : InstallResult
}

/** Downloads a release and installs it over this app. A successful install ends this process. */
open class UpdateInstaller(context: Context) {
    private val context = context.applicationContext

    /** Android only lets apps the user has allowed open its installer. Not needed with shell access. */
    open fun canInstall(): Boolean =
        SUExecutor.isAccessActive.value || context.packageManager.canRequestPackageInstalls()

    /** Returns the verified APK, reusing an earlier complete download of the same release. */
    open suspend fun download(release: AppRelease, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        // External cache: the shell user (Shizuku, ADB) can't read the app's private storage.
        // Android itself rejects an APK that isn't signed with the key of the installed app.
        val directory = File(context.externalCacheDir ?: context.cacheDir, "update")
        directory.mkdirs()
        val target = File(directory, "FytPlusPlus-${release.version.filter { it.isLetterOrDigit() || it == '.' }}.apk")
        directory.listFiles()?.filter { it != target }?.forEach { it.delete() }
        if (target.isFile && isValid(target, release)) return@withContext target

        val partial = File(directory, target.name + ".part")
        val connection = URL(release.apkUrl).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("User-Agent", "FytPlusPlus")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("HTTP ${connection.responseCode}")
            }
            val total = release.apkSize.takeIf { it > 0 } ?: connection.contentLengthLong
            connection.inputStream.use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var written = 0L
                    while (true) {
                        ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        written += read
                        if (total > 0) onProgress((written.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
        if (!partial.renameTo(target) || !isValid(target, release)) {
            target.delete()
            throw IOException(str(R.string.update_installer_downloaded_file_damaged))
        }
        target
    }

    private fun isValid(apk: File, release: AppRelease): Boolean {
        if (release.apkSize > 0 && apk.length() != release.apkSize) return false
        val expected = release.apkSha256
        if (expected != null) {
            val digest = MessageDigest.getInstance("SHA-256")
            apk.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            if (digest.digest().joinToString("") { "%02x".format(it) } != expected) return false
        }
        return context.packageManager.getPackageArchiveInfo(apk.path, 0)?.packageName == context.packageName
    }

    /**
     * With Root, Shizuku or ADB the update installs silently. Otherwise (or if that fails) Android's
     * installer takes over and reports to [results]; the user may have to confirm there.
     */
    open suspend fun install(apk: File, version: String) = withContext(Dispatchers.IO) {
        val prefs = PreferenceManager.getInstance(context)
        // Only reopen afterwards if the user is looking at the app right now.
        prefs.updateRelaunchRequestedAt = if (isInForeground()) System.currentTimeMillis() else 0L
        EventLog.add(EventCategory.SYSTEM, EventLevel.INFO, str(R.string.update_installer_installing_update, version))

        if (SUExecutor.isAccessActive.value) {
            // Piped, because the package manager itself may not open files of an app.
            val result = SUExecutor.execute(
                "cat ${shellQuote(apk.absolutePath)} | pm install -r -S ${apk.length()}",
                timeoutMs = INSTALL_TIMEOUT_MS, isolated = true
            )
            // Normally not reached: replacing the app kills this process.
            if (result.isSuccess) return@withContext
            // It may still be at it, and must not be joined by a second install.
            if (result.isTimedOut) throw IOException(str(R.string.update_installer_installation_took_too_long))
        }
        installWithPackageInstaller(apk)
    }

    private fun installWithPackageInstaller(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        // Android 12+ skips the confirmation when an app updates itself and installed itself before.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val sessionId = installer.createSession(params)
        try {
            installer.openSession(sessionId).use { session ->
                session.openWrite("update.apk", 0, apk.length()).use { output ->
                    apk.inputStream().use { it.copyTo(output) }
                    session.fsync(output)
                }
                val intent = Intent(context, UpdateReceiver::class.java).setAction(UpdateReceiver.ACTION_INSTALL_STATUS)
                // Mutable: the system adds the status to it. The intent is explicit.
                val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val status = PendingIntent.getBroadcast(
                    context, sessionId, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutable
                )
                session.commit(status.intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(sessionId) }
            throw e
        }
    }

    private fun isInForeground(): Boolean {
        val state = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(state)
        return state.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    companion object {
        private const val TIMEOUT_MS = 15_000

        private val _results = MutableSharedFlow<InstallResult>(extraBufferCapacity = 4)
        val results: SharedFlow<InstallResult> = _results.asSharedFlow()

        internal fun report(result: InstallResult) {
            _results.tryEmit(result)
        }
    }
}
