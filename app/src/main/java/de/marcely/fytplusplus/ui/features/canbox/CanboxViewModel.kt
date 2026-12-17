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
import de.marcely.fytplusplus.canbus.tunnel.NavigationSource
import de.marcely.fytplusplus.canbus.tunnel.NavigationSources
import de.marcely.fytplusplus.canbus.tunnel.SourceState
import de.marcely.fytplusplus.canbus.tunnel.SourceStatus
import de.marcely.fytplusplus.canbus.tunnel.Maneuver
import de.marcely.fytplusplus.canbus.tunnel.TestValues
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.AccListenerService
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.Dispatchers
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
    val hasNotificationAccess: Boolean = false,
    /** Location also while the app is not on screen, which the heading needs. */
    val hasLocation: Boolean = false,
    /** Each navigation source with how far it is from working. */
    val sources: List<Pair<NavigationSource, SourceStatus>> = emptyList(),
    /** The cluster language picked; null follows the system. */
    val language: String? = null,
)

class CanboxViewModel(application: Application) : AndroidViewModel(application) {
    private val preferences = PreferenceManager.getInstance(application)

    private val _uiState = MutableStateFlow(CanboxUiState(preferences.canboxExtras, preferences.canboxArrows, allIcons()))
    val uiState: StateFlow<CanboxUiState> = _uiState.asStateFlow()

    val status = CanboxEngine.status
    val diagnostics = CanboxEngine.diagnostics

    /** Both accesses can change outside the app. */
    fun refresh() {
        val context = getApplication<Application>()
        _uiState.update {
            it.copy(
                // The test screen and the feature page change the same settings.
                extras = preferences.canboxExtras,
                arrows = preferences.canboxArrows,
                icons = allIcons(),
                hasNotificationAccess = CanboxNotificationListener.isGranted(context),
                sources = sourceStatuses(),
                language = preferences.canboxLanguage,
                hasLocation = LOCATION_PERMISSIONS.all { permission ->
                    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
                },
            )
        }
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
