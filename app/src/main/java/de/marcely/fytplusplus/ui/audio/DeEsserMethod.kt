package de.marcely.fytplusplus.ui.audio

import androidx.annotation.StringRes
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.util.str

/**
 * How the de-esser works. [SIMPLE] is [AudioDsp]'s compressor; the others run in [SystemEffect].
 *
 * @param effectId what the native effect calls it, see fytdeess.c
 */
enum class DeEsserMethod(
    @param:StringRes private val titleRes: Int,
    @param:StringRes private val summaryRes: Int,
    val needsRoot: Boolean,
    val effectId: Int
) {
    SIMPLE(R.string.common_simple, R.string.de_esser_turns_range_down_when_gets, false, -1),
    ADAPTIVE(R.string.de_esser_adaptive, R.string.de_esser_compares_rest_song_so_loud, true, 0),
    DEBESS(R.string.de_esser_debess, R.string.de_esser_airwindows_de_esser_reacts_how, true, 1);

    val title: String get() = str(titleRes)
    val summary: String get() = str(summaryRes)
}
