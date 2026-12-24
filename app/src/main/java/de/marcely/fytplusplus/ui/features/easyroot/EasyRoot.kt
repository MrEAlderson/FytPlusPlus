package de.marcely.fytplusplus.ui.features.easyroot

import android.content.Context
import android.content.pm.PackageManager
import android.util.Base64
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.shell.AdbImpl
import de.marcely.fytplusplus.util.str
import org.json.JSONObject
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
 * How it stays safe and never bootloops:
 * - It patches the unit's **current** boot image, read straight off the partition, so the patch always
 *   matches the installed firmware. A boot image from the wrong firmware version is the usual cause of a
 *   root bootloop, and that can't happen here.
 * - The stock boot image is backed up to two places *before* anything is written, and the flash is refused
 *   if no good backup exists. [restore] writes that backup back.
 * - The patched image is verified to be a real Android boot image before it is flashed.
 * - Only the active slot is touched; the other slot keeps its stock boot as a fallback.
 * - The root shell it needs comes from `adb root` (the unit is debuggable), which writes nothing and is
 *   undone by a reboot. If it can't get that shell, it stops before touching any partition.
 *
 * Everything runs through the unit's own adb daemon on 127.0.0.1:5555 (the same channel as the ADB access
 * mode). The firmware exposes it because it is debuggable with `ro.adb.secure=0`; [checkRootability] verifies
 * that, and much more, before the install is allowed to start.
 *
 * Magisk itself is not shipped with the app: it is downloaded from the official release channel over HTTPS
 * at install time and only used once its APK is signed by the real Magisk key ([MAGISK_CERT_SHA256]). That
 * means the unit needs internet the first time it is rooted; the verified copy is then kept for later retries.
 */
object EasyRoot {
    /** Official Magisk update channel: carries the latest version and the APK link. */
    private const val MAGISK_CHANNEL = "https://raw.githubusercontent.com/topjohnwu/magisk-files/master/stable.json"

    /** The signing certificate (SHA-256 of the DER cert) of the official Magisk app, CN=John Wu. A download
     *  whose signer doesn't match this is never used. */
    private const val MAGISK_CERT_SHA256 = "b4cb83b4dad99f997dbe872f013aa16c14eec41d167021f371f7e1330f273ee6"

    private const val MAGISK_PACKAGE = "com.topjohnwu.magisk"

    /** Where the verified Magisk download is kept (in app storage). */
    private const val MAGISK_FILE = "magisk-downloaded.apk"

    /** Scratch space on the unit. Durable backups also go to [SDCARD_BACKUP_DIR]. */
    private const val WORK = "/data/local/tmp/fytplusplus_root"
    private const val SDCARD_BACKUP_DIR = "/sdcard/FytPlusPlus"
    private const val BACKUP_GLOB = "stock_boot_*.img"

    /** The Magisk module that keeps dudu's in-app updater from bootlooping a rooted unit. */
    private const val BOOTLOOP_MODULE = "fytplusplus_otaguard"
    private const val BOOTLOOP_MODULE_DIR = "/data/adb/modules/$BOOTLOOP_MODULE"

    /** The module drops this once it is up; it is in the dir the status shell can already read, so no root
     *  is needed just to see whether protection is on. A disabled or removed module leaves it gone. */
    private const val BOOTLOOP_SENTINEL = "$SDCARD_BACKUP_DIR/otaguard_active"

    /** The first 8 bytes of every Android boot image. A read-back that doesn't start with it is rejected. */
    private const val BOOT_MAGIC = "ANDROID!"

    private const val SHELL_TIMEOUT_MS = 20_000L
    private const val DD_TIMEOUT_MS = 90_000L
    private const val PATCH_TIMEOUT_MS = 180_000L
    private const val INSTALL_TIMEOUT_MS = 180_000L
    private const val NET_TIMEOUT_MS = 20_000

    /** The unit's own adb daemon. A fresh connection per command, so it follows adbd across an `adb root`. */
    private val adb = AdbImpl("127.0.0.1", 5555)

    enum class RootState { UNKNOWN, NOT_ROOTED, ROOTED }

    /**
     * Whether the unit is protected against the in-app updater bootlooping it (see [bootloopProtectionActive]).
     * [NOT_ROOTED] and [UNKNOWN] are shown small, since protection only applies once rooted; [INACTIVE] is
     * shown like an error and [ACTIVE] like a success.
     */
    enum class BootloopProtection { UNKNOWN, NOT_ROOTED, INACTIVE, ACTIVE }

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
    fun bootloopProtection(status: RootState): BootloopProtection = when {
        status == RootState.UNKNOWN -> BootloopProtection.UNKNOWN
        status != RootState.ROOTED -> BootloopProtection.NOT_ROOTED
        bootloopProtectionActive() -> BootloopProtection.ACTIVE
        else -> BootloopProtection.INACTIVE
    }

    /** True if the OTA-survival module is installed and enabled on the unit. */
    private fun bootloopProtectionActive(): Boolean {
        // The module's sentinel lives where the unprivileged status shell can read it (same place as backups).
        if (exists(BOOTLOOP_SENTINEL)) return true
        // Fallback for a shell that happens to have root: the Magisk module dir, enabled and not pending removal.
        val dir = "/data/adb/modules/$BOOTLOOP_MODULE"
        return sh("su -c '[ -e $dir/module.prop ] && [ ! -e $dir/disable ] && [ ! -e $dir/remove ] && echo Y' 2>/dev/null")
            .stdout.contains("Y")
    }

    /** The newest stock-boot backup on the unit, or null. Shown so [restore] can be offered. */
    fun findBackup(): String? {
        val out = sh("ls -1t $SDCARD_BACKUP_DIR/$BACKUP_GLOB $WORK/$BACKUP_GLOB 2>/dev/null")
        return out.stdout.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
    }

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

        val secureBoot = prop("ro.secure_boot.state")
        val secureBootOk = secureBoot == "0" || secureBoot.isEmpty()
        checks += RootCheck(str(R.string.easy_root_secure_boot_relaxed), secureBootOk, "ro.secure_boot.state=${secureBoot.ifEmpty { "(unset)" }}")

        val debuggableRaw = prop("ro.debuggable")
        val debuggable = debuggableRaw == "1"
        checks += RootCheck(str(R.string.easy_root_adb_root_allowed), debuggable, "ro.debuggable=${debuggableRaw.ifEmpty { "(unset)" }}")

        val adbSecure = prop("ro.adb.secure")
        val adbSecureOk = adbSecure == "0" || adbSecure.isEmpty()
        checks += RootCheck(str(R.string.easy_root_unsigned_adb_allowed), adbSecureOk, "ro.adb.secure=${adbSecure.ifEmpty { "(unset)" }}")

        val slot = prop("ro.boot.slot_suffix")
        val bootDevice = "/dev/block/by-name/boot$slot"
        val bootOk = exists(bootDevice)
        checks += RootCheck(str(R.string.easy_root_boot_partition_found), bootOk, bootDevice)

        val status = detectStatus()
        val notRooted = status.state != RootState.ROOTED
        checks += RootCheck(str(R.string.common_not_rooted_yet), notRooted, if (notRooted) null else str(R.string.easy_root_magisk_already_installed))

        val canRoot = isFyt && secureBootOk && debuggable && adbSecureOk && bootOk && notRooted
        val blocker = when {
            !isFyt -> str(R.string.easy_root_this_doesnt_look_like_fyt)
            !secureBootOk -> str(R.string.easy_root_secure_boot_ro_secure_boot, secureBoot)
            !debuggable -> str(R.string.easy_root_unit_isnt_debuggable_ro_debuggable, debuggableRaw)
            !adbSecureOk -> str(R.string.easy_root_adb_requires_signed_keys_here)
            !bootOk -> str(R.string.easy_root_couldnt_find_boot_partition_at, bootDevice)
            !notRooted -> str(R.string.easy_root_this_unit_already_rooted_nothing)
            else -> null
        }
        return Rootability(checks, canRoot, blocker, slot, bootDevice)
    }

    // endregion

    // region install

    /**
     * Installs Magisk permanently. Reports progress through [onStep] (a short label) and [log] (detail). On
     * failure it returns a [Result] whose message is safe to show; whenever it stops after reading the boot
     * image, a verified backup already exists and nothing was flashed unless the message says so.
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
        val backupName = "stock_boot_${tag}_$stamp.img"

        onStep(str(R.string.easy_root_reading_current_boot_image))
        sh("rm -rf $WORK; mkdir -p $WORK")
        val dump = sh("dd if=$bootDevice of=$WORK/boot.img", DD_TIMEOUT_MS)
        if (!dump.isSuccess || !isBootImage("$WORK/boot.img")) {
            return Result.failure(IllegalStateException(str(R.string.easy_root_couldnt_read_boot_partition_nothing)))
        }

        onStep(str(R.string.easy_root_backing_up_stock_boot_image))
        sh("cp $WORK/boot.img $WORK/$backupName")
        sh("mkdir -p $SDCARD_BACKUP_DIR; cp $WORK/boot.img $SDCARD_BACKUP_DIR/$backupName")
        val sdBackup = "$SDCARD_BACKUP_DIR/$backupName"
        val backupOk = isBootImage(sdBackup) || isBootImage("$WORK/$backupName")
        if (!backupOk) {
            return Result.failure(IllegalStateException(str(R.string.easy_root_couldnt_make_backup_stock_boot)))
        }
        log("Backup saved to $sdBackup")

        onStep(str(R.string.easy_root_preparing_magisk))
        val tools = try {
            extractTools(context, magiskApk)
        } catch (e: Exception) {
            return Result.failure(IllegalStateException(str(R.string.easy_root_couldnt_unpack_magisk_nothing_was, e.message)))
        }
        val copy = sh(
            "cp ${tools}/magiskboot ${tools}/magiskinit ${tools}/magisk64 ${tools}/magisk32 " +
                "${tools}/boot_patch.sh ${tools}/util_functions.sh ${tools}/stub.apk ${tools}/magisk.apk $WORK/ && " +
                "chmod 0755 $WORK/magiskboot $WORK/magiskinit $WORK/magisk64 $WORK/magisk32 $WORK/boot_patch.sh"
        )
        if (!copy.isSuccess) {
            return Result.failure(IllegalStateException(str(R.string.easy_root_couldnt_stage_magisk_unit_nothing)))
        }

        onStep(str(R.string.easy_root_patching_boot_image))
        // The official Magisk patcher, run exactly as the Magisk app runs it. Keeps the stock verity and
        // encryption flags so the unit boots as before.
        val patch = sh(
            "cd $WORK && KEEPVERITY=true KEEPFORCEENCRYPT=true PATCHVBMETAFLAG=false RECOVERYMODE=false " +
                "BOOTMODE=false sh ./boot_patch.sh boot.img 2>&1",
            PATCH_TIMEOUT_MS
        )
        patch.stdout.lineSequence().forEach { if (it.isNotBlank()) log(it.trimEnd()) }
        if (!patch.isSuccess || !isBootImage("$WORK/new-boot.img")) {
            return Result.failure(IllegalStateException(str(R.string.easy_root_patching_failed_so_nothing_was)))
        }

        onStep(str(R.string.easy_root_writing_patched_boot_image))
        val flash = sh("dd if=$WORK/new-boot.img of=$bootDevice", DD_TIMEOUT_MS)
        if (!flash.isSuccess) {
            return Result.failure(
                IllegalStateException(
                    str(R.string.easy_root_writing_boot_image_failed_use, flash.stderr.ifBlank { str(R.string.common_unknown_error) })
                )
            )
        }

        onStep(str(R.string.easy_root_installing_magisk_app))
        val size = sh("stat -c %s $WORK/magisk.apk").stdout.trim()
        val appInstalled = if (size.toLongOrNull() != null) {
            val inst = sh("cat $WORK/magisk.apk | pm install -r -S $size", INSTALL_TIMEOUT_MS)
            if (inst.isSuccess) log("Magisk app installed.")
            else log("Flashed, but installing the Magisk app failed (${inst.stderr.take(120)}). You can install it by hand.")
            inst.isSuccess
        } else false

        // Keep only the backups; drop the rest of the scratch space.
        sh("cd $WORK 2>/dev/null && rm -f boot.img new-boot.img ramdisk.cpio kernel* dtb* magiskboot magiskinit " +
            "magisk32 magisk64 magisk*.xz stub* *.sh config* stock_boot.img 2>/dev/null")

        return Result.success(InstallOutcome(sdBackup, appInstalled))
    }

    /** Writes the newest stock-boot backup back to the boot partition. */
    fun restore(onStep: (String) -> Unit, log: (String) -> Unit): Result<String> {
        onStep(str(R.string.easy_root_switching_adb_root))
        adb.restartAsRoot()
        if (!awaitRootShell()) {
            return Result.failure(IllegalStateException(str(R.string.easy_root_couldnt_get_root_shell_over)))
        }
        val backup = findBackup()
            ?: return Result.failure(IllegalStateException(str(R.string.easy_root_no_stock_boot_backup_was)))
        if (!isBootImage(backup)) {
            return Result.failure(IllegalStateException(str(R.string.easy_root_backup_doesnt_look_like_boot)))
        }
        val slot = prop("ro.boot.slot_suffix")
        val bootDevice = "/dev/block/by-name/boot$slot"
        onStep(str(R.string.easy_root_restoring_stock_boot_image))
        log("Writing $backup to $bootDevice")
        val flash = sh("dd if=$backup of=$bootDevice", DD_TIMEOUT_MS)
        return if (flash.isSuccess) Result.success(backup)
        else Result.failure(IllegalStateException(str(R.string.easy_root_restore_failed, flash.stderr.ifBlank { str(R.string.common_unknown_error) })))
    }

    // endregion

    // region bootloop protection

    /**
     * Installs the OTA-survival Magisk module (["bootloop protection"][bootloopProtection]). The module runs a
     * small root watcher at every boot that, the moment dudu's in-app updater starts applying a firmware
     * update, writes the **stock** boot image back onto the active slot. A delta update reads the active boot
     * as its patch source and checks its hash; Magisk changed that boot, so without this the update fails and
     * can bootloop the unit. Restoring stock first makes the source hash match, so the update applies cleanly.
     *
     * This is the minimal, bootloop-killing tier: after the update the unit is on stock (unrooted) boot, so
     * root is lost and the unit must be rooted again (one tap here). It never patches the inactive slot.
     *
     * It needs a verified stock-boot backup to restore (the one [install] saved); without one it refuses,
     * since there would be nothing to restore. The watcher only starts after the next reboot, but the module
     * is armed (and [bootloopProtectionActive] true) as soon as this returns.
     */
    fun installBootloopProtection(context: Context, onStep: (String) -> Unit, log: (String) -> Unit): Result<Unit> {
        onStep(str(R.string.easy_root_switching_adb_root))
        adb.restartAsRoot()
        if (!awaitRootShell()) return Result.failure(IllegalStateException(str(R.string.easy_root_couldnt_get_root_shell_over)))

        val backup = findBackup()
        if (backup == null || !isBootImage(backup)) {
            return Result.failure(IllegalStateException(str(R.string.easy_root_bootloop_no_backup)))
        }

        onStep(str(R.string.easy_root_bootloop_enabling))
        val dir = BOOTLOOP_MODULE_DIR
        if (!sh("rm -rf $dir && mkdir -p $dir").isSuccess) {
            return Result.failure(IllegalStateException(str(R.string.easy_root_bootloop_failed, "module dir")))
        }
        val wrote = try {
            putAsset(context, "otaguard/module.prop", "$dir/module.prop") &&
                putAsset(context, "otaguard/service.sh", "$dir/service.sh", "0755") &&
                putAsset(context, "otaguard/otaguard.sh", "$dir/otaguard.sh", "0755") &&
                putAsset(context, "otaguard/uninstall.sh", "$dir/uninstall.sh", "0755")
        } catch (e: Exception) {
            log("Couldn't read module assets: ${e.message}")
            false
        }
        if (!wrote) {
            sh("rm -rf $dir")
            return Result.failure(IllegalStateException(str(R.string.easy_root_bootloop_failed, "write")))
        }
        // Copy the stock boot into the module and verify it, so protection never depends on /sdcard and the
        // watcher has a known-good image to restore.
        sh("cp \"$backup\" $dir/stock_boot.img")
        if (!isBootImage("$dir/stock_boot.img")) {
            sh("rm -rf $dir; rm -f $BOOTLOOP_SENTINEL")
            return Result.failure(IllegalStateException(str(R.string.easy_root_bootloop_failed, "stock image")))
        }
        // Record exactly which firmware this stock boot belongs to. The watcher refuses to write boot unless
        // the running firmware still matches this, so a wrong-version image can never be flashed — the whole
        // point being zero bootloops. The format must match otaguard.sh's cur_build().
        val stamp = "${prop("ro.build.fingerprint")}|${prop("ro.fota.version")}"
        if (!putText("$dir/stock_build", stamp)) {
            sh("rm -rf $dir; rm -f $BOOTLOOP_SENTINEL")
            return Result.failure(IllegalStateException(str(R.string.easy_root_bootloop_failed, "stamp")))
        }
        // Arm now: the watcher rewrites this at every boot, but writing it here means the UI reflects
        // protection immediately and the state survives even before the first reboot. Presence = on.
        sh("mkdir -p $SDCARD_BACKUP_DIR && printf '1' > $BOOTLOOP_SENTINEL")
        log("Bootloop protection installed at $dir for firmware: $stamp")
        return Result.success(Unit)
    }

    /** Removes the OTA-survival module and disarms protection. */
    fun removeBootloopProtection(onStep: (String) -> Unit, log: (String) -> Unit): Result<Unit> {
        onStep(str(R.string.easy_root_switching_adb_root))
        adb.restartAsRoot()
        if (!awaitRootShell()) return Result.failure(IllegalStateException(str(R.string.easy_root_couldnt_get_root_shell_over)))
        onStep(str(R.string.easy_root_bootloop_disabling))
        val dir = BOOTLOOP_MODULE_DIR
        // Stop the running watcher, tell Magisk to delete the module next boot, and drop the scripts and the
        // sentinel now so nothing re-arms it in the meantime.
        sh("pkill -f otaguard.sh 2>/dev/null; rm -f $dir/service.sh $dir/otaguard.sh; touch $dir/remove; rm -f $BOOTLOOP_SENTINEL")
        log("Bootloop protection turned off.")
        return Result.success(Unit)
    }

    /** Copies an app asset to [destPath] on the unit (as the current shell), as LF text with mode [mode]. */
    private fun putAsset(context: Context, assetPath: String, destPath: String, mode: String = "0644"): Boolean {
        val bytes = context.assets.open(assetPath).use { it.readBytes() }
        val lf = String(bytes, Charsets.UTF_8).replace("\r\n", "\n").replace("\r", "\n")
        return putBytes(lf.toByteArray(Charsets.UTF_8), destPath, mode)
    }

    /** Writes [text] verbatim to [destPath] on the unit. Base64 on the wire, so any characters are safe. */
    private fun putText(destPath: String, text: String): Boolean =
        putBytes(text.toByteArray(Charsets.UTF_8), destPath, "0644")

    private fun putBytes(bytes: ByteArray, destPath: String, mode: String): Boolean {
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        return sh("echo '$b64' | base64 -d > \"$destPath\" && chmod $mode \"$destPath\"").isSuccess
    }

    // endregion

    // region install

    /** Reboots the unit (as root). The command never returns cleanly, so its result is ignored. */
    fun reboot() {
        adb.restartAsRoot()
        awaitRootShell()
        sh("reboot", 5_000L)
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
     * Returns a Magisk APK that is proven to be the official one. A previously verified download is reused;
     * otherwise the latest is fetched from the official channel over HTTPS. Throws (with a short message) on
     * any network problem or if the download is not signed by Magisk's key.
     */
    private fun obtainMagisk(context: Context, log: (String) -> Unit): File {
        val file = File(context.filesDir, MAGISK_FILE)
        if (file.exists() && verifyMagisk(context, file)) {
            log("Using the Magisk already downloaded.")
            return file
        }
        log("Looking up the latest Magisk…")
        val channel = JSONObject(httpGet(MAGISK_CHANNEL)).getJSONObject("magisk")
        val link = channel.getString("link")
        val version = channel.optString("version")
        log("Downloading Magisk ${version.ifBlank { "" }}".trim() + "…")
        val temp = File(context.filesDir, "$MAGISK_FILE.part")
        download(link, temp)
        if (!verifyMagisk(context, temp)) {
            temp.delete()
            error(str(R.string.easy_root_download_wasnt_signed_by_magisk))
        }
        if (!temp.renameTo(file)) {
            file.delete()
            if (!temp.renameTo(file)) error(str(R.string.easy_root_couldnt_store_download))
        }
        log("Magisk ${version.ifBlank { "" }} verified.".replace("  ", " "))
        return file
    }

    /** True only if [file] is an APK named [MAGISK_PACKAGE] and signed by [MAGISK_CERT_SHA256]. */
    private fun verifyMagisk(context: Context, file: File): Boolean {
        return try {
            @Suppress("DEPRECATION")
            val flags = PackageManager.GET_SIGNING_CERTIFICATES
            val info = context.packageManager.getPackageArchiveInfo(file.path, flags) ?: return false
            if (info.packageName != MAGISK_PACKAGE) return false
            val signers = info.signingInfo?.apkContentsSigners ?: return false
            val sha = MessageDigest.getInstance("SHA-256")
            signers.any { sha.digest(it.toByteArray()).toHex().equals(MAGISK_CERT_SHA256, ignoreCase = true) }
        } catch (_: Exception) {
            false
        }
    }

    private fun httpGet(url: String): String {
        val conn = openFollowing(url)
        try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) error(str(R.string.easy_root_server_answered, conn.responseCode))
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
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
        val entries = mapOf(
            "lib/arm64-v8a/libmagiskboot.so" to "magiskboot",
            "lib/arm64-v8a/libmagiskinit.so" to "magiskinit",
            "lib/arm64-v8a/libmagisk64.so" to "magisk64",
            "lib/armeabi-v7a/libmagisk32.so" to "magisk32",
            "assets/boot_patch.sh" to "boot_patch.sh",
            "assets/util_functions.sh" to "util_functions.sh",
            "assets/stub.apk" to "stub.apk"
        )
        val dir = File(context.filesDir, "magiskroot").apply { mkdirs() }
        // The whole app is needed once more for `pm install`.
        apk.copyTo(File(dir, "magisk.apk"), overwrite = true)
        val found = HashSet<String>()
        apk.inputStream().use { input ->
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val target = entries[entry.name] ?: continue
                    File(dir, target).outputStream().use { zip.copyTo(it) }
                    found += entry.name
                }
            }
        }
        val missing = entries.keys - found
        if (missing.isNotEmpty()) error(str(R.string.easy_root_missing, missing.joinToString()))
        return dir.absolutePath
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    /** Keeps a value safe for a file name. */
    private fun sanitize(value: String): String =
        value.map { if (it.isLetterOrDigit() || it == '.' || it == '-' || it == '_') it else '_' }
            .joinToString("").take(40).ifBlank { str(R.string.common_boot) }
}
