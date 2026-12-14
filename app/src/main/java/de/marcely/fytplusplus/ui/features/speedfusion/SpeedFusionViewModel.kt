package de.marcely.fytplusplus.ui.features.speedfusion

import android.Manifest
import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.speedfusion.SpeedFusionEngine
import de.marcely.fytplusplus.util.AccListenerService
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SpeedFusionViewModel(application: Application) : AndroidViewModel(application) {
    private val preferences = PreferenceManager.getInstance(application)

    private val _isEnabled = MutableStateFlow(preferences.isSpeedFusionEnabled)
    val isEnabled: StateFlow<Boolean> = _isEnabled.asStateFlow()

    val status = SpeedFusionEngine.status

    private val _isAdvanced = MutableStateFlow(preferences.isSpeedFusionAdvanced)
    val isAdvanced: StateFlow<Boolean> = _isAdvanced.asStateFlow()

    private val _handoverMs = MutableStateFlow(preferences.speedFusionHandoverMs)
    val handoverMs: StateFlow<Int> = _handoverMs.asStateFlow()

    fun setAdvanced(advanced: Boolean) {
        preferences.isSpeedFusionAdvanced = advanced
        _isAdvanced.value = advanced
        SpeedFusionEngine.apply(getApplication())
    }

    fun setHandoverMs(ms: Int) {
        preferences.speedFusionHandoverMs = ms
        _handoverMs.value = ms
    }

    fun setEnabled(enabled: Boolean) {
        preferences.isSpeedFusionEnabled = enabled
        _isEnabled.value = enabled
        val context = getApplication<Application>()
        AccListenerService.sync(context)
        SpeedFusionEngine.apply(context)
        if (enabled) viewModelScope.launch { grantWithShell() }
    }

    /** With shell access nothing has to be allowed by hand. */
    private suspend fun grantWithShell() {
        if (!SUExecutor.isAccessActive.value) return
        val context = getApplication<Application>()
        withContext(Dispatchers.IO) {
            val permissions = listOfNotNull(
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION.takeIf { Build.VERSION.SDK_INT >= 29 },
            )
            permissions.forEach { SUExecutor.execute("pm grant ${context.packageName} $it") }
            SUExecutor.execute("appops set ${context.packageName} android:mock_location allow")
        }
        SpeedFusionEngine.apply(context)
    }

    fun setUp() {
        viewModelScope.launch { grantWithShell() }
    }

    fun refresh() = SpeedFusionEngine.apply(getApplication())

    fun setPageOpen(open: Boolean) = SpeedFusionEngine.setPageOpen(getApplication(), open)

    fun clearStatistics() = SpeedFusionEngine.clearStatistics()
}
