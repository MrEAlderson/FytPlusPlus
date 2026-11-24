package de.marcely.fytplusplus

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import de.marcely.fytplusplus.ui.autostart.AddAutoStartDialog
import de.marcely.fytplusplus.ui.autostart.AutoStartType
import de.marcely.fytplusplus.ui.autostart.AutoStartUiState
import de.marcely.fytplusplus.ui.autostart.ComponentInfo
import de.marcely.fytplusplus.ui.autostart.InstalledAppInfo
import de.marcely.fytplusplus.ui.theme.FytPlusPlusTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** System Back walks the Add auto-start dialog backwards before it closes it. */
@RunWith(AndroidJUnit4::class)
class AddAutoStartDialogBackTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val uiState = AutoStartUiState(
        installedApps = listOf(
            InstalledAppInfo("com.example.maps", "Maps", icon = null),
            InstalledAppInfo("com.example.music", "Music", icon = null),
        ),
        availableComponents = listOf(
            ComponentInfo("com.example.maps", "com.example.maps.Main", "Main screen", AutoStartType.ACTIVITY),
        ),
    )

    private var dismissCount = 0

    private fun showDialog() {
        composeRule.setContent {
            var shown by remember { mutableStateOf(true) }
            FytPlusPlusTheme {
                if (shown) {
                    AddAutoStartDialog(
                        uiState = uiState,
                        onDismiss = { dismissCount++; shown = false },
                        onLoadComponents = { _, _ -> },
                        onAdd = {},
                    )
                }
            }
        }
    }

    private fun back() {
        Espresso.closeSoftKeyboard()
        Espresso.pressBackUnconditionally()
        composeRule.waitForIdle()
    }

    @Test
    fun back_stepsThroughActivityWizard_thenCloses() {
        showDialog()
        composeRule.onNodeWithText("ACTIVITY").performClick()
        composeRule.onNodeWithText("Maps").performClick()
        composeRule.onNodeWithText("Main screen").performClick()
        composeRule.onNodeWithText("Summary").assertIsDisplayed()

        back()
        composeRule.onNodeWithText("3. Select ACTIVITY").assertIsDisplayed()

        back()
        composeRule.onNodeWithText("2. Select Application").assertIsDisplayed()

        back()
        assertEquals(1, dismissCount)
    }

    @Test
    fun back_clearsSearchBeforeClosing() {
        showDialog()
        composeRule.onNodeWithText("Search apps...").performTextInput("map")
        composeRule.onNodeWithText("Music").assertDoesNotExist()

        back()
        composeRule.onNodeWithText("Music").assertIsDisplayed()
        assertEquals(0, dismissCount)

        back()
        assertEquals(1, dismissCount)
    }

    @Test
    fun back_fromAppSummary_returnsToAppList() {
        showDialog()
        composeRule.onNodeWithText("Maps").performClick()
        composeRule.onNodeWithText("Summary").assertIsDisplayed()

        back()
        composeRule.onNodeWithText("2. Select Application").assertIsDisplayed()
        assertEquals(0, dismissCount)
    }
}
