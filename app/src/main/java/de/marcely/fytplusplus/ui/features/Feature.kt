package de.marcely.fytplusplus.ui.features

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import de.marcely.fytplusplus.shell.AccessMode
import de.marcely.fytplusplus.ui.components.StatusTone

/** The least access a feature needs to be of any use. */
enum class Privilege(val lockedText: String) {
    NONE(""),
    SHELL("Needs access"),
    ROOT("Needs root");

    /** @param activeMode the working access mode, null if there is none */
    fun isMetBy(activeMode: AccessMode?): Boolean = when (this) {
        NONE -> true
        SHELL -> activeMode != null
        ROOT -> activeMode == AccessMode.ROOT
    }
}

/** Groups of the feature list, in display order. */
enum class FeatureCategory(val title: String) {
    CONNECTIVITY("Connectivity"),
    HOME_SCREEN("Home screen"),
    DISPLAY_AND_BUTTONS("Display and buttons"),
    AUDIO("Audio"),
    SYSTEM("System"),

    /** Not on the Features screen: these are listed under Settings > Developer. */
    DEVELOPER("Developer")
}

/** The switch in a feature's list row. */
data class FeatureToggle(
    val isChecked: Boolean,
    val onCheckedChange: (Boolean) -> Unit,
    /** The change is being applied: a spinner takes the switch's place. */
    val isLoading: Boolean = false
)

/** What a feature's list row shows right now. */
data class FeatureState(
    val status: String,
    val tone: StatusTone = StatusTone.NEUTRAL,
    /** Null for features that aren't simply on or off. */
    val toggle: FeatureToggle? = null
)

/**
 * One entry of the Features screen. To add a feature, implement this and add it to [FEATURES];
 * the list, the grouping and the locking come from there.
 */
interface Feature {
    /** Stable across releases: it is saved to restore the selection. */
    val id: String
    val title: String

    /** A sentence or two below the title of the details. Longer explanations go in the details. */
    val description: String
    val icon: ImageVector
    val category: FeatureCategory
    val requires: Privilege get() = Privilege.NONE

    /**
     * Only for the tools under Settings > Developer: open on a page of their own instead of
     * unfolding in the list. For the long ones.
     */
    val isSubpage: Boolean get() = false

    /**
     * Composed as long as the Features screen is, locked or not: re-read here what can change
     * outside the app.
     */
    @Composable
    fun KeepFresh() = Unit

    /**
     * Shown in the list, also while the details are not: keep it cheap. Not called while
     * [requires] isn't met.
     */
    @Composable
    fun state(): FeatureState

    /**
     * Options and explanations, below the title, description and switch the pane draws itself.
     * The pane scrolls and spaces the children; see `ui/components` for the building blocks.
     *
     * @param isUnlocked whether [requires] is met
     */
    @Composable
    fun Details(isUnlocked: Boolean)
}
