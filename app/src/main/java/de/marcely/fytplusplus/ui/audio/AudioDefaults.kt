package de.marcely.fytplusplus.ui.audio

/**
 * Where the de-esser and the leveler start, and what their Reset goes back to. Chosen to be gentle:
 * an audible help for most music rather than the strongest effect.
 */
object AudioDefaults {
    // The range the "s" is looked for in, shared by the simple and the adaptive method.
    const val DEESS_LOW_HZ = 5000
    const val DEESS_HIGH_HZ = 12000

    /** Only the loudest "s" of a loud song reach the compressor's threshold. */
    const val DEESS_SIMPLE_STRENGTH = 45

    // The adaptive method also dulls the beat the harder it works, hence low.
    const val DEESS_ADAPTIVE_STRENGTH = 30
    const val DEESS_MAX_CUT_DB = 6

    const val DEBESS_INTENSITY = 40
    const val DEBESS_SHARPNESS = 25
    const val DEBESS_DEPTH = 5
    const val DEBESS_FILTER = 25

    val LEVELER_AMOUNT = LevelerAmount.LIGHT

    // The look-ahead leveler: slow and modest, with headroom so that the limiter rarely has to work.
    const val LEVELER_EVENING = 50
    const val LEVELER_TARGET_DB = 16
    const val LEVELER_MAX_BOOST_DB = 6
    const val LEVELER_REACTION_SEC = 5
}
