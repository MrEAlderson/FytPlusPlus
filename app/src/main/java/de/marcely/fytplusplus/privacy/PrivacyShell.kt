package de.marcely.fytplusplus.privacy

/**
 * The root shell commands of the Privacy feature. Pure text so they can be checked in tests; every
 * command is idempotent, so applying twice (app start, watchdog, boot script) is harmless.
 */
object PrivacyShell {
    const val SERVICE = "vendor.unicore_service"
    const val PROCESS = "unicore_service"
    const val CHAIN = "fytpp_agnss"

    /** Where the daemon keeps the last reply it took (the body only). */
    const val DAEMON_DATA_FILE = "/data/vendor/unicore/agnss/unicore_agnss"
    const val PROBE_PROP = "ro.lsec.probe_net"
    const val GOOGLE_PROBE_URL = "https://connectivitycheck.gstatic.com/generate_204"
    const val HUAWEI_PROBE_URL = "http://connectivitycheck.platform.hicloud.com/generate_204"
    const val FILE_SERVER_CHAIN = "fytpp_files"

    /** The DUDU File Manager's sharing server; fixed in its code (WebServerManager.portRemoteShare). */
    const val FILE_SERVER_PORT = 4571
    const val BOOT_DIR = "/data/adb/service.d"
    const val BOOT_SCRIPT = "$BOOT_DIR/fytplusplus_privacy.sh"

    /** AID_GPS, in case `id` can't resolve the name. */
    private const val GPS_UID_FALLBACK = 1021

    /** Prints the command that runs resetprop (Magisk, KernelSU or APatch), or nothing. */
    private const val FIND_RESETPROP =
        "fytpp_rp() { for c in resetprop /data/adb/ksu/bin/resetprop /data/adb/ap/bin/resetprop /data/adb/magisk/resetprop; do " +
            "if command -v \"\$c\" >/dev/null 2>&1; then echo \"\$c\"; return; fi; done; " +
            "if command -v magisk >/dev/null 2>&1; then echo 'magisk resetprop'; fi; }"

    /**
     * Sends the daemon's provider connections (TCP port 80 of the gps user; it makes no others)
     * to [port] on 127.0.0.1. Exit code 0 on success.
     */
    fun redirectAdd(port: Int): String = """
        U=${'$'}(id -u gps 2>/dev/null); [ -n "${'$'}U" ] || U=$GPS_UID_FALLBACK
        iptables -w 5 -t nat -N $CHAIN 2>/dev/null
        iptables -w 5 -t nat -F $CHAIN || exit 3
        iptables -w 5 -t nat -A $CHAIN -p tcp --dport 80 -m owner --uid-owner ${'$'}U -j REDIRECT --to-ports $port || exit 4
        iptables -w 5 -t nat -C OUTPUT -j $CHAIN 2>/dev/null || iptables -w 5 -t nat -I OUTPUT -j $CHAIN || exit 5
        exit 0
    """.trimIndent()

    fun redirectRemove(): String = """
        for i in 1 2 3 4; do iptables -w 5 -t nat -D OUTPUT -j $CHAIN 2>/dev/null || break; done
        iptables -w 5 -t nat -F $CHAIN 2>/dev/null
        iptables -w 5 -t nat -X $CHAIN 2>/dev/null
        exit 0
    """.trimIndent()

    /**
     * Refuses connections to the File Manager's server from anywhere but the unit itself, over
     * IPv4 and IPv6. Exit code 0 on success (IPv6 is best effort).
     */
    fun fileServerBlock(): String = """
        iptables -w 5 -N $FILE_SERVER_CHAIN 2>/dev/null
        iptables -w 5 -F $FILE_SERVER_CHAIN || exit 3
        iptables -w 5 -A $FILE_SERVER_CHAIN -p tcp --dport $FILE_SERVER_PORT ! -i lo -j REJECT --reject-with tcp-reset 2>/dev/null || iptables -w 5 -A $FILE_SERVER_CHAIN -p tcp --dport $FILE_SERVER_PORT ! -i lo -j DROP || exit 4
        iptables -w 5 -C INPUT -j $FILE_SERVER_CHAIN 2>/dev/null || iptables -w 5 -I INPUT -j $FILE_SERVER_CHAIN || exit 5
        ip6tables -w 5 -N $FILE_SERVER_CHAIN 2>/dev/null
        ip6tables -w 5 -F $FILE_SERVER_CHAIN 2>/dev/null
        ip6tables -w 5 -A $FILE_SERVER_CHAIN -p tcp --dport $FILE_SERVER_PORT ! -i lo -j REJECT --reject-with tcp-reset 2>/dev/null || ip6tables -w 5 -A $FILE_SERVER_CHAIN -p tcp --dport $FILE_SERVER_PORT ! -i lo -j DROP 2>/dev/null
        ip6tables -w 5 -C INPUT -j $FILE_SERVER_CHAIN 2>/dev/null || ip6tables -w 5 -I INPUT -j $FILE_SERVER_CHAIN 2>/dev/null
        exit 0
    """.trimIndent()

    fun fileServerUnblock(): String = """
        for t in iptables ip6tables; do
          for i in 1 2 3 4; do ${'$'}t -w 5 -D INPUT -j $FILE_SERVER_CHAIN 2>/dev/null || break; done
          ${'$'}t -w 5 -F $FILE_SERVER_CHAIN 2>/dev/null
          ${'$'}t -w 5 -X $FILE_SERVER_CHAIN 2>/dev/null
        done
        exit 0
    """.trimIndent()

    fun daemonStart(): String = "[ -n \"\$(getprop init.svc.$SERVICE)\" ] || exit 0\nstart $SERVICE\n${waitForState("running")}\nexit 0"

    fun daemonStop(): String = "[ -n \"\$(getprop init.svc.$SERVICE)\" ] || exit 0\nstop $SERVICE\n${waitForState("stopped")}\nexit 0"

    /** init starts and stops services in the background: wait (3 s at most) so the status read next is the new one. */
    private fun waitForState(state: String): String =
        "i=0; while [ \"\$(getprop init.svc.$SERVICE)\" != $state ] && [ \$i -lt 15 ]; do sleep 0.2; i=\$((i+1)); done"

    /** Sets (or with null removes) the connectivity check URL. Exit 7 without resetprop. */
    fun probeSet(url: String?): String {
        val action = if (url == null) "--delete $PROBE_PROP" else "-n $PROBE_PROP ${shellQuote(url)}"
        return "$FIND_RESETPROP\nR=\$(fytpp_rp); [ -n \"\$R\" ] || exit 7\n\$R $action"
    }

    /** One line per fact (KEY=value) plus the daemon's recent log lines (LOG=...). */
    fun status(): String = """
        $FIND_RESETPROP
        echo "SVC=${'$'}(getprop init.svc.$SERVICE)"
        echo "PID=${'$'}(pidof $PROCESS)"
        echo "RULE=${'$'}(iptables -w 5 -t nat -S $CHAIN 2>/dev/null | grep -o 'to-ports [0-9]*' | head -n 1)"
        echo "HOOK=${'$'}(iptables -w 5 -t nat -S OUTPUT 2>/dev/null | grep -c $CHAIN)"
        echo "PROBE=${'$'}(getprop $PROBE_PROP)"
        echo "FSRULE=${'$'}(iptables -w 5 -S $FILE_SERVER_CHAIN 2>/dev/null | grep -c 'dport $FILE_SERVER_PORT')"
        echo "FSHOOK=${'$'}(iptables -w 5 -S INPUT 2>/dev/null | grep -c $FILE_SERVER_CHAIN)"
        echo "FSLISTEN=${'$'}( (ss -ltn 2>/dev/null || netstat -ltn 2>/dev/null) | grep -c ':$FILE_SERVER_PORT ')"
        echo "BOOT=${'$'}([ -f $BOOT_SCRIPT ] && echo 1)"
        echo "BOOTDIR=${'$'}([ -d $BOOT_DIR ] && echo 1)"
        echo "RP=${'$'}(fytpp_rp)"
        echo "EPH=${'$'}(stat -c '%Y %s' $DAEMON_DATA_FILE 2>/dev/null)"
        logcat -d -v epoch -s $PROCESS 2>/dev/null | grep -E 'decode end|server send|recv data error|get respCode|contentLen|eph file' | tail -n 40 | sed 's/^/LOG=/'
    """.trimIndent()

    /** The script the root manager runs at every boot, so the choices hold before FYT++ starts. */
    fun bootScript(
        agnssMode: AgnssMode,
        probeMode: ProbeMode,
        port: Int,
        fileServerMode: FileServerMode = FileServerMode.STOCK
    ): String {
        val lines = mutableListOf(
            "#!/system/bin/sh",
            "# FYT++ Privacy: re-applies the choices made in the app at every boot.",
            "# FYT++ deletes this file when everything is back to stock; deleting it by hand is safe too."
        )
        if (probeMode == ProbeMode.GOOGLE) {
            lines += FIND_RESETPROP
            lines += "R=\$(fytpp_rp); [ -n \"\$R\" ] && \$R -n $PROBE_PROP ${shellQuote(GOOGLE_PROBE_URL)}"
        }
        if (fileServerMode == FileServerMode.BLOCK) {
            // In a subshell: its exit must not end the script.
            lines += "("
            lines += fileServerBlock().lines()
            lines += ")"
        }
        when (agnssMode) {
            AgnssMode.STOCK -> Unit
            AgnssMode.OFF -> {
                lines += waitForService()
                lines += "stop $SERVICE"
            }
            AgnssMode.OWN -> if (port > 0) {
                // Until FYT++ runs, the redirect points at a closed port: the daemon's requests stay on the unit.
                lines += redirectAdd(port).lines().filterNot { it.startsWith("exit") }
            }
        }
        return lines.joinToString("\n") + "\n"
    }

    private fun waitForService(): String =
        "i=0; while [ -z \"\$(getprop init.svc.$SERVICE)\" ] && [ \$i -lt 60 ]; do sleep 1; i=\$((i+1)); done"

    fun bootScriptWrite(script: String): String =
        "[ -d $BOOT_DIR ] || exit 8\ncat > $BOOT_SCRIPT.tmp <<'FYTPP_EOF'\n${script}FYTPP_EOF\n" +
            "chmod 755 $BOOT_SCRIPT.tmp && mv -f $BOOT_SCRIPT.tmp $BOOT_SCRIPT"

    fun bootScriptRemove(): String = "rm -f $BOOT_SCRIPT; exit 0"

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}

/** What the device reports, read in one root call. */
data class DeviceStatus(
    /** init's state of the daemon: running, stopped, restarting; empty if there is no such service. */
    val serviceState: String,
    val pid: Int?,
    /** The port the redirect points at, null if the rule is missing. */
    val redirectPort: Int?,
    /** The redirect chain is hooked into OUTPUT. */
    val isRedirectHooked: Boolean,
    /** The connectivity check URL property; empty if unset (the firmware default, Huawei). */
    val probeUrl: String,
    val hasBootScript: Boolean,
    /** The File Manager's server is blocked from the network (IPv4 rule present and hooked). */
    val isFileServerBlocked: Boolean,
    /** The File Manager's server is running right now. */
    val isFileServerListening: Boolean,
    val canUseBootScripts: Boolean,
    /** How to call resetprop, null if there is none. */
    val resetprop: String?,
    val log: List<DaemonLogLine>,
    /** The last reply the daemon took and stored, null if there is none. */
    val storedReply: StoredReply? = null
) {
    val isDaemonRunning: Boolean get() = serviceState == "running" || pid != null
    val serviceExists: Boolean get() = serviceState.isNotEmpty() || pid != null
    val isRedirectActive: Boolean get() = redirectPort != null && isRedirectHooked
    val isGoogleProbe: Boolean get() = probeUrl.contains("gstatic.com") || probeUrl.contains("google.com")

    companion object {
        fun parse(output: String): DeviceStatus {
            val values = HashMap<String, String>()
            val log = ArrayList<DaemonLogLine>()
            for (line in output.lineSequence()) {
                val key = line.substringBefore('=', "")
                if (key.isEmpty()) continue
                val value = line.substringAfter('=')
                if (key == "LOG") DaemonLogLine.parse(value)?.let { log += it } else values[key] = value.trim()
            }
            return DeviceStatus(
                serviceState = values["SVC"].orEmpty(),
                pid = values["PID"]?.split(' ')?.firstOrNull()?.toIntOrNull(),
                redirectPort = values["RULE"]?.substringAfter("to-ports ", "")?.trim()?.toIntOrNull(),
                isRedirectHooked = (values["HOOK"]?.toIntOrNull() ?: 0) > 0,
                probeUrl = values["PROBE"].orEmpty(),
                hasBootScript = values["BOOT"] == "1",
                isFileServerBlocked = (values["FSRULE"]?.toIntOrNull() ?: 0) > 0 && (values["FSHOOK"]?.toIntOrNull() ?: 0) > 0,
                isFileServerListening = (values["FSLISTEN"]?.toIntOrNull() ?: 0) > 0,
                canUseBootScripts = values["BOOTDIR"] == "1",
                resetprop = values["RP"]?.takeIf { it.isNotEmpty() },
                log = log,
                storedReply = values["EPH"]?.let { StoredReply.parse(it) }
            )
        }
    }
}

/** The daemon's data file: outlives the system log, which this firmware overwrites within minutes. */
data class StoredReply(val atMillis: Long, val bytes: Int) {
    companion object {
        /** Parses `stat -c '%Y %s'`. */
        fun parse(value: String): StoredReply? {
            val parts = value.trim().split(' ')
            if (parts.size != 2) return null
            return StoredReply((parts[0].toLongOrNull() ?: return null) * 1000, parts[1].toIntOrNull() ?: return null)
        }
    }
}

/** One line of the daemon's log (`logcat -v epoch`). */
data class DaemonLogLine(val atMillis: Long, val text: String) {
    /** The daemon took a reply and passed it on to the GNSS chip. */
    val isSuccess: Boolean get() = text.contains("decode end") || text.contains("server send")
    val isFailure: Boolean get() = text.contains("recv data error") || text.contains("Error!")

    companion object {
        private val LINE = Regex("^\\s*(\\d+)\\.(\\d{3})\\s+\\d+\\s+\\d+\\s+\\w\\s+[^:]+:\\s?(.*)$")

        fun parse(line: String): DaemonLogLine? {
            val match = LINE.find(line) ?: return null
            val (seconds, millis, text) = match.destructured
            return DaemonLogLine(seconds.toLong() * 1000 + millis.toLong(), text.trim())
        }
    }
}
