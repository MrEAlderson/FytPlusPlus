package de.marcely.fytplusplus.battery

import java.util.Locale

/** Voltages of a 12 V car battery. They are all whole tenths of a volt, which is what the unit measures. */
object CarBattery {
    /**
     * A battery at rest is about a quarter full at this voltage, and it reads a bit lower at the head unit.
     * Lower than what a healthy battery drops to with the ignition on.
     */
    const val DEFAULT_LIMIT = 118

    /** The limits to choose from. */
    val LIMITS = 105..130

    /** Only an alternator (or a charger) gets it up here. */
    const val CHARGING = 132

    /** What the unit's own power controller takes for a possible supply voltage. */
    private val PLAUSIBLE = 65..167

    /** Null for a value that isn't a voltage, such as the 0 from before the first measurement. */
    fun fromUnit(value: Int): Int? = value.takeIf { it in PLAUSIBLE }

    /** "11.8 V" */
    fun format(tenths: Int): String = String.format(Locale.getDefault(), "%.1f V", tenths / 10f)

    /** The one in the middle, so that a short dip like that of the starter doesn't count. */
    fun median(voltages: Collection<Int>): Int = voltages.sorted()[(voltages.size - 1) / 2]
}
