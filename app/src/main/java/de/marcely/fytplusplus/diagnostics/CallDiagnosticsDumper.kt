package de.marcely.fytplusplus.diagnostics

import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What one look at the audio state during a call found, for the on-screen list. */
data class CallSample(
    /** Seconds since the recording began. */
    val elapsedSeconds: Int,
    val isMarked: Boolean,
    /** Android's audio mode, e.g. MODE_IN_CALL; blank if it couldn't be read. */
    val audioMode: String,
    /** How many ALSA playback or capture streams were running. */
    val runningPcm: Int,
    /** The sample rates of those streams. */
    val rates: String
) {
    fun toLine(): String {
        val mark = if (isMarked) "  [MARK]" else ""
        val mode = audioMode.ifBlank { "mode unknown" }
        return "t+${elapsedSeconds}s  $mode  ·  $runningPcm PCM running" +
            (if (rates.isNotBlank()) str(R.string.call_diagnostics_dumper_hz, rates) else "") + mark
    }
}

/**
 * Records what the head unit's audio does while a phone call is going on, into one text file in
 * `/sdcard/Download`. It exists to answer where the other party's voice goes and what shapes it:
 * through Android (AudioFlinger tracks, audio mode, SCO) or past it (only an ALSA stream, or none,
 * the Bluetooth module feeding the DSP directly), at which sample rate (8 kHz is CVSD, 16 kHz mSBC),
 * what the volume stages are set to, and what the head unit's own sound module logs meanwhile.
 *
 * It looks every few seconds and, on request, right when something sounds wrong (a mark). The shell
 * writes the heavy output straight to the file; only a short line per look comes back.
 *
 * Phone numbers (in the Bluetooth, Telecom and log parts) and Bluetooth addresses are masked, and the Telecom and
 * Bluetooth dumps are cut down to their audio lines, so contact names and call details stay out.
 */
object CallDiagnosticsDumper {

    private const val DOWNLOAD_DIR = "/sdcard/Download"

    // Keeps shell dollar signs out of Kotlin's string templating.
    private const val D = "\$"

    /** Lines of the Bluetooth and Telecom dumps worth keeping; the rest holds names and numbers. */
    private const val BT_FILTER = "hfp|headset|sco|codec|wideband|msbc|cvsd|audio ?state|speaker|volume|call ?state|connection ?state"
    private const val TELECOM_FILTER = "audio|route|speaker|bluetooth|foreground|focus|mode|state"

    /** Run on the parts that can carry a phone number: the Bluetooth and Telecom lines and the log. */
    private const val MASK_NUMBERS = "sed -E 's/\\+?[0-9]{7,}/<number>/g'"

    /** Properties that say how the head unit shapes sound; the serial and addresses are removed later. */
    private const val PROP_FILTER = "audio|lsec|syu|fyt|blinkbt|btmic|dspmic|dspref|volume|\\.vol|bluetooth|hfp|sco|voice|mic"

    fun newPath(): String {
        val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return "$DOWNLOAD_DIR/fytplusplus-calldiag-$ts.txt"
    }

    /**
     * Writes the header and the first full snapshot.
     *
     * @return the device's clock at the start, for reading the log from there; null if nothing
     * could be written (no access, or Downloads isn't writable)
     */
    suspend fun begin(path: String): String? = withContext(Dispatchers.IO) {
        val script = """
            mkdir -p '$DOWNLOAD_DIR' 2>/dev/null
            F='$path'
            START=${D}(date +'%m-%d %H:%M:%S.000')
            {
              echo "FYT++ call diagnostics, started ${D}(date)"
              echo "model: ${D}(getprop ro.product.model)"
              echo "fingerprint: ${D}(getprop ro.build.fingerprint)"
              echo "android: ${D}(getprop ro.build.version.release) / sdk ${D}(getprop ro.build.version.sdk)"
              echo "id: ${D}(id)"
              echo
              echo "===== getprop (audio, sound, Bluetooth, head unit) ====="
              getprop | grep -iE '$PROP_FILTER' | grep -viE 'serial|imei|iccid|macaddr|bdaddr|\.addr|android_id|btname'
            } > "${D}F" 2>&1
            echo "START:${D}START"
        """.trimIndent()
        val out = SUExecutor.execute(script).stdout
        val start = Regex("(?m)^START:(.*)$").find(out)?.groupValues?.get(1)?.trim()
        if (start.isNullOrBlank()) return@withContext null
        snapshot(path, "start", everything = true)
        start
    }

    /**
     * Appends the whole state of the audio system. [everything] adds the slow parts: the policy,
     * every ALSA device and the mixer controls. A mark only needs the mixer threads and the mode.
     */
    suspend fun snapshot(path: String, label: String, everything: Boolean) {
        withContext(Dispatchers.IO) {
            val extra = if (everything) """
              echo; echo "--- dumpsys media.audio_policy"; dumpsys media.audio_policy 2>&1
              echo; echo "--- /proc/asound/cards"; cat /proc/asound/cards 2>&1
              echo; echo "--- /proc/asound/pcm"; cat /proc/asound/pcm 2>&1
              echo; echo "--- every stream: status and hw_params"
              for s in /proc/asound/card*/pcm*/sub*; do echo "-- ${D}s"; cat "${D}s/status" 2>&1; cat "${D}s/hw_params" 2>&1; done
              echo; echo "--- mixer controls (tinymix)"
              if command -v tinymix >/dev/null 2>&1; then tinymix 2>&1 | head -1500; else echo "tinymix not available"; fi
            """.trimIndent() else ""
            val script = """
                F='$path'
                {
                  echo; echo "################ SNAPSHOT $label ${D}(date +%T)"
                  echo; echo "--- dumpsys audio"; dumpsys audio 2>&1
                  echo; echo "--- dumpsys media.audio_flinger"; dumpsys media.audio_flinger 2>&1
                  echo; echo "--- dumpsys bluetooth_manager (audio lines)"; dumpsys bluetooth_manager 2>&1 | grep -iE '$BT_FILTER' | $MASK_NUMBERS
                  echo; echo "--- dumpsys telecom (audio lines)"; dumpsys telecom 2>&1 | grep -iE '$TELECOM_FILTER' | $MASK_NUMBERS
                  $extra
                } >> "${D}F" 2>&1
            """.trimIndent()
            SUExecutor.execute(script)
        }
    }

    /** Appends one short look and returns what it found. */
    suspend fun sample(path: String, elapsedSeconds: Int, isMarked: Boolean): CallSample = withContext(Dispatchers.IO) {
        val tag = if (isMarked) "MARK" else "sample"
        val script = """
            F='$path'
            A=${D}(dumpsys audio 2>&1)
            RL=${D}(grep -l "state: RUNNING" /proc/asound/card*/pcm*/sub*/status 2>/dev/null)
            MODE=${D}(echo "${D}A" | grep -m1 "Actual mode" | sed 's/.*= //')
            RUN=${D}(echo "${D}RL" | grep -c .)
            RATES=${D}(for r in ${D}RL; do grep -h "^rate:" "${D}(dirname ${D}r)/hw_params" 2>/dev/null | cut -d' ' -f2; done | sort -u | tr '\n' ' ')
            {
              echo; echo "##### $tag t+${elapsedSeconds}s ${D}(date +%T)"
              echo "--- audio mode and routing"
              echo "${D}A" | grep -E "Requested mode|Actual mode|mBtScoOnByApp|Computed Preferred communication|mForceScoAudio|Communication route|speakerphone"
              echo "--- stream volumes"
              echo "${D}A" | grep -A4 -E "^- STREAM_(VOICE_CALL|BLUETOOTH_SCO|MUSIC):" | head -40
              echo "--- running ALSA streams"
              for r in ${D}RL; do echo "${D}r"; cat "${D}(dirname ${D}r)/hw_params" 2>&1; done
              echo "--- Bluetooth (audio lines)"; dumpsys bluetooth_manager 2>&1 | grep -iE '$BT_FILTER' | head -40 | $MASK_NUMBERS
              echo "--- head unit sound properties"; getprop | grep -iE 'lsec|btmic|dspmic|dspref|syu\.audio|volume|\.vol' | grep -viE 'serial|addr'
            } >> "${D}F" 2>&1
            echo "SUM:mode=${D}MODE|run=${D}RUN|rates=${D}RATES"
        """.trimIndent()
        val out = SUExecutor.execute(script).stdout
        val sum = Regex("(?m)^SUM:mode=(.*)\\|run=(.*)\\|rates=(.*)$").find(out)
        CallSample(
            elapsedSeconds = elapsedSeconds,
            isMarked = isMarked,
            audioMode = sum?.groupValues?.get(1)?.trim().orEmpty(),
            runningPcm = sum?.groupValues?.get(2)?.trim()?.toIntOrNull() ?: 0,
            rates = sum?.groupValues?.get(3)?.trim().orEmpty()
        )
    }

    /**
     * Appends the last snapshot and the log, then masks Bluetooth addresses (numbers were masked as written).
     *
     * @param since the clock [begin] returned
     */
    suspend fun finish(path: String, since: String, samples: List<CallSample>): DiagnosticsResult {
        snapshot(path, "end", everything = true)
        return withContext(Dispatchers.IO) {
            val script = """
                F='$path'
                {
                  echo; echo "################ LOG since $since (audio, Bluetooth, head unit sound module)"
                  logcat -b all -d -v threadtime -T '$since' 2>&1 | grep -iE 'sco|hfp|headset|bluetooth|audio|syu|sound|dspmic|dspref|micgain|refgain|writevolume|ecnr|telecom|incall|voice|volume|a2dp|c7739|alex' | tail -n 6000 | $MASK_NUMBERS
                } >> "${D}F" 2>&1
                sed -E 's/([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}/xx:xx:xx:xx:xx:xx/g' "${D}F" > "${D}F.tmp" && mv "${D}F.tmp" "${D}F"
                echo "FILE:${D}F"
                echo "SIZE:${D}(cat "${D}F" | wc -c)"
            """.trimIndent()
            val result = SUExecutor.execute(script)
            val out = result.stdout
            val filePath = Regex("(?m)^FILE:(.*)$").find(out)?.groupValues?.get(1)?.trim()
            if (filePath.isNullOrBlank()) {
                return@withContext DiagnosticsResult(
                    success = false,
                    error = result.stderr.ifBlank { str(R.string.call_diagnostics_dumper_report_could_not_be_finished) }
                )
            }
            DiagnosticsResult(
                success = true,
                filePath = filePath,
                sizeBytes = Regex("(?m)^SIZE:(.*)$").find(out)?.groupValues?.get(1)?.trim()?.toLongOrNull(),
                summary = samples.joinToString("\n") { it.toLine() }.ifBlank { null }
            )
        }
    }
}
