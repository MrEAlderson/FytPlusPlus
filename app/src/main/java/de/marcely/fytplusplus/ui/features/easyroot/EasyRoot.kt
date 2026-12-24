package de.marcely.fytplusplus.ui.features.easyroot

import android.content.Context
import android.content.pm.PackageManager
import de.marcely.fytplusplus.shell.AdbImpl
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
        checks += RootCheck("Developer adb reachable", reachable, if (reachable) "127.0.0.1:5555" else "no answer on 127.0.0.1:5555")
        if (!reachable) {
            return Rootability(
                checks, canRoot = false,
                blocker = "Can't reach the unit's adb. Open the Android developer settings (PIN 7870), turn on the " +
                    "first option at the top (the one about host/USB debugging), then run the check again."
            )
        }

        val isFyt = exists("/odm/app/fyt.prop")
        checks += RootCheck("FYT head unit", isFyt, "/odm/app/fyt.prop")

        val secureBoot = prop("ro.secure_boot.state")
        val secureBootOk = secureBoot == "0" || secureBoot.isEmpty()
        checks += RootCheck("Secure boot relaxed", secureBootOk, "ro.secure_boot.state=${secureBoot.ifEmpty { "(unset)" }}")

        val debuggableRaw = prop("ro.debuggable")
        val debuggable = debuggableRaw == "1"
        checks += RootCheck("adb root allowed", debuggable, "ro.debuggable=${debuggableRaw.ifEmpty { "(unset)" }}")

        val adbSecure = prop("ro.adb.secure")
        val adbSecureOk = adbSecure == "0" || adbSecure.isEmpty()
        checks += RootCheck("Unsigned adb allowed", adbSecureOk, "ro.adb.secure=${adbSecure.ifEmpty { "(unset)" }}")

        val slot = prop("ro.boot.slot_suffix")
        val bootDevice = "/dev/block/by-name/boot$slot"
        val bootOk = exists(bootDevice)
        checks += RootCheck("Boot partition found", bootOk, bootDevice)

        val status = detectStatus()
        val notRooted = status.state != RootState.ROOTED
        checks += RootCheck("Not rooted yet", notRooted, if (notRooted) null else "Magisk is already installed")

        val canRoot = isFyt && secureBootOk && debuggable && adbSecureOk && bootOk && notRooted
        val blocker = when {
            !isFyt -> "This doesn't look like a FYT head unit (no /odm/app/fyt.prop). Easy Root only supports FYT units."
            !secureBootOk -> "Secure boot is on (ro.secure_boot.state=$secureBoot). Flashing a patched boot would be " +
                "rejected, so rooting is blocked on this unit."
            !debuggable -> "The unit isn't debuggable (ro.debuggable=$debuggableRaw), so adb can't become root. Rooting is blocked."
            !adbSecureOk -> "adb requires signed keys here (ro.adb.secure=1), which isn't supported. Rooting is blocked."
            !bootOk -> "Couldn't find the boot partition at $bootDevice. Rooting is blocked to stay safe."
            !notRooted -> "This unit is already rooted — nothing to do."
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
        onStep("Checking the unit")
        val ra = checkRootability()
        if (!ra.canRoot) return Result.failure(IllegalStateException(ra.blocker ?: "This unit can't be rooted."))
        val bootDevice = ra.bootDevice ?: return Result.failure(IllegalStateException("No boot partition."))

        // Done first, while nothing has been touched yet: if the unit is offline this fails harmlessly.
        onStep("Downloading Magisk")
        val magiskApk = try {
            obtainMagisk(context, log)
        } catch (e: Exception) {
            return Result.failure(
                IllegalStateException(
                    "Couldn't get Magisk: ${e.message}. Connect the unit to the internet and try again. Nothing was changed."
                )
            )
        }

        onStep("Switching adb to root")
        val rr = adb.restartAsRoot()
        log("adb root: ${rr.stdout.ifBlank { rr.stderr }.ifBlank { "(no reply)" }}")
        if (!awaitRootShell()) {
            return Result.failure(IllegalStateException("Couldn't get a root shell over adb. Nothing was changed."))
        }

        val tag = sanitize(prop("ro.build.display.id").ifBlank { prop("ro.build.id") }.ifBlank { "boot" })
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val backupName = "stock_boot_${tag}_$stamp.img"

        onStep("Reading the current boot image")
        sh("rm -rf $WORK; mkdir -p $WORK")
        val dump = sh("dd if=$bootDevice of=$WORK/boot.img", DD_TIMEOUT_MS)
        if (!dump.isSuccess || !isBootImage("$WORK/boot.img")) {
            return Result.failure(IllegalStateException("Couldn't read the boot partition. Nothing was changed."))
        }

        onStep("Backing up the stock boot image")
        sh("cp $WORK/boot.img $WORK/$backupName")
        sh("mkdir -p $SDCARD_BACKUP_DIR; cp $WORK/boot.img $SDCARD_BACKUP_DIR/$backupName")
        val sdBackup = "$SDCARD_BACKUP_DIR/$backupName"
        val backupOk = isBootImage(sdBackup) || isBootImage("$WORK/$backupName")
        if (!backupOk) {
            return Result.failure(IllegalStateException("Couldn't make a backup of the stock boot. Nothing was changed."))
        }
        log("Backup saved to $sdBackup")

        onStep("Preparing Magisk")
        val tools = try {
            extractTools(context, magiskApk)
        } catch (e: Exception) {
            return Result.failure(IllegalStateException("Couldn't unpack Magisk: ${e.message}. Nothing was flashed."))
        }
        val copy = sh(
            "cp ${tools}/magiskboot ${tools}/magiskinit ${tools}/magisk64 ${tools}/magisk32 " +
                "${tools}/boot_patch.sh ${tools}/util_functions.sh ${tools}/stub.apk ${tools}/magisk.apk $WORK/ && " +
                "chmod 0755 $WORK/magiskboot $WORK/magiskinit $WORK/magisk64 $WORK/magisk32 $WORK/boot_patch.sh"
        )
        if (!copy.isSuccess) {
            return Result.failure(IllegalStateException("Couldn't stage Magisk on the unit. Nothing was flashed."))
        }

        onStep("Patching the boot image")
        // The official Magisk patcher, run exactly as the Magisk app runs it. Keeps the stock verity and
        // encryption flags so the unit boots as before.
        val patch = sh(
            "cd $WORK && KEEPVERITY=true KEEPFORCEENCRYPT=true PATCHVBMETAFLAG=false RECOVERYMODE=false " +
                "BOOTMODE=false sh ./boot_patch.sh boot.img 2>&1",
            PATCH_TIMEOUT_MS
        )
        patch.stdout.lineSequence().forEach { if (it.isNotBlank()) log(it.trimEnd()) }
        if (!patch.isSuccess || !isBootImage("$WORK/new-boot.img")) {
            return Result.failure(IllegalStateException("Patching failed, so nothing was flashed. The stock backup is safe."))
        }

        onStep("Writing the patched boot image")
        val flash = sh("dd if=$WORK/new-boot.img of=$bootDevice", DD_TIMEOUT_MS)
        if (!flash.isSuccess) {
            return Result.failure(
                IllegalStateException(
                    "Writing the boot image failed: ${flash.stderr.ifBlank { "unknown error" }}. " +
                        "Use \"Restore stock boot\" to put the backup back, then try again."
                )
            )
        }

        onStep("Installing the Magisk app")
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
        onStep("Switching adb to root")
        adb.restartAsRoot()
        if (!awaitRootShell()) {
            return Result.failure(IllegalStateException("Couldn't get a root shell over adb. Nothing was changed."))
        }
        val backup = findBackup()
            ?: return Result.failure(IllegalStateException("No stock-boot backup was found on the unit."))
        if (!isBootImage(backup)) {
            return Result.failure(IllegalStateException("The backup doesn't look like a boot image, so it wasn't written."))
        }
        val slot = prop("ro.boot.slot_suffix")
        val bootDevice = "/dev/block/by-name/boot$slot"
        onStep("Restoring the stock boot image")
        log("Writing $backup to $bootDevice")
        val flash = sh("dd if=$backup of=$bootDevice", DD_TIMEOUT_MS)
        return if (flash.isSuccess) Result.success(backup)
        else Result.failure(IllegalStateException("Restore failed: ${flash.stderr.ifBlank { "unknown error" }}"))
    }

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
            error("the download wasn't signed by Magisk")
        }
        if (!temp.renameTo(file)) {
            file.delete()
            if (!temp.renameTo(file)) error("couldn't store the download")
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
            if (conn.responseCode != HttpURLConnection.HTTP_OK) error("server answered ${conn.responseCode}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun download(url: String, target: File) {
        val conn = openFollowing(url)
        try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) error("download answered ${conn.responseCode}")
            target.outputStream().use { out -> conn.inputStream.use { it.copyTo(out) } }
        } finally {
            conn.disconnect()
        }
        if (target.length() < 1_000_000L) error("the download was too small")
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
            if (conn !is HttpsURLConnection) { conn.disconnect(); error("refusing a non-HTTPS link") }
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) error("a redirect had no target")
                current = URL(URL(current), location).toString()
                return@repeat
            }
            return conn
        }
        error("too many redirects")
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
        if (missing.isNotEmpty()) error("missing ${missing.joinToString()}")
        return dir.absolutePath
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    /** Keeps a value safe for a file name. */
    private fun sanitize(value: String): String =
        value.map { if (it.isLetterOrDigit() || it == '.' || it == '-' || it == '_') it else '_' }
            .joinToString("").take(40).ifBlank { "boot" }
}
