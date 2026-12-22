package de.marcely.fytplusplus.ui.features.canbox

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.canbus.tunnel.CanboxEngine
import de.marcely.fytplusplus.canbus.tunnel.CanboxExtra
import de.marcely.fytplusplus.canbus.tunnel.CanboxNotificationListener
import de.marcely.fytplusplus.canbus.tunnel.CustomCanboxFrame
import de.marcely.fytplusplus.canbus.tunnel.NavigationSource
import de.marcely.fytplusplus.canbus.tunnel.NavigationSources
import de.marcely.fytplusplus.canbus.tunnel.SourceState
import de.marcely.fytplusplus.canbus.tunnel.SourceStatus
import de.marcely.fytplusplus.canbus.tunnel.ArrowAngle
import de.marcely.fytplusplus.canbus.tunnel.Maneuver
import de.marcely.fytplusplus.canbus.tunnel.TestValues
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.AccListenerService
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class CanboxUiState(
    val extras: Set<CanboxExtra> = emptySet(),
    val arrows: Map<Maneuver, Int> = emptyMap(),
    val icons: Map<Long, Maneuver> = emptyMap(),
    // Both count as given until they were looked up: nobody should be asked for what is there already.
    val hasNotificationAccess: Boolean = true,
    /** Location also while the app is not on screen, which the heading needs. */
    val hasLocation: Boolean = true,
    /** Each navigation source with how far it is from working. */
    val sources: List<Pair<NavigationSource, SourceStatus>> = emptyList(),
    /** The cluster language picked; null follows the system. */
    val language: String? = null,
    val customFrames: List<CustomCanboxFrame> = emptyList(),
    /** Audio sources and media app packages switched off; see MediaSources. */
    val disabledMedia: Set<String> = emptySet(),
    /** Media apps seen playing. */
    val seenMedia: Set<String> = emptySet(),
    val pauseOnSleep: Boolean = true,
    val distanceCountdown: Boolean = true,
    val distanceRounding: Boolean = true,
)

class CanboxViewModel(application: Application) : AndroidViewModel(application) {
    private val preferences = PreferenceManager.getInstance(application)

    private val _uiState = MutableStateFlow(
        CanboxUiState(
            extras = preferences.canboxExtras,
            arrows = preferences.canboxArrows,
            icons = allIcons(),
            customFrames = preferences.canboxCustomFrames,
            disabledMedia = preferences.canboxDisabledMedia,
            seenMedia = preferences.canboxSeenMedia,
            pauseOnSleep = preferences.canboxPauseOnSleep,
            distanceCountdown = preferences.canboxDistanceCountdown,
            distanceRounding = preferences.canboxDistanceRounding,
        )
    )
    val uiState: StateFlow<CanboxUiState> = _uiState.asStateFlow()

    val status = CanboxEngine.status
    val diagnostics = CanboxEngine.diagnostics

    private var refreshJob: Job? = null

    /** Both accesses can change outside the app. Asynchronous: it asks other apps and Android a lot. */
    fun refresh() {
        // Only the latest one counts.
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val context = getApplication<Application>()
            val access = withContext(Dispatchers.IO) {
                rememberPlayingApps(context)
                Access(
                    hasNotificationAccess = CanboxNotificationListener.isGranted(context),
                    sources = sourceStatuses(),
                    hasLocation = LOCATION_PERMISSIONS.all { permission ->
                        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
                    },
                )
            }
            show(access)
        }
    }

    private class Access(
        val hasNotificationAccess: Boolean,
        val sources: List<Pair<NavigationSource, SourceStatus>>,
        val hasLocation: Boolean,
    )

    private fun show(access: Access) {
        // The settings are read in here: if one is changed meanwhile, this runs again.
        _uiState.update {
            it.copy(
                disabledMedia = preferences.canboxDisabledMedia,
                seenMedia = preferences.canboxSeenMedia,
                // The test screen and the feature page change the same settings.
                extras = preferences.canboxExtras,
                arrows = preferences.canboxArrows,
                icons = allIcons(),
                customFrames = preferences.canboxCustomFrames,
                hasNotificationAccess = access.hasNotificationAccess,
                sources = access.sources,
                language = preferences.canboxLanguage,
                pauseOnSleep = preferences.canboxPauseOnSleep,
                distanceCountdown = preferences.canboxDistanceCountdown,
                distanceRounding = preferences.canboxDistanceRounding,
                hasLocation = access.hasLocation,
            )
        }
    }

    /** Whatever plays right now belongs in the list of sources, even if the canbox wasn't running. */
    private fun rememberPlayingApps(context: Context) {
        val playing = CanboxNotificationListener.playingSessions(context).map { it.second }
        if (playing.isNotEmpty()) preferences.canboxSeenMedia = preferences.canboxSeenMedia + playing
    }

    /** Switches an audio source ([de.marcely.fytplusplus.canbus.tunnel.MediaSources]) or a media app on or off. */
    fun setMediaEnabled(id: String, enabled: Boolean) {
        val disabled = if (enabled) preferences.canboxDisabledMedia - id else preferences.canboxDisabledMedia + id
        preferences.canboxDisabledMedia = disabled
        _uiState.update { it.copy(disabledMedia = disabled) }
        CanboxEngine.apply(getApplication())
    }

    fun addCustomFrame(canId: Int, data: List<Int>) {
        val list = preferences.canboxCustomFrames + CustomCanboxFrame(canId = canId, data = data, enabled = true)
        preferences.canboxCustomFrames = list
        _uiState.update { it.copy(customFrames = list) }
        CanboxEngine.notifyCustomFramesChanged()
    }

    fun updateCustomFrame(id: String, canId: Int, data: List<Int>, enabled: Boolean) {
        val list = preferences.canboxCustomFrames.map { if (it.id == id) CustomCanboxFrame(id, canId, data, enabled) else it }
        preferences.canboxCustomFrames = list
        _uiState.update { it.copy(customFrames = list) }
        CanboxEngine.notifyCustomFramesChanged()
    }

    fun setCustomFrameEnabled(id: String, enabled: Boolean) {
        val list = preferences.canboxCustomFrames.map { if (it.id == id) it.copy(enabled = enabled) else it }
        preferences.canboxCustomFrames = list
        _uiState.update { it.copy(customFrames = list) }
        CanboxEngine.notifyCustomFramesChanged()
    }

    fun deleteCustomFrame(id: String) {
        val list = preferences.canboxCustomFrames.filter { it.id != id }
        preferences.canboxCustomFrames = list
        _uiState.update { it.copy(customFrames = list) }
        CanboxEngine.notifyCustomFramesChanged()
    }

    fun setPauseOnSleep(enabled: Boolean) {
        preferences.canboxPauseOnSleep = enabled
        _uiState.update { it.copy(pauseOnSleep = enabled) }
        CanboxEngine.apply(getApplication())
    }

    fun setDistanceCountdown(enabled: Boolean) {
        preferences.canboxDistanceCountdown = enabled
        _uiState.update { it.copy(distanceCountdown = enabled) }
        CanboxEngine.apply(getApplication())
    }

    fun setDistanceRounding(enabled: Boolean) {
        preferences.canboxDistanceRounding = enabled
        _uiState.update { it.copy(distanceRounding = enabled) }
        CanboxEngine.apply(getApplication())
    }

    fun setLanguage(language: String?) {
        preferences.canboxLanguage = language
        _uiState.update { it.copy(language = language) }
        CanboxEngine.apply(getApplication())
    }

    fun setEnabled(extra: CanboxExtra, enabled: Boolean) {
        val extras = if (enabled) preferences.canboxExtras + extra else preferences.canboxExtras - extra
        preferences.canboxExtras = extras
        _uiState.update { it.copy(extras = extras) }
        val context = getApplication<Application>()
        AccListenerService.sync(context)
        CanboxEngine.apply(context)
        // With shell access the permissions don't need a trip to Android's settings.
        if (enabled) viewModelScope.launch { grantWithShell(extra) }
    }

    private suspend fun grantWithShell(extra: CanboxExtra) {
        if (!SUExecutor.isAccessActive.value) return
        val context = getApplication<Application>()
        withContext(Dispatchers.IO) {
            if (extra.needsNotifications && !CanboxNotificationListener.isGranted(context)) {
                CanboxNotificationListener.grantWithShell(context)
            }
            if (extra.group == CanboxExtra.Group.NAVIGATION) {
                NavigationSources.all.filter { NavigationSources.status(context, it).state == SourceState.NEEDS_ACCESS }
                    .forEach { source -> runCatching { source.grantWithShell(context) } }
            }
            if (extra == CanboxExtra.HEADING) {
                // Precise location can only be granted together with the approximate one.
                (listOf(Manifest.permission.ACCESS_COARSE_LOCATION) + LOCATION_PERMISSIONS).forEach {
                    SUExecutor.execute("pm grant ${context.packageName} $it")
                }
            }
        }
        refresh()
        CanboxEngine.apply(context)
    }

    /** Blocking: asks the package manager and the settings. */
    fun sourceStatuses(): List<Pair<NavigationSource, SourceStatus>> {
        val context = getApplication<Application>()
        return NavigationSources.all.map { it to NavigationSources.status(context, it) }
    }

    /** Gives a source its access with root. False without root: then Android's page is opened. */
    fun allowWithShell(source: NavigationSource, onDone: (Boolean) -> Unit) {
        val context = getApplication<Application>()
        viewModelScope.launch {
            val granted = SUExecutor.isAccessActive.value &&
                withContext(Dispatchers.IO) { runCatching { source.grantWithShell(context) }.getOrDefault(false) }
            onPermissionsChanged()
            onDone(granted)
        }
    }

    /** After the user allowed something in Android's dialogs or settings. */
    fun onPermissionsChanged() {
        refresh()
        CanboxEngine.apply(getApplication())
    }

    fun setArrow(maneuver: Maneuver, code: Int) {
        // Only a position the arrow view draws; anything else would show no arrow.
        if (ArrowAngle.ofCode(code) == null) return
        preferences.canboxArrows = preferences.canboxArrows + (maneuver to code)
        _uiState.update { it.copy(arrows = preferences.canboxArrows) }
        CanboxEngine.apply(getApplication())
    }

    /** What each known arrow picture means; the user's names beat the learned ones. */
    private fun allIcons() = preferences.canboxLearnedIcons + preferences.canboxIcons

    fun setIcon(signature: Long, maneuver: Maneuver?) {
        // Unticking a learned meaning forgets it too.
        if (maneuver == null) preferences.canboxLearnedIcons -= signature
        preferences.canboxIcons =
            if (maneuver == null) preferences.canboxIcons - signature else preferences.canboxIcons + (signature to maneuver)
        _uiState.update { it.copy(icons = allIcons()) }
        CanboxEngine.apply(getApplication())
    }

    fun test(context: Context, extras: List<CanboxExtra>, values: TestValues, direction: Int? = null) =
        CanboxEngine.test(context, extras, values, direction)

    fun simulate(context: Context, extras: Set<CanboxExtra>, values: TestValues, manual: Map<Int, ByteArray>) =
        CanboxEngine.simulate(context, extras, values, manual)

    fun stopTest(context: Context) = CanboxEngine.stopTest(context)

    fun lab(context: Context, frames: Map<Int, ByteArray>, watch: Set<Int>) = CanboxEngine.lab(context, frames, watch)

    fun clearWatched() = CanboxEngine.clearWatched()

    /** The test screen needs what the listener reads, ticked or not. */
    fun allowNotifications() {
        val context = getApplication<Application>()
        viewModelScope.launch {
            if (SUExecutor.isAccessActive.value) {
                withContext(Dispatchers.IO) { CanboxNotificationListener.grantWithShell(context) }
            }
            refresh()
        }
    }

    private companion object {
        val LOCATION_PERMISSIONS = listOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_BACKGROUND_LOCATION,
        ).filter { it != Manifest.permission.ACCESS_BACKGROUND_LOCATION || android.os.Build.VERSION.SDK_INT >= 29 }
    }
}
