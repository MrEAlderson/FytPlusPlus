package de.marcely.fytplusplus.soundchip

import android.content.Context
import android.content.Intent
import android.util.Log
import de.marcely.fytplusplus.SystemProperties
import de.marcely.fytplusplus.canbus.SyuLink
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.shell.shellQuote
import java.io.File

/**
 * Access to the head unit's sound chip, an AKM AK7739 that every source passes on its way to the amplifier
 * and the optical output. Needs root. All methods block.
 *
 * `com.syu.ms` owns the chip. It is only read here (see `fytdsp.c`); setting it up again is left to
 * `com.syu.ms`, which does so whenever the display comes on.
 */
class SoundChip(context: Context) {
    private val appContext = context.applicationContext ?: context
    private var program: File? = null

    /**
     * Whether the unit has this chip, according to the firmware. Others are never touched: what is read here
     * could mean something else to a different chip at the same address.
     */
    fun isPresent(): Boolean {
        val name = SystemProperties.get(PROPERTY)?.ifEmpty { null }
            // Android may hide the property from apps.
            ?: SUExecutor.rootImpl.execute("getprop $PROPERTY").stdout.trim()
        return name.startsWith(CHIP_NAME)
    }

    fun read(): ChipReading {
        val path = (program ?: extractProgram().also { program = it }).path
        val result = SUExecutor.rootImpl.execute(
            "${shellQuote(path)} $BUS ${ChipReading.REGISTERS.joinToString(" ")}", timeoutMs = READ_TIMEOUT_MS
        )
        // Not found or not executable: unpack it again next time.
        if (result.exitCode == 126 || result.exitCode == 127) program = null
        val reading = ChipReading.parse(result.stdout)
        if (reading.health == ChipHealth.UNKNOWN) {
            Log.w(TAG, "Unusable answer: ${result.exitCode} ${result.stdout} ${result.stderr}")
        }
        return reading
    }

    /**
     * Makes `com.syu.ms` reset the chip and set it up from scratch, by telling it (and nobody else) that the
     * display went off and on. The display itself stays as it is. The sound is gone meanwhile and comes back
     * about five seconds later.
     *
     * One line, so that the shell has all of it before it begins: `com.syu.ms` would stay silent if it only
     * heard of the first half. For the same reason the second half always follows, whatever came of the first.
     *
     * `am` waits until `com.syu.ms` is done with it. It has to be killed if that takes too long: the signals the
     * script ignores are ignored by what it starts, too, so `timeout` alone would do nothing. The first half may
     * still be on its way then, and `com.syu.ms` only reacts to the display going off and on if it sees both.
     */
    fun reload(): Reload {
        fun tell(action: String) = "timeout -s KILL 8 am broadcast -a $action -p ${SyuLink.MS_PACKAGE} >/dev/null"
        val result = SUExecutor.rootImpl.execute(
            "trap '' HUP INT PIPE TERM; ${tell(Intent.ACTION_SCREEN_OFF)}; off=\$?; " +
                "if [ \$off = 0 ]; then sleep 1; else sleep 5; fi; " +
                "${tell(Intent.ACTION_SCREEN_ON)} || ${tell(Intent.ACTION_SCREEN_ON)}; echo \$off \$?",
            timeoutMs = RELOAD_TIMEOUT_MS, isolated = true
        )
        val reload = if (result.isTimedOut) Reload.UNSURE else Reload.of(result.stdout)
        if (reload != Reload.TOLD) Log.w(TAG, "Reload $reload: ${result.exitCode} ${result.stdout} ${result.stderr}")
        return reload
    }

    /** How telling `com.syu.ms` went. */
    enum class Reload {
        TOLD,

        /** It didn't answer in time, but may have heard it all the same: only the chip can tell. */
        UNSURE,
        FAILED;

        companion object {
            /** What `timeout` returns for a command it ended, depending on its version. */
            private val ENDED = setOf(124, 137)

            /** @param output the exit codes of both halves */
            fun of(output: String): Reload {
                val codes = output.trim().split(' ').mapNotNull { it.toIntOrNull() }
                return when {
                    codes.size != 2 || codes.any { it != 0 && it !in ENDED } -> FAILED
                    codes.any { it in ENDED } -> UNSURE
                    else -> TOLD
                }
            }
        }
    }

    /** An asset, see build.gradle.kts. Renamed into place, as the old one may be running. */
    private fun extractProgram(): File {
        val target = File(appContext.filesDir, PROGRAM)
        val temp = File(appContext.filesDir, "$PROGRAM.tmp")
        appContext.assets.open(PROGRAM).use { input -> temp.outputStream().use { input.copyTo(it) } }
        temp.setExecutable(true)
        if (!temp.renameTo(target)) error("Could not unpack $PROGRAM")
        return target
    }

    private companion object {
        const val TAG = "SoundChip"
        const val PROGRAM = "fytdsp"

        /** Which driver the firmware uses, e.g. "7739". */
        const val PROPERTY = "persist.sys.syu.audio"
        const val CHIP_NAME = "7739"
        const val BUS = "/dev/i2c-4"
        const val READ_TIMEOUT_MS = 8_000L

        /** All of it takes up to 29 seconds. */
        const val RELOAD_TIMEOUT_MS = 40_000L
    }
}
