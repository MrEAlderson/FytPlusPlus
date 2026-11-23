package de.marcely.fytplusplus

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import de.marcely.fytplusplus.ui.misc.MiscViewModel
import de.marcely.fytplusplus.ui.navigation.MainScreen
import de.marcely.fytplusplus.ui.theme.FytPlusPlusTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Read the platform system properties once, not on every recomposition of the root.
        val isSupportedDevice = FytPlatformChecker.isSupportedDevice()
        setContent {
            val miscViewModel: MiscViewModel = viewModel()
            val miscUiState by miscViewModel.uiState.collectAsStateWithLifecycle()

            FytPlusPlusTheme(themeMode = miscUiState.themeMode) {
                FytCompatibilityGate(isSupported = isSupportedDevice) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        MainScreen(miscViewModel = miscViewModel)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Access can disappear while the unit sleeps; re-check whenever the UI comes back.
        SUExecutor.refreshOnResume()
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
