package de.marcely.fytplusplus.soundchip

/** One register of the chip; both numbers as `com.syu.ms` uses them. */
data class ChipRegister(val bank: Int, val address: Int) {
    override fun toString() = "${bank.toString(16)}:${address.toString(16)}"
}

enum class ChipHealth {
    /** It runs with the settings `com.syu.ms` gave it. */
    RUNNING,

    /** It is there, but was reset and nobody set it up again: no sound from any source. */
    LOST,

    /** Nothing answers at its address: without power, or held in reset. */
    SILENT,

    /** It could not be asked, or something else answered. Says nothing about the sound. */
    UNKNOWN
}

/**
 * What the sound chip (AKM AK7739) answered. `com.syu.ms` writes a fixed table into it whenever it sets the
 * chip up (class C7739 and its variants), and nothing in there changes those registers later. A chip that was
 * reset has its own defaults in them instead.
 *
 * @param values the registers that could be read
 * @param error errno of the read that failed, or null
 */
class ChipReading(val values: Map<ChipRegister, Int>, val error: Int? = null) {

    val health: ChipHealth
        get() {
            if (error != null) return if (error in NO_ANSWER) ChipHealth.SILENT else ChipHealth.UNKNOWN
            if (values[ID] != CHIP_ID) return ChipHealth.UNKNOWN
            val run = values[RUN] ?: return ChipHealth.UNKNOWN
            if (run and RUN_BITS != RUN_BITS) return ChipHealth.LOST
            // One alone could be a value that another firmware sets differently.
            return if (changed >= 2) ChipHealth.LOST else ChipHealth.RUNNING
        }

    /** How many of the fixed settings are not what they should be. */
    private val changed get() = SETTINGS.count { (register, expected) -> values[register] != expected }

    /** Sample rate of the optical output, or null if unknown. The chip holds it as S/PDIF's own code. */
    val opticalKhz: Int?
        get() = if (health != ChipHealth.RUNNING) null else when (values[OPTICAL_RATE]) {
            0x2 -> 48
            0xA -> 96
            0xE -> 192
            else -> null
        }

    /** For the event history, so that a drop can be looked into later. */
    fun describe(): String {
        val registers = values.entries.joinToString(" ") { (register, value) -> "$register=${value.toString(16)}" }
        return listOfNotNull(registers.ifEmpty { null }, error?.let { "error $it" }).joinToString(" ").ifEmpty { "no answer" }
    }

    companion object {
        private const val CHIP_ID = 0x39
        private const val RUN_BITS = 0x3

        private val ID = ChipRegister(0, 0x300)

        /** Both bits are cleared while the chip is set up, and set once it may run. */
        private val RUN = ChipRegister(0, 0x0)
        private val OPTICAL_RATE = ChipRegister(2, 0x203)

        /** The same in all variants of the driver, whatever is chosen in the settings. */
        private val SETTINGS = mapOf(
            ChipRegister(0, 0x3) to 0x5C,
            ChipRegister(0, 0xC) to 0x8B,
            ChipRegister(0, 0x10) to 0x80,
            ChipRegister(0, 0x12) to 0x2F
        )

        /** ENXIO, EIO, ETIMEDOUT, EREMOTEIO: how I2C drivers report that nobody answered. */
        private val NO_ANSWER = setOf(6, 5, 110, 121)

        /** What to read, the identification first: nothing else counts without it. */
        val REGISTERS: List<ChipRegister> = listOf(ID, RUN) + SETTINGS.keys + OPTICAL_RATE

        /** Reads the output of `fytdsp`. Lines that make no sense are skipped. */
        fun parse(output: String): ChipReading {
            val values = LinkedHashMap<ChipRegister, Int>()
            var error: Int? = null
            output.lineSequence().forEach { line ->
                val (key, value) = line.trim().split('=').takeIf { it.size == 2 } ?: return@forEach
                if (key == "error") {
                    error = value.toIntOrNull()
                    return@forEach
                }
                val (bank, address) = key.split(':').mapNotNull { it.toIntOrNull(16) }.takeIf { it.size == 2 } ?: return@forEach
                values[ChipRegister(bank, address)] = value.toIntOrNull(16) ?: return@forEach
            }
            return ChipReading(values, error)
        }
    }
}
