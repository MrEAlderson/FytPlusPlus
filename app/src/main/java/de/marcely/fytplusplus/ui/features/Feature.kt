package de.marcely.fytplusplus.ui.features

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.shell.AccessMode
import de.marcely.fytplusplus.ui.components.LocalSettingsUsable
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.util.str

/** The least access a feature needs to be of any use. */
enum class Privilege {
    NONE,
    SHELL,
    ROOT;

    val lockedText: String
        get() = when (this) {
            NONE -> ""
            SHELL -> str(R.string.common_needs_access)
            ROOT -> str(R.string.common_needs_root)
        }

    /** @param activeMode the working access mode, null if there is none */
    fun isMetBy(activeMode: AccessMode?): Boolean = when (this) {
        NONE -> true
        SHELL -> activeMode != null
        ROOT -> activeMode == AccessMode.ROOT
    }
}

/** Groups of the feature list, in display order. */
enum class FeatureCategory(@param:StringRes private val titleRes: Int) {
    SYSTEM(R.string.common_system),
    STABILITY(R.string.feature_stability),
    SOUND(R.string.common_sound),

    /** Not on the Features screen: these are listed under Settings > Developer. */
    DEVELOPER(R.string.common_developer);

    val title: String get() = str(titleRes)
}

/** The switch in a feature's list row. */
data class FeatureToggle(
    val isChecked: Boolean,
    val onCheckedChange: (Boolean) -> Unit,
    /** The change is being applied: a spinner takes the switch's place. */
    val isLoading: Boolean = false,
    /** False only if this unit certainly can't do it, not while that is unknown or could change. */
    val isSupported: Boolean = true
) {
    /** What is on can always be switched off. */
    val isUsable: Boolean get() = isSupported || isChecked
}

/** What a feature's list row shows right now. */
data class FeatureState(
    val status: String,
    val tone: StatusTone = StatusTone.NEUTRAL,
    /** Null for features that aren't simply on or off. */
    val toggle: FeatureToggle? = null,
    /** See [FeatureToggle.isSupported]; only needs to be given without a [toggle]. */
    val isSupported: Boolean = toggle?.isSupported ?: true
)

/** What the feature's row in a list shows. */
@Composable
fun Feature.rowState(isUnlocked: Boolean): FeatureState {
    // Not a warning: without access most rows would be one.
    if (!isUnlocked) return FeatureState(requires.lockedText, StatusTone.UNSUPPORTED)
    val state = state()
    // The same whether it is on or off. The page says why.
    return if (state.isSupported) state else state.copy(status = stringResource(R.string.common_not_supported), tone = StatusTone.UNSUPPORTED)
}

/** [Feature.Details], with the settings greyed out if the unit can't use them. */
@Composable
fun FeatureDetails(feature: Feature, isUnlocked: Boolean) {
    // Without access the features know best which of their settings work anyway.
    val isSupported = !isUnlocked || feature.state().isSupported
    CompositionLocalProvider(LocalSettingsUsable provides isSupported) { feature.Details(isUnlocked) }
}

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
