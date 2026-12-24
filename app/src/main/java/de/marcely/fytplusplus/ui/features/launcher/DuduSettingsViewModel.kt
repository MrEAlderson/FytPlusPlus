package de.marcely.fytplusplus.ui.features.launcher

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.shell.CommandResult
import de.marcely.fytplusplus.shell.INSTALL_TIMEOUT_MS
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.shell.shellQuote
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

data class DuduSettingsUiState(
    val isInstalled: Boolean = false,
    /** The bundled app is newer than the installed one. */
    val isOutdated: Boolean = false,
    /** Installing or uninstalling. */
    val isBusy: Boolean = false,
    val message: String? = null
)

/** Installs and removes the "DUDU Settings" app (the :dudusettings module), bundled as an asset. */
class DuduSettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(DuduSettingsUiState())
    val uiState: StateFlow<DuduSettingsUiState> = _uiState.asStateFlow()

    init {
        refresh()
    }

    /** It can also be uninstalled from the launcher or Android's settings. */
    fun refresh() {
        val context = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val installed = installedVersion(context)
            val outdated = installed != null && installed < (bundledVersion(context) ?: 0)
            _uiState.update { it.copy(isInstalled = installed != null, isOutdated = outdated) }
        }
    }

    fun install() = change(str(R.string.dudu_settings_could_not_install)) { context ->
        val apk = unpack(context)
        // Piped, because the package manager itself may not open files of an app.
        SUExecutor.execute(
            "cat ${shellQuote(apk.absolutePath)} | pm install -r -S ${apk.length()}",
            timeoutMs = INSTALL_TIMEOUT_MS, isolated = true
        ).also { if (!it.isTimedOut) apk.delete() }
    }

    fun uninstall() = change(str(R.string.dudu_settings_could_not_uninstall)) { SUExecutor.execute("pm uninstall $PACKAGE") }

    fun open() {
        val context = getApplication<Application>()
        val intent = context.packageManager.getLaunchIntentForPackage(PACKAGE) ?: return refresh()
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            _uiState.update { it.copy(message = str(R.string.dudu_settings_could_not_open, e.message ?: e.javaClass.simpleName)) }
        }
    }

    private fun change(
        failure: String,
        command: (Context) -> CommandResult
    ) {
        if (_uiState.value.isBusy) return
        _uiState.update { it.copy(isBusy = true, message = null) }
        viewModelScope.launch(Dispatchers.IO) {
            val message = try {
                val result = command(getApplication())
                if (result.isSuccess) null
                else "$failure: " + result.stderr.ifBlank { result.stdout }.ifBlank { str(R.string.common_exit_code, result.exitCode) }
            } catch (e: IOException) {
                "$failure: ${e.message}"
            }
            _uiState.update { it.copy(isBusy = false, message = message) }
            refresh()
        }
    }

    /**
     * The external cache: the shell user (Shizuku, ADB) can't read the app's private storage. A new file
     * each time, because the version may be looked up (and its file deleted) during an install.
     */
    private fun unpack(context: Context): File {
        val target = File.createTempFile("dudusettings", ".apk", context.externalCacheDir ?: context.cacheDir)
        context.assets.open(ASSET).use { input -> target.outputStream().use { input.copyTo(it) } }
        return target
    }

    private fun installedVersion(context: Context): Long? = try {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(PACKAGE, 0).versionCode.toLong()
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun bundledVersion(context: Context): Long? = try {
        val apk = unpack(context)
        @Suppress("DEPRECATION")
        context.packageManager.getPackageArchiveInfo(apk.path, 0)?.versionCode?.toLong().also { apk.delete() }
    } catch (_: IOException) {
        null
    }

    companion object {
        const val PACKAGE = "de.marcely.fytplusplus.dudusettings"
        const val ASSET = "dudusettings.apk"
    }
}
