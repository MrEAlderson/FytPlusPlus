package de.marcely.fytplusplus

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.viewmodel.compose.viewModel
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.ui.autostart.AutoStartReceiver
import de.marcely.fytplusplus.ui.settings.SettingsViewModel
import de.marcely.fytplusplus.ui.navigation.MainScreen
import de.marcely.fytplusplus.ui.theme.FytPlusPlusTheme
import de.marcely.fytplusplus.ui.update.UpdateDialog
import de.marcely.fytplusplus.update.UpdateViewModel
import de.marcely.fytplusplus.util.AccListenerService

class MainActivity : ComponentActivity() {
    private val updateViewModel: UpdateViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Read the platform system properties once, not on every recomposition of the root.
        val isSupportedDevice = FytPlatformChecker.isSupportedDevice()
        setContent {
            val settingsViewModel: SettingsViewModel = viewModel()
            val themeMode by settingsViewModel.themeMode.collectAsStateWithLifecycle()

            FytPlusPlusTheme(themeMode = themeMode) {
                FytCompatibilityGate(isSupported = isSupportedDevice) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        MainScreen()
                    }
                    val updateUiState by updateViewModel.uiState.collectAsStateWithLifecycle()
                    UpdateDialog(
                        uiState = updateUiState,
                        onInstall = updateViewModel::installUpdate,
                        onCancelDownload = updateViewModel::cancelDownload,
                        onDismiss = updateViewModel::dismissDialog
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        AutoStartReceiver.onAppOpened(this)
        // Only when the user opened the app from a launcher, not when something else brought it up.
        if (intent?.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)) {
            updateViewModel.checkOnOpen()
        }
    }

    override fun onResume() {
        super.onResume()
        // Access can disappear while the unit sleeps; re-check whenever the UI comes back.
        SUExecutor.refreshOnResume()
        // A start refused in the background always works from here.
        AccListenerService.sync(this)
    }
}

@Preview(showBackground = true)
@Composable
fun MainAccessPreview() {
    FytPlusPlusTheme {
        FytCompatibilityGate(isSupported = true) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background
            ) {
                MainScreen()
            }
        }
    }
}
