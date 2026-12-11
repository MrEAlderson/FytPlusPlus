package de.marcely.fytplusplus.ui.audio

/** How the leveler works. [SIMPLE] is [AudioDsp]'s limiter stage; the other runs in [SystemEffect]. */
enum class LevelerMethod(val title: String, val summary: String, val needsRoot: Boolean) {
    SIMPLE("Simple", "Turns loud parts down and lifts everything by a fixed amount. Works without root.", false),
    LOOK_AHEAD(
        "Look-ahead",
        "Catches peaks before they play, and judges loudness without being fooled by heavy bass.",
        true
    )
}
