package de.marcely.fytplusplus

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import de.marcely.fytplusplus.shell.AccessMode
import de.marcely.fytplusplus.ui.features.FEATURES
import de.marcely.fytplusplus.ui.features.FeaturesScreen
import de.marcely.fytplusplus.ui.settings.SettingsScreen
import de.marcely.fytplusplus.ui.settings.SettingsSection
import de.marcely.fytplusplus.ui.theme.FytPlusPlusTheme
import org.junit.Rule
import org.junit.Test

class FeaturesScreenTest {

    @get:Rule
    val compose = createComposeRule()

    /** A feature whose details can't be laid out (e.g. nested scrolling) crashes only when opened. */
    @Test
    fun everyFeatureOpens() {
        compose.setContent {
            FytPlusPlusTheme {
                FeaturesScreen(activeMode = AccessMode.ROOT, isInitialCheckDone = true, onOpenAccess = {})
            }
        }
        FEATURES.forEach { feature ->
            // On a narrow screen the details replaced the list: go back first.
            if (compose.onAllNodesWithText(feature.title).fetchSemanticsNodes().isEmpty()) {
                compose.onNodeWithText("Features").performClick()
            }
            compose.onAllNodesWithText(feature.title).onFirst().performScrollTo().performClick()
            compose.waitForIdle()
        }
    }

    @Test
    fun everySettingsPageOpens() {
        compose.setContent {
            FytPlusPlusTheme {
                var selected by remember { mutableStateOf<String?>(null) }
                SettingsScreen(selectedId = selected, onSelectedIdChange = { selected = it })
            }
        }
        SettingsSection.entries.forEach { section ->
            if (compose.onAllNodesWithText(section.title).fetchSemanticsNodes().isEmpty()) {
                compose.onNodeWithText("Settings").performClick()
            }
            compose.onAllNodesWithText(section.title).onFirst().performScrollTo().performClick()
            compose.waitForIdle()
        }
    }
}
