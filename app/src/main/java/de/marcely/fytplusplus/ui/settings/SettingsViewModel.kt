package de.marcely.fytplusplus.ui.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import de.marcely.fytplusplus.ui.theme.AppThemeMode
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Settings of the app itself, as opposed to the features'. */
class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val preferenceManager = PreferenceManager.getInstance(application)

    private val _themeMode = MutableStateFlow(preferenceManager.appThemeMode)
    val themeMode: StateFlow<AppThemeMode> = _themeMode.asStateFlow()

    fun setThemeMode(mode: AppThemeMode) {
        preferenceManager.appThemeMode = mode
        _themeMode.value = mode
    }
}
