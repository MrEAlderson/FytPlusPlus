package de.marcely.fytplusplus.ui.canbus

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import de.marcely.fytplusplus.ui.theme.FytPlusPlusTheme
import de.marcely.fytplusplus.util.PreferenceManager

/** Full-screen canbox logger, opened from the Settings tab. */
class CanbusLoggerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val themeMode = PreferenceManager.getInstance(this).appThemeMode
        setContent {
            FytPlusPlusTheme(themeMode = themeMode) {
                CanbusLoggerScreen(onBack = ::finish)
            }
        }
    }
}
