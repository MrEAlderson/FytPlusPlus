package de.marcely.fytplusplus.ui.audio

/**
 * How the de-esser works. [SIMPLE] is [AudioDsp]'s compressor; the others run in [SystemEffect].
 *
 * @param effectId what the native effect calls it, see fytdeess.c
 */
enum class DeEsserMethod(
    val title: String,
    val summary: String,
    val needsRoot: Boolean,
    val effectId: Int
) {
    SIMPLE("Simple", "Turns the range down when it gets loud. Works without root.", false, -1),
    ADAPTIVE("Adaptive", "Compares the \"s\" with the rest of the song, so loud tracks work too.", true, 0),
    DEBESS("DeBess", "Airwindows' de-esser. Reacts to how sharp the sound is, not to a range.", true, 1)
}
