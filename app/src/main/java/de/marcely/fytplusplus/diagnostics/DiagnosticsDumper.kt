package de.marcely.fytplusplus.diagnostics

import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Outcome of a diagnostics export. */
data class DiagnosticsResult(
    val success: Boolean,
    val filePath: String? = null,
    val sizeBytes: Long? = null,
    /** The audio-relevant lines pulled back for a quick in-app glance. */
    val summary: String? = null,
    val error: String? = null
)

/**
 * Collects the head unit's audio + system state into a single text file in `/sdcard/Download`, using
 * the active [SUExecutor] access mode (root, Shizuku or ADB). The heavy output (`dumpsys`) is written
 * straight to the file by the shell, so only the path, size and a short summary come back in memory.
 *
 * `dumpsys media.audio_flinger` needs the DUMP permission, which the shell UID (Shizuku/ADB) and root
 * both have — a plain app can't call it, which is why this goes through [SUExecutor]. The point of the
 * audioflinger dump is to read the **live** primary mixer thread's sample rate and format (e.g. 96000 /
 * PCM_32), settling what the policy XML only implies.
 */
object DiagnosticsDumper {

    private const val DOWNLOAD_DIR = "/sdcard/Download"

    suspend fun export(): DiagnosticsResult = withContext(Dispatchers.IO) {
        val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val path = "$DOWNLOAD_DIR/fytplusplus-diag-$ts.txt"
        val d = "\$"  // keeps shell $ out of Kotlin's string templating

        val script = """
            mkdir -p '$DOWNLOAD_DIR' 2>/dev/null
            F='$path'
            {
              echo "FYT++ diagnostics ${d}(date)"
              echo "model: ${d}(getprop ro.product.model)"
              echo "fingerprint: ${d}(getprop ro.build.fingerprint)"
              echo "android: ${d}(getprop ro.build.version.release) / sdk ${d}(getprop ro.build.version.sdk)"
              echo
              echo "===== getprop (audio) ====="; getprop | grep -i audio
              echo; echo "===== /proc/asound/cards ====="; cat /proc/asound/cards 2>&1
              echo; echo "===== /proc/asound/pcm ====="; cat /proc/asound/pcm 2>&1
              echo; echo "===== hw_params (playback substreams) ====="
              for h in /proc/asound/card*/pcm*p/sub*/hw_params; do echo "-- ${d}h"; cat "${d}h" 2>&1; done
              echo; echo "===== dumpsys media.audio_flinger ====="; dumpsys media.audio_flinger 2>&1
              echo; echo "===== dumpsys media.audio_policy ====="; dumpsys media.audio_policy 2>&1
            } > "${d}F" 2>&1
            echo "FILE:${d}F"
            echo "SIZE:${d}(cat "${d}F" | wc -c)"
            echo "SUMMARY_BEGIN"
            grep -inE "sample ?rate|format|output thread|channel|96000|48000|44100|HAL" "${d}F" 2>/dev/null | head -40
            echo "SUMMARY_END"
        """.trimIndent()

        val result = SUExecutor.execute(script)

        val out = result.stdout
        val filePath = Regex("(?m)^FILE:(.*)$").find(out)?.groupValues?.get(1)?.trim()
        if (filePath.isNullOrBlank()) {
            val reason = result.stderr.ifBlank { str(R.string.diagnostics_dumper_no_output_shell_root_access) }
            return@withContext DiagnosticsResult(success = false, error = reason)
        }
        val size = Regex("(?m)^SIZE:(.*)$").find(out)?.groupValues?.get(1)?.trim()?.toLongOrNull()
        val summary = out
            .substringAfter("SUMMARY_BEGIN", "")
            .substringBefore("SUMMARY_END", "")
            .trim()
            .ifBlank { null }

        DiagnosticsResult(success = true, filePath = filePath, sizeBytes = size, summary = summary)
    }
}
