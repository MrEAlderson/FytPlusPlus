package de.marcely.fytplusplus.update

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class UpdatePhase { IDLE, CHECKING, UP_TO_DATE, CHECK_FAILED, AVAILABLE, DOWNLOADING, NEEDS_PERMISSION, INSTALLING, INSTALL_FAILED }

data class UpdateUiState(
    val currentVersion: String = "",
    val isCheckOnOpenEnabled: Boolean = true,
    val phase: UpdatePhase = UpdatePhase.IDLE,
    /** The newer release, once one was found. */
    val release: AppRelease? = null,
    val downloadProgress: Float = 0f,
    val errorMessage: String? = null,
    val isDialogVisible: Boolean = false
) {
    val isBusy: Boolean get() = phase == UpdatePhase.DOWNLOADING || phase == UpdatePhase.INSTALLING
}

class UpdateViewModel(
    application: Application,
    private val fetchLatest: () -> AppRelease?,
    private val installer: UpdateInstaller,
    private val ioDispatcher: CoroutineDispatcher,
    private val clock: () -> Long
) : AndroidViewModel(application) {

    // Used by the default ViewModel factory.
    @Suppress("unused")
    constructor(application: Application) : this(
        application,
        UpdateChecker::fetchLatest,
        UpdateInstaller(application),
        Dispatchers.IO,
        SystemClock::elapsedRealtime
    )

    private val prefs = PreferenceManager.getInstance(application)

    private val _uiState = MutableStateFlow(
        UpdateUiState(
            currentVersion = application.packageManager.getPackageInfo(application.packageName, 0).versionName.orEmpty(),
            isCheckOnOpenEnabled = prefs.isUpdateCheckOnOpenEnabled
        )
    )
    val uiState: StateFlow<UpdateUiState> = _uiState.asStateFlow()

    private var checkJob: Job? = null
    private var installJob: Job? = null

    /** Whether the running check was asked for by hand, and so has to report its outcome. */
    private var isManualCheck = false
    private var lastSuccessfulCheckAt: Long? = null

    init {
        viewModelScope.launch {
            UpdateInstaller.results.collect(::onInstallResult)
        }
    }

    fun setCheckOnOpenEnabled(enabled: Boolean) {
        prefs.isUpdateCheckOnOpenEnabled = enabled
        _uiState.update { it.copy(isCheckOnOpenEnabled = enabled) }
    }

    /** The user opened the app. Silent unless there is something to install. */
    fun checkOnOpen() {
        if (!prefs.isUpdateCheckOnOpenEnabled) return
        val last = lastSuccessfulCheckAt
        if (last != null && clock() - last < RECHECK_AFTER_MS) return
        check(manual = false)
    }

    fun checkNow() = check(manual = true)

    private fun check(manual: Boolean) {
        if (_uiState.value.isBusy) {
            if (manual) _uiState.update { it.copy(isDialogVisible = true) }
            return
        }
        if (manual) {
            isManualCheck = true
            _uiState.update { it.copy(phase = UpdatePhase.CHECKING, errorMessage = null) }
        }
        if (checkJob?.isActive == true) return
        isManualCheck = manual
        checkJob = viewModelScope.launch {
            val result = runCatching { withContext(ioDispatcher) { fetchLatest() } }
            result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            onChecked(result)
        }
    }

    private fun onChecked(result: Result<AppRelease?>) {
        if (result.isFailure) {
            // An automatic check stays quiet and leaves whatever was shown before.
            if (isManualCheck) {
                _uiState.update { it.copy(phase = UpdatePhase.CHECK_FAILED) }
            }
            return
        }
        lastSuccessfulCheckAt = clock()
        val release = result.getOrNull()
            ?.takeIf { UpdateChecker.isNewer(it.version, _uiState.value.currentVersion) }
        _uiState.update {
            when {
                release != null -> it.copy(
                    phase = UpdatePhase.AVAILABLE, release = release, errorMessage = null, isDialogVisible = true
                )
                else -> it.copy(
                    phase = if (isManualCheck) UpdatePhase.UP_TO_DATE else UpdatePhase.IDLE,
                    release = null,
                    isDialogVisible = false
                )
            }
        }
    }

    fun showDialog() {
        if (_uiState.value.release != null) _uiState.update { it.copy(isDialogVisible = true) }
    }

    /** "Later": the update stays listed in the Settings tab. */
    fun dismissDialog() {
        if (_uiState.value.isBusy) return
        _uiState.update { it.copy(isDialogVisible = false) }
    }

    fun installUpdate() {
        val release = _uiState.value.release ?: return
        if (installJob?.isActive == true || _uiState.value.isBusy) return
        _uiState.update {
            it.copy(phase = UpdatePhase.DOWNLOADING, downloadProgress = 0f, errorMessage = null, isDialogVisible = true)
        }
        installJob = viewModelScope.launch {
            var isDownloaded = false
            try {
                val apk = installer.download(release) { progress ->
                    _uiState.update { it.copy(downloadProgress = progress) }
                }
                isDownloaded = true
                if (!installer.canInstall()) {
                    _uiState.update { it.copy(phase = UpdatePhase.NEEDS_PERMISSION) }
                    return@launch
                }
                _uiState.update { it.copy(phase = UpdatePhase.INSTALLING) }
                installer.install(apk, release.version)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                fail(
                    if (isDownloaded) str(R.string.common_update_could_not_be_installed)
                    else str(R.string.update_download_failed_check_your_internet)
                )
            }
        }
    }

    fun cancelDownload() {
        if (_uiState.value.phase != UpdatePhase.DOWNLOADING) return
        installJob?.cancel()
        _uiState.update { it.copy(phase = UpdatePhase.AVAILABLE, isDialogVisible = false) }
    }

    private fun onInstallResult(result: InstallResult) {
        if (_uiState.value.release == null) return
        when (result) {
            InstallResult.Cancelled -> _uiState.update { it.copy(phase = UpdatePhase.AVAILABLE) }
            is InstallResult.Failed -> fail(result.message)
        }
    }

    private fun fail(message: String) {
        _uiState.update { it.copy(phase = UpdatePhase.INSTALL_FAILED, errorMessage = message, isDialogVisible = true) }
    }

    private companion object {
        /** Reopening the app within this time doesn't ask GitHub again. */
        const val RECHECK_AFTER_MS = 60 * 60_000L
    }
}
