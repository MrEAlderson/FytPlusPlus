package de.marcely.fytplusplus.mic

import android.content.Context
import android.content.pm.PackageManager
import de.marcely.fytplusplus.shell.SUExecutor

/**
 * Finds out which app a recording belongs to. Android hides that from ordinary apps, but the audio
 * services list every capture with its session and owner, and the shell may read that.
 */
object MicAppResolver {
    /** Who owns one capture session. The package is null when only the uid is known. */
    data class Client(val sessionId: Int, val uid: Int, val packageName: String?)

    /**
     * Reads the active captures from the shell. Returns null if there is no shell access or nothing
     * could be read; an empty map means nobody is recording.
     */
    fun readClients(): Map<Int, Client>? {
        if (!SUExecutor.isAccessActive.value) return null
        val audio = SUExecutor.execute("dumpsys audio")
        if (audio.isSuccess) {
            val clients = parseAudioDump(audio.stdout)
            if (clients.isNotEmpty()) return clients.associateBy { it.sessionId }
        }
        // Some firmwares word the first dump differently; the policy service has the same facts.
        val policy = SUExecutor.execute("dumpsys media.audio_policy")
        if (!policy.isSuccess) return null
        return parsePolicyDump(policy.stdout).associateBy { it.sessionId }
    }

    /**
     * `dumpsys audio` lists each active capture as
     * `session:105 -- source client=MIC, dev=... -- uid:10140 -- patch:17 -- pack:com.example -- ... -- silenced:false`.
     */
    fun parseAudioDump(dump: String): List<Client> = dump.lineSequence().mapNotNull { line ->
        val session = AUDIO_SESSION.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null
        val uid = AUDIO_UID.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null
        Client(session, uid, AUDIO_PACK.find(line)?.groupValues?.get(1)?.takeIf { it.isNotEmpty() })
    }.toList()

    /**
     * The audio policy dump lists capture clients under "Inputs" as
     * `Port ID: 16; Session ID: 105; uid 10140; State: Active`.
     */
    fun parsePolicyDump(dump: String): List<Client> {
        val inputs = dump.lineSequence()
            .dropWhile { !INPUTS_HEADER.containsMatchIn(it) }
            .drop(1)
            .takeWhile { !SECTION_END.containsMatchIn(it) }
        return inputs.mapNotNull { line ->
            val session = POLICY_SESSION.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null
            val uid = POLICY_UID.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null
            Client(session, uid, null)
        }.toList()
    }

    private val AUDIO_SESSION = Regex("""^\s*session:(\d+)\b""")
    private val AUDIO_UID = Regex("""\buid:(\d+)""")
    private val AUDIO_PACK = Regex("""\bpack:(\S*)""")
    private val INPUTS_HEADER = Regex("""^\s*Inputs\s*\(\d+\)""")
    private val SECTION_END = Regex("""^\s*(Total Effects|Outputs\s*\(|Audio Patches)""")
    private val POLICY_SESSION = Regex("""Session ID:\s*(\d+)""", RegexOption.IGNORE_CASE)
    private val POLICY_UID = Regex("""\buid\s+(\d+)""", RegexOption.IGNORE_CASE)

    /** The app behind a capture, or null if it can't be told. */
    fun appFor(context: Context, client: Client): MicApp? {
        val pm = context.packageManager
        val packageName = client.packageName
            ?: pm.getPackagesForUid(client.uid)?.firstOrNull()
            ?: shellPackageFor(client.uid)
            ?: return null
        val label = try {
            pm.getApplicationInfo(packageName, 0).loadLabel(pm).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            // Not visible to us (system apps outside our package visibility): show the package.
            packageName
        }
        return MicApp(client.uid, packageName, label, isSelf = packageName == context.packageName)
    }

    private fun shellPackageFor(uid: Int): String? {
        if (!SUExecutor.isAccessActive.value) return null
        val out = SUExecutor.execute("pm list packages --uid $uid").stdout
        return out.lineSequence().firstOrNull { it.startsWith("package:") }
            ?.removePrefix("package:")?.substringBefore(' ')?.trim()?.ifEmpty { null }
    }
}
