package de.marcely.fytplusplus.ui.features.easyroot

import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.shell.CommandResult
import de.marcely.fytplusplus.util.str

/**
 * The Magisk module that keeps dudu's in-app updater from failing on, or bootlooping, a rooted unit. What it
 * does and why is in `otaguard.sh`. This installs and removes it, and tells whether it really runs.
 *
 * @param shell runs a command in the unit's adb shell, with a timeout in milliseconds
 */
internal class BootloopGuard(private val images: BootImages, private val shell: (String, Long) -> CommandResult) {

    enum class State {
        /** Not installed, or switched itself off because it doesn't fit the firmware. */
        OFF,

        /** Installed since the unit was started; Magisk starts it at the next reboot. */
        PENDING,

        /** Installed, but it didn't start this time (or not yet), for example because Magisk isn't set up. */
        NOT_RUNNING,
        RUNNING
    }

    /** Works without root. */
    fun state(): State = parseState(
        run(
            BootImages.isAliveCommand("$GUARD_DIR/status", "otaguard") + "; " +
                "echo \"now=\$(cat /proc/sys/kernel/random/boot_id)\"; cat $GUARD_DIR/status 2>/dev/null; true",
            TIMEOUT_MS
        ).stdout
    )

    /**
     * Needs root. Replaces an earlier version of the module, also a running one.
     *
     * @param asset reads a file from the assets
     * @return what went wrong, or null
     */
    fun install(asset: (String) -> ByteArray): String? {
        writingProblem()?.let { return it }
        val backup = images.intactBackup() ?: return str(R.string.easy_root_bootloop_no_backup)
        // Without its own setup done, Magisk starts no modules at all.
        if (!run("[ -e $MAGISK_BUSYBOX ]", TIMEOUT_MS).isSuccess) return str(R.string.easy_root_bootloop_magisk_setup)

        val problem = when (delete()) {
            Deletion.BUSY -> return str(R.string.easy_root_flash_running)
            Deletion.FAILED -> "module dir"
            Deletion.DONE -> write(backup, asset)
        }
        if (problem == null) return null
        delete()
        return str(R.string.easy_root_bootloop_failed, problem)
    }

    private fun write(backup: BootImages.Backup, asset: (String) -> ByteArray): String? {
        if (!run("mkdir -p $MODULE_DIR", TIMEOUT_MS).isSuccess) return "module dir"
        val isWritten = images.put(asset("otaguard/service.sh"), "$MODULE_DIR/service.sh", "0755") &&
            images.put(asset("otaguard/otaguard.sh"), "$MODULE_DIR/otaguard.sh", "0755") &&
            images.put(asset("otaguard/uninstall.sh"), "$MODULE_DIR/uninstall.sh", "0755") &&
            images.put(asset("easyroot/bootflash.sh"), "$MODULE_DIR/bootflash.sh", "0755") &&
            // The firmware noted when it was backed up, not simply the one running now.
            images.put(backup.firmware.stamp.toByteArray(), "$MODULE_DIR/stock_build") &&
            images.put(backup.sha256.toByteArray(), "$MODULE_DIR/stock_sha256")
        if (!isWritten) return "write"
        run("cp \"${backup.path}\" $MODULE_DIR/stock_boot.img", COPY_TIMEOUT_MS)
        if (images.sha256("$MODULE_DIR/stock_boot.img") != backup.sha256) return "stock image"
        if (!images.put(asset("otaguard/module.prop"), "$MODULE_DIR/module.prop")) return "write"

        val isNoted = run(
            "mkdir -p $GUARD_DIR && chmod 0755 $GUARD_DIR && " +
                "printf 'boot=%s\\nstate=installed\\n' \"\$(cat /proc/sys/kernel/random/boot_id)\" > $GUARD_DIR/status && " +
                "chmod 0644 $GUARD_DIR/status && sync",
            TIMEOUT_MS
        ).isSuccess
        return if (isNoted) null else "status"
    }

    /**
     * Needs root.
     *
     * @return what went wrong, or null
     */
    fun remove(): String? = writingProblem() ?: when (delete()) {
        Deletion.BUSY -> str(R.string.easy_root_flash_running)
        Deletion.FAILED -> str(R.string.easy_root_bootloop_off_failed, "module dir")
        Deletion.DONE -> null
    }

    /** Known without touching anything. A write can still begin after this, see [delete]. */
    private fun writingProblem(): String? =
        if (images.lastFlash()?.state == BootImages.FlashState.RUNNING) str(R.string.easy_root_flash_running) else null

    private enum class Deletion {
        /** Nothing is left. */
        DONE,

        /** Nothing was touched, as boot is being written. */
        BUSY,
        FAILED
    }

    /** Stops the watcher and deletes everything of it. */
    private fun delete(): Deletion {
        // Files first, so that nothing can start it again. Magisk doesn't mind: the module mounts nothing.
        // With the lock of bootflash.sh: the watcher writes boot from these files, so they must not go away
        // meanwhile, and once they are gone it can't begin.
        val files = run(
            "mkdir -p ${BootImages.FLASH_DIR} && chmod 0755 ${BootImages.FLASH_DIR}; " +
                "( flock -n 9 || exit $BUSY_EXIT; rm -rf $MODULE_DIR $GUARD_DIR; rm -f $OLD_MARKER ) 9>${BootImages.LOCK_FILE}",
            TIMEOUT_MS
        )
        if (files.exitCode == BUSY_EXIT) return Deletion.BUSY
        // Each on its own and with the brackets: pkill -f also matches the shell it is run from, which would
        // then be gone before the next command.
        run("pkill -f '$WATCHER'", TIMEOUT_MS)
        run("pkill -f '$LISTENER'", TIMEOUT_MS)
        // In case it was stopped while it had the updater paused.
        run("kill -CONT \$(pidof update_engine) 2>/dev/null", TIMEOUT_MS)
        val areFilesGone = run("[ ! -e $MODULE_DIR ] && [ ! -e $GUARD_DIR ]", TIMEOUT_MS).isSuccess
        val isStopped = run("pgrep -f '$WATCHER'", TIMEOUT_MS).let { it.exitCode == 1 && it.stdout.isBlank() }
        return if (areFilesGone && isStopped) Deletion.DONE else Deletion.FAILED
    }

    private fun run(cmd: String, timeoutMs: Long): CommandResult = shell(cmd, timeoutMs)

    companion object {
        const val MODULE_DIR = "/data/adb/modules/fytplusplus_otaguard"

        /** Must match otaguard.sh. */
        const val GUARD_DIR = "/data/local/tmp/fytplusplus_guard"

        /** Module version 1 was seen as active as long as this existed, whether it ran or not. */
        private const val OLD_MARKER = "/sdcard/FytPlusPlus/otaguard_active"

        /** Part of Magisk's environment, which its app sets up when it is first opened. */
        private const val MAGISK_BUSYBOX = "/data/adb/magisk/busybox"

        private const val WATCHER = "otaguard[.]sh"
        private const val LISTENER = "[i]notifyd - /data/misc/update_engine"
        private const val BUSY_EXIT = 75
        private const val TIMEOUT_MS = 20_000L
        private const val COPY_TIMEOUT_MS = 90_000L

        /** [text] is the status file, `now=<boot ID>`, and `alive=1` if the process still exists. */
        fun parseState(text: String): State {
            val values = text.lineSequence().filter { '=' in it }.associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
            val state = values["state"] ?: return State.OFF
            val isThisBoot = !values["boot"].isNullOrEmpty() && values["boot"] == values["now"]
            return when {
                // What it said before the reboot only tells that it is installed.
                !isThisBoot -> State.NOT_RUNNING
                state == "installed" -> State.PENDING
                state == "armed" && values["alive"] == "1" -> State.RUNNING
                state == "armed" -> State.NOT_RUNNING
                else -> State.OFF
            }
        }
    }
}
