package de.marcely.fytplusplus.ui.features.easyroot

import android.content.Context
import android.content.pm.PackageManager
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.shell.AdbImpl
import de.marcely.fytplusplus.util.str
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipInputStream
import javax.net.ssl.HttpsURLConnection

/**
 * One-button Magisk root for FYT head units, done entirely on the unit (no PC).
 *
 * How it stays safe:
 * - It patches the unit's **current** boot image, read straight off the partition, so the patch always
 *   matches the installed firmware. A boot image from the wrong firmware version is the usual cause of a
 *   root bootloop, and that can't happen here.
 * - The stock boot image is backed up *before* anything is written: only if Magisk's own tool finds it
 *   unmodified, compared with the partition by checksum, and marked with the firmware it is from. Without
 *   such a backup nothing is flashed. [restore] writes it back, but never one of another firmware.
 * - Writing runs on its own on the unit, so it is finished even if this app is stopped. What was written is
 *   read back and compared; if it didn't arrive intact, the stock image is put back. See [BootImages].
 * - Only the active slot is touched. The other slot is no safety net, though: as far as is known, the
 *   bootloader keeps choosing a slot that has once started successfully, whatever its boot image is like now.
 *   A unit that doesn't start needs the full firmware from a USB stick, which the user is asked to have ready.
 * - The root shell it needs comes from `adb root` (the unit is debuggable), which writes nothing and is
 *   undone by a reboot. If it can't get that shell, it stops before touching any partition.
 *
 * Everything runs through the unit's own adb daemon on 127.0.0.1:5555 (the same channel as the ADB access
 * mode). The firmware exposes it because it is debuggable with `ro.adb.secure=0`; [checkRootability] verifies
 * that, and much more, before the install is allowed to start.
 *
 * Magisk itself is not shipped with the app: it is downloaded from its official releases over HTTPS at
 * install time, always in the one version this was tested with ([MAGISK_URL]). Which files the patcher needs
 * changes between versions. It is only used if it is exactly that file and signed by the real Magisk key. The
 * unit needs internet the first time it is rooted; the verified copy is then kept for later retries.
 */
object EasyRoot {
    /** When changing the version, compare [MAGISK_TOOLS] with what its boot_patch.sh uses, and try it. */
    private const val MAGISK_VERSION = "30.6"
    private const val MAGISK_URL = "https://github.com/topjohnwu/Magisk/releases/download/v$MAGISK_VERSION/Magisk-v$MAGISK_VERSION.apk"
    private const val MAGISK_SHA256 = "f1ffc3c9a5614c251ba6bada308163acc3c3d844cf01d33f55a8bc151adc34ce"

    /** What boot_patch.sh needs next to it, by where it is in the APK. */
    private val MAGISK_TOOLS = mapOf(
        "lib/arm64-v8a/libmagiskboot.so" to "magiskboot",
        "lib/arm64-v8a/libmagiskinit.so" to "magiskinit",
        "lib/arm64-v8a/libmagisk.so" to "magisk",
        "lib/arm64-v8a/libinit-ld.so" to "init-ld",
        "assets/boot_patch.sh" to "boot_patch.sh",
        "assets/util_functions.sh" to "util_functions.sh",
        "assets/stub.apk" to "stub.apk"
    )

    /** The signing certificate (SHA-256 of the DER cert) of the official Magisk app, CN=John Wu. A download
     *  whose signer doesn't match this is never used. */
    private const val MAGISK_CERT_SHA256 = "b4cb83b4dad99f997dbe872f013aa16c14eec41d167021f371f7e1330f273ee6"

    private const val MAGISK_PACKAGE = "com.topjohnwu.magisk"

    /** Where the verified Magisk download is kept (in app storage). */
    private const val MAGISK_FILE = "magisk-downloaded.apk"

    /** The only platform this was made for and tested with. Others may start differently, see [isSupported]. */
    private const val SUPPORTED_HARDWARE = "uis7870"
    private const val SUPPORTED_SDK = "33"

    /** Scratch space on the unit. The backups that are used are in [BootImages.BACKUP_DIR]. */
    private const val WORK = "/data/local/tmp/fytplusplus_root"

    /** A copy of the backup for the user to take off the unit. Never flashed from here. */
    private const val SDCARD_BACKUP_DIR = "/sdcard/FytPlusPlus"

    /** The first 8 bytes of every Android boot image. A read-back that doesn't start with it is rejected. */
    private const val BOOT_MAGIC = "ANDROID!"

    private const val SHELL_TIMEOUT_MS = 20_000L
    private const val DD_TIMEOUT_MS = 90_000L
    private const val PATCH_TIMEOUT_MS = 180_000L
    private const val INSTALL_TIMEOUT_MS = 180_000L
    private const val NET_TIMEOUT_MS = 20_000

    /** The unit's own adb daemon. A fresh connection per command, so it follows adbd across an `adb root`. */
    private val adb = AdbImpl("127.0.0.1", 5555)

    private val images = BootImages(::sh)
    private val guard = BootloopGuard(images, ::sh)

    enum class RootState { UNKNOWN, NOT_ROOTED, ROOTED }

    /**
     * Whether the unit is protected against the in-app updater bootlooping it (see [BootloopGuard]).
     * [NOT_ROOTED] and [UNKNOWN] are shown small, since protection only applies once rooted.
     */
    enum class BootloopProtection { UNKNOWN, NOT_ROOTED, INACTIVE, PENDING, NOT_RUNNING, ACTIVE }

    data class RootStatus(val state: RootState, val magiskVersion: String? = null)

    /** One requirement for rooting and whether this unit meets it. */
    data class RootCheck(val label: String, val passed: Boolean, val detail: String? = null)

    data class Rootability(
        val checks: List<RootCheck>,
        val canRoot: Boolean,
        /** The first thing standing in the way, phrased for the user; null when [canRoot]. */
        val blocker: String?,
        val slotSuffix: String? = null,
        val bootDevice: String? = null
    )

    data class InstallOutcome(val backupPath: String, val magiskAppInstalled: Boolean)

    // region reads

    private fun sh(cmd: String, timeoutMs: Long = SHELL_TIMEOUT_MS) = adb.execute(cmd, timeoutMs = timeoutMs)

    private fun prop(key: String): String = sh("getprop $key").stdout.trim()

    private fun isReachable(): Boolean = sh("echo RB_OK").let { it.isSuccess && it.stdout.contains("RB_OK") }

    private fun exists(path: String): Boolean = sh("[ -e \"$path\" ] && echo Y").stdout.contains("Y")

    /** True if the file at [path] begins with the Android boot-image magic. */
    private fun isBootImage(path: String): Boolean = sh("head -c 8 \"$path\" 2>/dev/null").stdout.trim() == BOOT_MAGIC

    /** The current root state, read without ever bringing up a su prompt. */
    fun detectStatus(): RootStatus {
        if (!isReachable()) return RootStatus(RootState.UNKNOWN)
        val magisk = sh("magisk -c 2>/dev/null")
        if (magisk.isSuccess && magisk.stdout.isNotBlank()) {
            return RootStatus(RootState.ROOTED, magisk.stdout.trim().substringBefore(':').ifBlank { null })
        }
        if (exists("/data/adb/magisk")) return RootStatus(RootState.ROOTED)
        if (sh("su -c id -u 2>/dev/null").stdout.trim() == "0") return RootStatus(RootState.ROOTED)
        return RootStatus(RootState.NOT_ROOTED)
    }

    /**
     * Bootloop protection for the given root [status], ready to show at the top of the page. Reads only.
     * Protection only means anything once rooted, so anything short of [RootState.ROOTED] is reported as
     * [BootloopProtection.NOT_ROOTED]/[BootloopProtection.UNKNOWN] (shown small).
     */
    fun bootloopProtection(status: RootState): BootloopProtection = when (status) {
        RootState.UNKNOWN -> BootloopProtection.UNKNOWN
        RootState.NOT_ROOTED -> BootloopProtection.NOT_ROOTED
        RootState.ROOTED -> when (guard.state()) {
            BootloopGuard.State.OFF -> BootloopProtection.INACTIVE
            BootloopGuard.State.PENDING -> BootloopProtection.PENDING
            BootloopGuard.State.NOT_RUNNING -> BootloopProtection.NOT_RUNNING
            BootloopGuard.State.RUNNING -> BootloopProtection.ACTIVE
        }
    }

    /** A stock-boot backup of the running firmware, or null. Shown so [restore] can be offered. */
    fun findBackup(): String? = images.backups().firstOrNull()?.path

    /** What became of the last boot image written since the unit was started. */
    internal fun lastFlash(): BootImages.Flash? = images.lastFlash()

    /** Waits for a boot image that is still being written, for example by an earlier process of the app. */
    internal fun awaitFlash(): BootImages.Flash? = images.awaitFlash()

    /** Null if [flash] put the wanted image in place, otherwise what to tell the user. */
    internal fun flashProblem(flash: BootImages.Flash): String? = when (flash.state) {
        BootImages.FlashState.DONE -> null
        BootImages.FlashState.RUNNING -> str(R.string.easy_root_flash_running)
        BootImages.FlashState.REFUSED -> str(R.string.easy_root_flash_refused, flash.detail)
        BootImages.FlashState.REVERTED -> str(R.string.easy_root_flash_reverted)
        BootImages.FlashState.DAMAGED -> str(R.string.easy_root_flash_damaged)
    }

    /** Why the unit must not be restarted after [flash], for the user; null if it may be. */
    internal fun rebootProblem(flash: BootImages.Flash?): String? = when (flash?.state) {
        BootImages.FlashState.RUNNING, BootImages.FlashState.DAMAGED -> flashProblem(flash)
        else -> null
    }

    fun isMagiskAppInstalled(): Boolean = sh("pm path $MAGISK_PACKAGE").stdout.contains("package:")

    private fun flash(context: Context, kind: BootImages.FlashKind, image: String, sha256: String, device: String, stock: BootImages.Backup): BootImages.Flash =
        images.flash(asset(context, "easyroot/bootflash.sh"), kind, image, sha256, device, stock)

    /**
     * Whether rooting is known to be safe on this platform. Older Android versions stop a detached write when
     * adbd restarts, newer ones may boot from other partitions, and other units may insist on a signed boot
     * image. A value that couldn't be read is empty, and so not supported.
     *
     * @param hardware `ro.hardware`; `ro.board.platform` names another chip (ums9620) on the UIS7870
     */
    internal fun isSupported(hardware: String, sdk: String): Boolean =
        hardware.startsWith(SUPPORTED_HARDWARE, ignoreCase = true) && sdk == SUPPORTED_SDK

    /**
     * Reads everything that decides whether rooting this unit is safe. Only reads; changes nothing. The
     * install refuses to start unless [Rootability.canRoot] is true, which is the main guard against trying
     * this on a unit it isn't meant for.
     */
    fun checkRootability(): Rootability {
        val checks = ArrayList<RootCheck>()

        val reachable = isReachable()
        checks += RootCheck(str(R.string.easy_root_developer_adb_reachable), reachable, if (reachable) "127.0.0.1:5555" else str(R.string.easy_root_no_answer_127_0_0))
        if (!reachable) {
            return Rootability(
                checks, canRoot = false,
                blocker = str(R.string.easy_root_cant_reach_units_adb_open)
            )
        }

        val isFyt = exists("/odm/app/fyt.prop")
        checks += RootCheck(str(R.string.easy_root_fyt_head_unit), isFyt, "/odm/app/fyt.prop")

        val hardware = prop("ro.hardware")
        val sdk = prop("ro.build.version.sdk")
        val supported = isSupported(hardware, sdk)
        checks += RootCheck(
            str(R.string.easy_root_supported_platform), supported,
            "ro.hardware=${hardware.ifEmpty { "(unset)" }}, ro.build.version.sdk=${sdk.ifEmpty { "(unset)" }}"
        )

        val secureBoot = prop("ro.secure_boot.state")
        val secureBootOk = secureBoot == "0"
        checks += RootCheck(str(R.string.easy_root_secure_boot_relaxed), secureBootOk, "ro.secure_boot.state=${secureBoot.ifEmpty { "(unset)" }}")

        val debuggableRaw = prop("ro.debuggable")
        val debuggable = debuggableRaw == "1"
        checks += RootCheck(str(R.string.easy_root_adb_root_allowed), debuggable, "ro.debuggable=${debuggableRaw.ifEmpty { "(unset)" }}")

        val adbSecure = prop("ro.adb.secure")
        val adbSecureOk = adbSecure == "0"
        checks += RootCheck(str(R.string.easy_root_unsigned_adb_allowed), adbSecureOk, "ro.adb.secure=${adbSecure.ifEmpty { "(unset)" }}")

        // A supported unit sets all of them, so an empty one is a failed read and says nothing.
        val unread = listOf("ro.secure_boot.state" to secureBoot, "ro.debuggable" to debuggableRaw, "ro.adb.secure" to adbSecure)
            .firstOrNull { (_, value) -> value.isEmpty() }?.first

        val slot = prop("ro.boot.slot_suffix")
        val bootDevice = "/dev/block/by-name/boot$slot"
        val bootOk = exists(bootDevice)
        checks += RootCheck(str(R.string.easy_root_boot_partition_found), bootOk, bootDevice)

        val status = detectStatus()
        val notRooted = status.state != RootState.ROOTED
        checks += RootCheck(str(R.string.common_not_rooted_yet), notRooted, if (notRooted) null else str(R.string.easy_root_magisk_already_installed))

        // A patched boot only shows as root after the reboot. Until then the boot partition isn't stock.
        val flashBlocker = images.lastFlash()?.let { flash ->
            when (flash.state) {
                BootImages.FlashState.DONE -> str(R.string.easy_root_almost_done_reboot_finish)
                BootImages.FlashState.RUNNING, BootImages.FlashState.DAMAGED -> flashProblem(flash)
                BootImages.FlashState.REFUSED, BootImages.FlashState.REVERTED -> null
            }
        }

        val canRoot = isFyt && supported && secureBootOk && debuggable && adbSecureOk && bootOk && notRooted && flashBlocker == null
        val blocker = when {
            !isFyt -> str(R.string.easy_root_this_doesnt_look_like_fyt)
            !supported -> str(
                R.string.easy_root_platform_not_supported,
                hardware.ifEmpty { "?" }, prop("ro.build.version.release").ifEmpty { "?" }
            )
            unread != null -> str(R.string.easy_root_couldnt_read_value, unread)
            !secureBootOk -> str(R.string.easy_root_secure_boot_ro_secure_boot, secureBoot)
            !debuggable -> str(R.string.easy_root_unit_isnt_debuggable_ro_debuggable, debuggableRaw)
            !adbSecureOk -> str(R.string.easy_root_adb_requires_signed_keys_here)
            !bootOk -> str(R.string.easy_root_couldnt_find_boot_partition_at, bootDevice)
            !notRooted -> str(R.string.easy_root_this_unit_already_rooted_nothing)
            else -> flashBlocker
        }
        return Rootability(checks, canRoot, blocker, slot, bootDevice)
    }

    // endregion

    // region install

    /**
     * Installs Magisk permanently. Reports progress through [onStep] (a short label) and [log] (detail). On
     * failure it returns a [Result] whose message is safe to show; nothing was flashed unless it says so.
     */
    fun install(context: Context, onStep: (String) -> Unit, log: (String) -> Unit): Result<InstallOutcome> {
        onStep(str(R.string.common_checking_unit))
        val ra = checkRootability()
        if (!ra.canRoot) return Result.failure(IllegalStateException(ra.blocker ?: str(R.string.easy_root_this_unit_cant_be_rooted)))
        val bootDevice = ra.bootDevice ?: return Result.failure(IllegalStateException(str(R.string.easy_root_no_boot_partition)))

        // Done first, while nothing has been touched yet: if the unit is offline this fails harmlessly.
        onStep(str(R.string.easy_root_downloading_magisk))
        val magiskApk = try {
            obtainMagisk(context, log)
        } catch (e: Exception) {
            return Result.failure(
                IllegalStateException(
                    str(R.string.easy_root_couldnt_get_magisk_connect_unit, e.message)
                )
            )
        }

        onStep(str(R.string.easy_root_switching_adb_root))
        val rr = adb.restartAsRoot()
        log("adb root: ${rr.stdout.ifBlank { rr.stderr }.ifBlank { "(no reply)" }}")
        if (!awaitRootShell()) {
            return Result.failure(IllegalStateException(str(R.string.easy_root_couldnt_get_root_shell_over)))
        }

        val tag = sanitize(prop("ro.build.display.id").ifBlank { prop("ro.build.id") }.ifBlank { "boot" })
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val backupName = "stock_boot_${tag}_$stamp"

        onStep(str(R.string.easy_root_reading_current_boot_image))
        sh("rm -rf $WORK; mkdir -p $WORK")
        val dump = sh("dd if=$bootDevice of=$WORK/boot.img", DD_TIMEOUT_MS)
        val size = sh("blockdev --getsize64 $bootDevice").stdout.trim().toLongOrNull()
        val stockSha = images.sha256("$WORK/boot.img")
        // The checksum of the partition itself: a full storage leaves a file that is cut off.
        if (!dump.isSuccess || !isBootImage("$WORK/boot.img") || size == null || stockSha == null || stockSha != images.sha256(bootDevice, size)) {
            sh("rm -rf $WORK")
            return Result.failure(IllegalStateException(str(R.string.easy_root_couldnt_read_boot_partition_nothing)))
        }

        onStep(str(R.string.easy_root_preparing_magisk))
        val tools = try {
            extractTools(context, magiskApk)
        } catch (e: Exception) {
            return Result.failure(IllegalStateException(str(R.string.easy_root_couldnt_unpack_magisk_nothing_was, e.message)))
        }
        val files = (MAGISK_TOOLS.values + "magisk.apk").joinToString(" ") { "$tools/$it" }
        val copy = sh("cp $files $WORK/ && cd $WORK && chmod 0755 ${MAGISK_TOOLS.values.joinToString(" ")}")
        if (!copy.isSuccess) {
            return Result.failure(IllegalStateException(str(R.string.easy_root_couldnt_stage_magisk_unit_nothing)))
        }

        onStep(str(R.string.easy_root_backing_up_stock_boot_image))
        if (!images.isStock("$WORK/boot.img", WORK)) {
            return Result.failure(IllegalStateException(str(R.string.easy_root_boot_not_stock)))
        }
        val backup = images.saveBackup("$WORK/boot.img", stockSha, backupName)
            ?: return Result.failure(IllegalStateException(str(R.string.easy_root_couldnt_make_backup_stock_boot)))
        log("Backup saved to ${backup.path}")
        val sdBackup = "$SDCARD_BACKUP_DIR/$backupName.img"
        sh("mkdir -p $SDCARD_BACKUP_DIR; cp $WORK/boot.img $sdBackup", DD_TIMEOUT_MS)
        if (images.sha256(sdBackup) == stockSha) {
            log("Copy for you to keep: $sdBackup")
        } else {
            sh("rm -f $sdBackup")
            log("Couldn't put a copy on $SDCARD_BACKUP_DIR.")
        }

        onStep(str(R.string.easy_root_patching_boot_image))
        // The official Magisk patcher, run as the Magisk app runs it. Keeps the stock verity and encryption
        // flags so the unit boots as before. BOOTMODE must be true, as this is a running system: for a
        // recovery, the script would unmount /system and /vendor when it fails.
        val patch = sh(
            "cd $WORK && KEEPVERITY=true KEEPFORCEENCRYPT=true PATCHVBMETAFLAG=false RECOVERYMODE=false " +
                "BOOTMODE=true sh ./boot_patch.sh boot.img 2>&1",
            PATCH_TIMEOUT_MS
        )
        patch.stdout.lineSequence().forEach { if (it.isNotBlank()) log(it.trimEnd()) }
        val patchedSha = images.sha256("$WORK/new-boot.img")
        if (!patch.isSuccess || !isBootImage("$WORK/new-boot.img") || patchedSha == null) {
            return Result.failure(IllegalStateException(str(R.string.easy_root_patching_failed_so_nothing_was)))
        }

        onStep(str(R.string.easy_root_writing_patched_boot_image))
        val flash = flash(context, BootImages.FlashKind.ROOT, "$WORK/new-boot.img", patchedSha, bootDevice, backup)
        log("Flash: ${flash.state} ${flash.detail}".trim())
        // If it is still running it needs the files in WORK, so nothing is cleaned up here.
        flashProblem(flash)?.let { return Result.failure(IllegalStateException(it)) }

        onStep(str(R.string.easy_root_installing_magisk_app))
        val apkSize = sh("stat -c %s $WORK/magisk.apk").stdout.trim()
        val appInstalled = if (apkSize.toLongOrNull() != null) {
            val inst = sh("cat $WORK/magisk.apk | pm install -r -S $apkSize", INSTALL_TIMEOUT_MS)
            if (inst.isSuccess) log("Magisk app installed.")
            else log("Flashed, but installing the Magisk app failed (${inst.stderr.take(120)}). You can install it by hand.")
            inst.isSuccess
        } else false

        sh("rm -rf $WORK")
        return Result.success(InstallOutcome(backup.path, appInstalled))
    }

    /** Writes the stock boot of the running firmware back to the boot partition. */
    fun restore(context: Context, onStep: (String) -> Unit, log: (String) -> Unit): Result<String> {
        images.lastFlash()?.takeIf { it.state == BootImages.FlashState.RUNNING }?.let {
            return Result.failure(IllegalStateException(flashProblem(it)))
        }
        onStep(str(R.string.easy_root_switching_adb_root))
        adb.restartAsRoot()
        if (!awaitRootShell()) {
            return Result.failure(IllegalStateException(str(R.string.easy_root_couldnt_get_root_shell_over)))
        }
        val backup = images.intactBackup()
            ?: return Result.failure(IllegalStateException(str(R.string.easy_root_no_stock_boot_backup_was)))
        val slot = prop("ro.boot.slot_suffix")
        val bootDevice = "/dev/block/by-name/boot$slot"
        onStep(str(R.string.easy_root_restoring_stock_boot_image))
        log("Writing ${backup.path} to $bootDevice")
        val flash = flash(context, BootImages.FlashKind.RESTORE, backup.path, backup.sha256, bootDevice, backup)
        log("Flash: ${flash.state} ${flash.detail}".trim())
        val problem = flashProblem(flash) ?: return Result.success(backup.path)
        return Result.failure(IllegalStateException(problem))
    }

    // endregion

    // region bootloop protection

    /**
     * Installs the module of [BootloopGuard]: when dudu's in-app updater begins an update, it writes the
     * **stock** boot image back onto the active slot, which the update needs as its source. After the update
     * the unit is on stock (unrooted) boot, so it must be rooted again. It never patches the inactive slot.
     *
     * It needs a verified stock-boot backup of the running firmware (the one [install] saved); without one it
     * refuses, since there would be nothing to restore. It starts with the next reboot.
     */
    fun installBootloopProtection(context: Context, onStep: (String) -> Unit, log: (String) -> Unit): Result<Unit> {
        onStep(str(R.string.easy_root_switching_adb_root))
        adb.restartAsRoot()
        if (!awaitRootShell()) return Result.failure(IllegalStateException(str(R.string.easy_root_couldnt_get_root_shell_over)))
        onStep(str(R.string.easy_root_bootloop_enabling))
        guard.install { asset(context, it) }?.let { return Result.failure(IllegalStateException(it)) }
        log("Bootloop protection installed at ${BootloopGuard.MODULE_DIR}")
        return Result.success(Unit)
    }

    /** Stops and removes the module of [BootloopGuard]. */
    fun removeBootloopProtection(onStep: (String) -> Unit, log: (String) -> Unit): Result<Unit> {
        onStep(str(R.string.easy_root_switching_adb_root))
        adb.restartAsRoot()
        if (!awaitRootShell()) return Result.failure(IllegalStateException(str(R.string.easy_root_couldnt_get_root_shell_over)))
        onStep(str(R.string.easy_root_bootloop_disabling))
        guard.remove()?.let { return Result.failure(IllegalStateException(it)) }
        log("Bootloop protection turned off.")
        return Result.success(Unit)
    }

    /** A script or text from the assets, with the line endings the unit's shell needs. */
    private fun asset(context: Context, path: String): ByteArray =
        context.assets.open(path).use { it.readBytes() }.toString(Charsets.UTF_8)
            .replace("\r\n", "\n").replace("\r", "\n").toByteArray(Charsets.UTF_8)

    // endregion

    // region install

    /**
     * Reboots the unit (as root), but never into a boot image that is damaged or only half written. The
     * command never returns cleanly, so its result is ignored.
     *
     * @return why it wasn't tried, or null
     */
    fun reboot(): String? {
        adb.restartAsRoot()
        awaitRootShell()
        // Checked last: the bootloop protection may have begun to write by itself in the meantime.
        val last = images.lastFlash()
        val flash = if (last?.state == BootImages.FlashState.RUNNING) images.awaitFlash() ?: last else last
        rebootProblem(flash)?.let { return it }
        sh("reboot", 5_000L)
        return null
    }

    // endregion

    /** Waits a few seconds for adbd to come back as root after [AdbImpl.restartAsRoot]. */
    private fun awaitRootShell(): Boolean {
        repeat(15) {
            if (sh("id -u", 4_000L).stdout.trim() == "0") return true
            try { Thread.sleep(800) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); return false }
        }
        return false
    }

    /**
     * Returns the Magisk APK in the version this was tested with. An earlier download is reused. Throws (with
     * a short message) on any network problem or if the download isn't exactly the expected file.
     */
    private fun obtainMagisk(context: Context, log: (String) -> Unit): File {
        val file = File(context.filesDir, MAGISK_FILE)
        if (file.exists() && verifyMagisk(context, file)) {
            log("Using the Magisk $MAGISK_VERSION already downloaded.")
            return file
        }
        log("Downloading Magisk $MAGISK_VERSION…")
        val temp = File(context.filesDir, "$MAGISK_FILE.part")
        try {
            download(MAGISK_URL, temp)
            if (!verifyMagisk(context, temp)) error(str(R.string.easy_root_download_wasnt_signed_by_magisk))
            file.delete()
            if (!temp.renameTo(file)) error(str(R.string.easy_root_couldnt_store_download))
        } finally {
            temp.delete()
        }
        log("Magisk $MAGISK_VERSION verified.")
        return file
    }

    /** True only if [file] is the release [MAGISK_SHA256] stands for, and signed by [MAGISK_CERT_SHA256]. */
    private fun verifyMagisk(context: Context, file: File): Boolean {
        return try {
            val sha = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    sha.update(buffer, 0, count)
                }
            }
            if (sha.digest().toHex() != MAGISK_SHA256) return false
            val info = context.packageManager.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES) ?: return false
            if (info.packageName != MAGISK_PACKAGE) return false
            val signers = info.signingInfo?.apkContentsSigners ?: return false
            signers.any { sha.digest(it.toByteArray()).toHex() == MAGISK_CERT_SHA256 }
        } catch (_: Exception) {
            false
        }
    }

    private fun download(url: String, target: File) {
        val conn = openFollowing(url)
        try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) error(str(R.string.easy_root_download_answered, conn.responseCode))
            target.outputStream().use { out -> conn.inputStream.use { it.copyTo(out) } }
        } finally {
            conn.disconnect()
        }
        if (target.length() < 1_000_000L) error(str(R.string.easy_root_download_was_too_small))
    }

    /** Opens [url] over HTTPS, following redirects (incl. cross-host, which the JDK won't do on its own). */
    private fun openFollowing(url: String): HttpURLConnection {
        var current = url
        repeat(5) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = NET_TIMEOUT_MS
                readTimeout = NET_TIMEOUT_MS
                instanceFollowRedirects = false
                // GitHub refuses requests without a User-Agent. A generic one, with no personal data.
                setRequestProperty("User-Agent", "FytPlusPlus")
                setRequestProperty("Accept", "application/octet-stream, application/json")
            }
            if (conn !is HttpsURLConnection) { conn.disconnect(); error(str(R.string.easy_root_refusing_non_https_link)) }
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) error(str(R.string.easy_root_redirect_had_no_target))
                current = URL(URL(current), location).toString()
                return@repeat
            }
            return conn
        }
        error(str(R.string.easy_root_too_many_redirects))
    }

    /** Unpacks the Magisk tools from [apk] into private storage; returns their directory. */
    private fun extractTools(context: Context, apk: File): String {
        val dir = File(context.filesDir, "magiskroot").apply { mkdirs() }
        // The whole app is needed once more for `pm install`.
        apk.copyTo(File(dir, "magisk.apk"), overwrite = true)
        val found = HashSet<String>()
        apk.inputStream().use { input ->
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val target = MAGISK_TOOLS[entry.name] ?: continue
                    File(dir, target).outputStream().use { zip.copyTo(it) }
                    found += entry.name
                }
            }
        }
        val missing = MAGISK_TOOLS.keys - found
        if (missing.isNotEmpty()) error(str(R.string.easy_root_missing, missing.joinToString()))
        return dir.absolutePath
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    /** Keeps a value safe for a file name. */
    private fun sanitize(value: String): String =
        value.map { if (it.isLetterOrDigit() || it == '.' || it == '-' || it == '_') it else '_' }
            .joinToString("").take(40).ifBlank { str(R.string.common_boot) }
}
