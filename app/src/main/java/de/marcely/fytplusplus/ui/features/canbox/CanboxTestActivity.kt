package de.marcely.fytplusplus.ui.features.canbox

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import de.marcely.fytplusplus.canbus.tunnel.CanboxEngine
import de.marcely.fytplusplus.ui.theme.FytPlusPlusTheme
import de.marcely.fytplusplus.util.PreferenceManager

/** Full-screen connection check and tests of the canbox extras. */
class CanboxTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val themeMode = PreferenceManager.getInstance(this).appThemeMode
        setContent {
            FytPlusPlusTheme(themeMode = themeMode) {
                CanboxTestScreen(onBack = ::finish)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        CanboxEngine.setMonitoring(this, true)
    }

    /** Leaving ends any test and hands the made up values back. */
    override fun onStop() {
        CanboxEngine.setMonitoring(this, false)
        super.onStop()
    }
}
