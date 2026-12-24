package de.marcely.fytplusplus.ui.audio

import androidx.annotation.StringRes
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.util.str

/** How the leveler works. [SIMPLE] is [AudioDsp]'s limiter stage; the other runs in [SystemEffect]. */
enum class LevelerMethod(@param:StringRes private val titleRes: Int, @param:StringRes private val summaryRes: Int, val needsRoot: Boolean) {
    SIMPLE(R.string.common_simple, R.string.leveler_turns_loud_parts_down_lifts, false),
    LOOK_AHEAD(
        R.string.leveler_look_ahead,
        R.string.leveler_catches_peaks_before_they_play,
        true
    );

    val title: String get() = str(titleRes)
    val summary: String get() = str(summaryRes)
}
