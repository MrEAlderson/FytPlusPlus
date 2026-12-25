package de.marcely.fytplusplus.ui.features.easyroot

import android.util.Base64
import de.marcely.fytplusplus.shell.CommandResult
import java.util.UUID

/**
 * The stock-boot backups of [EasyRoot], and the writing of boot images.
 *
 * - A backup counts only with the details saved next to it: the firmware it is from and its checksum. One
 *   from another firmware is the usual cause of a bootloop, so it is never offered, and neither are files
 *   without details (from older versions of FYT++, or put there by someone else).
 * - Writing is done by `bootflash.sh`, detached from the app; see there.
 *
 * @param shell runs a command in the unit's adb shell, with a timeout in milliseconds
 */
internal class BootImages(private val shell: (String, Long) -> CommandResult) {

    /** The build ID is the same for several DUDU versions; only both of these together tell them apart. */
    data class Firmware(val fingerprint: String, val fota: String) {
        val isKnown: Boolean get() = fingerprint.isNotBlank()

        /** Must match `cur_build` in otaguard.sh. */
        val stamp: String get() = "$fingerprint|$fota"
    }

    data class Backup(val path: String, val firmware: Firmware, val size: Long, val sha256: String)

    enum class FlashKind { ROOT, RESTORE }

    enum class FlashState { RUNNING, REFUSED, DONE, REVERTED, DAMAGED }

    /** The last write since the unit was started. */
    data class Flash(val id: String, val kind: FlashKind, val state: FlashState, val detail: String = "")

    // region backups

    fun firmware(): Firmware = Firmware(prop("ro.build.fingerprint"), prop("ro.fota.version"))

    /** The backups of the running firmware. Their content is only proven by [isIntact]. */
    fun backups(): List<Backup> {
        val current = firmware()
        if (!current.isKnown) return emptyList()
        val out = run("for m in $BACKUP_DIR/*.meta; do [ -f \"\$m\" ] && echo \"meta=\$m\" && cat \"\$m\"; done; true", READ_TIMEOUT_MS)
        return parseBackups(out.stdout).filter { it.firmware == current }
    }

    /** Reads the whole file, so it takes a moment. */
    fun isIntact(backup: Backup): Boolean = sha256(backup.path) == backup.sha256

    fun intactBackup(): Backup? = backups().firstOrNull(::isIntact)

    /**
     * Keeps [image] as the stock boot of the running firmware. The caller made sure that it is stock.
     * Needs root.
     *
     * @return null if it couldn't be stored completely; earlier backups are untouched either way
     */
    fun saveBackup(image: String, sha256: String, name: String): Backup? {
        val firmware = firmware()
        if (!firmware.isKnown) return null
        // The same image again, after an earlier attempt.
        backups().firstOrNull { it.sha256 == sha256 && isIntact(it) }?.let { return it }

        val size = run("stat -c %s \"$image\"", READ_TIMEOUT_MS).stdout.trim().toLongOrNull() ?: return null
        val path = "$BACKUP_DIR/$name.img"
        val copied = run("mkdir -p $BACKUP_DIR && chmod 0755 $BACKUP_DIR && cp \"$image\" \"$path\" && chmod 0644 \"$path\" && sync", IO_TIMEOUT_MS)
        val backup = Backup(path, firmware, size, sha256)
        // The details last: without them the file doesn't count.
        if (!copied.isSuccess || !isIntact(backup) || !put(details(backup).toByteArray(), "$BACKUP_DIR/$name.meta")) {
            run("rm -f \"$path\" \"$BACKUP_DIR/$name.meta\"", READ_TIMEOUT_MS)
            return null
        }
        return backup
    }

    /** The checksum of a file, or of the first [bytes] of a partition; null if it can't be read. */
    fun sha256(path: String, bytes: Long? = null): String? {
        val cmd = if (bytes == null) "sha256sum \"$path\"" else "head -c $bytes \"$path\" | sha256sum"
        val result = run(cmd, IO_TIMEOUT_MS)
        return result.stdout.trim().substringBefore(' ').takeIf { result.isSuccess && SHA256.matches(it) }
    }

    /**
     * Whether [image] is a boot image nobody has changed, as Magisk's own tool sees it. [tools] is the folder
     * with `magiskboot`.
     */
    fun isStock(image: String, tools: String): Boolean {
        val dir = "$tools/check"
        // `cpio test` answers 0 for stock, 1 for patched by Magisk and 2 for patched by something else.
        val result = run(
            "rm -rf $dir; mkdir -p $dir && cd $dir && ../magiskboot unpack \"$image\" >/dev/null 2>&1 && " +
                "[ -f ramdisk.cpio ] && ../magiskboot cpio ramdisk.cpio test >/dev/null 2>&1",
            IO_TIMEOUT_MS
        )
        run("rm -rf $dir", READ_TIMEOUT_MS)
        return result.isSuccess
    }

    // endregion

    // region flashing

    /** What became of the last write since the unit was started, whichever process of the app began it. */
    fun lastFlash(): Flash? = parseFlash(readFlash().stdout)

    private fun readFlash(): CommandResult =
        run(
            // The process first: if it is gone, the status read after that is its last one.
            isAliveCommand("$FLASH_DIR/status", "bootflash") + "; " +
                "echo \"now=\$(cat /proc/sys/kernel/random/boot_id)\"; cat $FLASH_DIR/status 2>/dev/null; true",
            READ_TIMEOUT_MS
        )

    /**
     * Writes [image] to [device] and waits for the outcome. [stock] is put back if it doesn't arrive intact.
     * Needs root.
     *
     * @param script the content of bootflash.sh
     * @return [FlashState.RUNNING] if it still wasn't finished after a few minutes
     */
    fun flash(script: ByteArray, kind: FlashKind, image: String, sha256: String, device: String, stock: Backup): Flash {
        lastFlash()?.takeIf { it.state == FlashState.RUNNING }?.let { return it }
        val id = UUID.randomUUID().toString().take(8)
        // A name of its own: a script that is still running must not be changed.
        val file = "$FLASH_DIR/bootflash_$id.sh"
        val isReady = run("mkdir -p $FLASH_DIR && chmod 0755 $FLASH_DIR && rm -f $FLASH_DIR/bootflash_*.sh", READ_TIMEOUT_MS).isSuccess
        if (!isReady || !put(script, file)) return Flash(id, kind, FlashState.REFUSED, "couldn't store the script")

        // Only returns once the script has reported in: until setsid ran, it would go down with this connection.
        val started = run(
            "setsid sh $file $id $kind \"$image\" $sha256 \"$device\" \"${stock.path}\" ${stock.sha256} </dev/null >/dev/null 2>&1 &\n" +
                "i=0; while [ \$i -lt 100 ]; do grep -q '^id=$id\$' $FLASH_DIR/status 2>/dev/null && echo started && break; sleep 0.1; i=\$((i+1)); done",
            READ_TIMEOUT_MS
        )
        val flash = awaitFlash()
        return when {
            flash != null && (flash.id == id || flash.state == FlashState.RUNNING) -> flash
            started.stdout.contains("started") -> Flash(id, kind, FlashState.RUNNING)
            else -> Flash(id, kind, FlashState.REFUSED, "the script didn't start")
        }
    }

    /** Waits for a running write, also while adb is away for a moment. Giving up doesn't stop it. */
    fun awaitFlash(timeoutMs: Long = WATCH_TIMEOUT_MS, pollMs: Long = 1_000L): Flash? {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (true) {
            val answer = readFlash()
            val flash = parseFlash(answer.stdout)
            val isOver = answer.isSuccess && flash?.state != FlashState.RUNNING
            if (isOver || System.nanoTime() > deadline) return flash
            Thread.sleep(pollMs)
        }
    }

    // endregion

    /** Writes a file on the unit, all or nothing. Base64 on the wire, so any content is safe. */
    fun put(bytes: ByteArray, path: String, mode: String = "0644"): Boolean {
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        return run("echo '$b64' | base64 -d > \"$path.new\" && chmod $mode \"$path.new\" && mv -f \"$path.new\" \"$path\"", READ_TIMEOUT_MS).isSuccess
    }

    private fun run(cmd: String, timeoutMs: Long): CommandResult = shell(cmd, timeoutMs)

    private fun prop(key: String): String = run("getprop $key", READ_TIMEOUT_MS).stdout.trim()

    companion object {
        /** Not on /sdcard, where any app with storage access could change what is flashed as root later. */
        const val BACKUP_DIR = "/data/local/tmp/fytplusplus_backup"
        const val FLASH_DIR = "/data/local/tmp/fytplusplus_flash"

        /** Held by `bootflash.sh` while it writes. Must match it. */
        const val LOCK_FILE = "$FLASH_DIR/flash.lock"

        private const val READ_TIMEOUT_MS = 20_000L
        private const val IO_TIMEOUT_MS = 90_000L
        private const val WATCH_TIMEOUT_MS = 5 * 60_000L
        private val SHA256 = Regex("[0-9a-f]{64}")

        /**
         * Prints `alive=1` if the process noted in [status] still exists and is the script [name]: after a
         * while its ID can belong to something else. If that can't be read it counts as alive, as a running
         * write must never look like one that was interrupted.
         */
        fun isAliveCommand(status: String, name: String): String =
            "p=\$(sed -n 's/^pid=//p' $status 2>/dev/null); if [ -n \"\$p\" ]; then " +
                "c=\$(cat \"/proc/\$p/cmdline\" 2>/dev/null | tr '\\0' ' '; [ -r \"/proc/\$p/cmdline\" ] || echo $name); " +
                "[ -d \"/proc/\$p\" ] && case \"\$c\" in *$name*) echo alive=1 ;; esac; fi"

        fun details(backup: Backup): String =
            "fingerprint=${backup.firmware.fingerprint}\nfota=${backup.firmware.fota}\nsize=${backup.size}\nsha256=${backup.sha256}\n"

        /** [text] is the files with the details, each after a line `meta=<its path>`. Incomplete ones are left out. */
        fun parseBackups(text: String): List<Backup> {
            val files = mutableListOf<MutableMap<String, String>>()
            text.lineSequence().forEach { line ->
                val key = line.substringBefore('=', "").trim()
                val value = line.substringAfter('=', "").trim()
                if (key == "meta") files += mutableMapOf()
                if (key.isNotEmpty()) files.lastOrNull()?.put(key, value)
            }
            return files.mapNotNull { file ->
                Backup(
                    path = file["meta"]?.takeIf { it.endsWith(".meta") }?.let { it.removeSuffix(".meta") + ".img" } ?: return@mapNotNull null,
                    firmware = Firmware(file["fingerprint"].orEmpty(), file["fota"].orEmpty()).takeIf { it.isKnown } ?: return@mapNotNull null,
                    size = file["size"]?.toLongOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null,
                    sha256 = file["sha256"]?.takeIf(SHA256::matches) ?: return@mapNotNull null
                )
            }
        }

        /** [text] is the status file, `now=<boot ID>`, and `alive=1` if the process still exists. */
        fun parseFlash(text: String): Flash? {
            val values = text.lineSequence().filter { '=' in it }.associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
            // After a reboot it says nothing about the unit any more.
            if (values["boot"].isNullOrEmpty() || values["boot"] != values["now"]) return null
            val state = when (values["state"]) {
                // Interrupted: how far it came is unknown.
                "running" -> if (values["alive"] == "1") FlashState.RUNNING else FlashState.DAMAGED
                "refused" -> FlashState.REFUSED
                "done" -> FlashState.DONE
                "reverted" -> FlashState.REVERTED
                "damaged" -> FlashState.DAMAGED
                else -> return null
            }
            val kind = FlashKind.entries.firstOrNull { it.name == values["kind"] } ?: return null
            return Flash(values["id"].orEmpty(), kind, state, values["detail"].orEmpty())
        }
    }
}
