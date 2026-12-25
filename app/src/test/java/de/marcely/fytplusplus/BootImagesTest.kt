package de.marcely.fytplusplus

import androidx.test.ext.junit.runners.AndroidJUnit4
import de.marcely.fytplusplus.shell.CommandResult
import de.marcely.fytplusplus.ui.features.easyroot.BootImages
import de.marcely.fytplusplus.ui.features.easyroot.BootImages.Backup
import de.marcely.fytplusplus.ui.features.easyroot.BootImages.Firmware
import de.marcely.fytplusplus.ui.features.easyroot.BootImages.FlashKind
import de.marcely.fytplusplus.ui.features.easyroot.BootImages.FlashState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Which backups count and how the outcome of a flash is read. The script itself needs a real unit. */
@RunWith(AndroidJUnit4::class)
class BootImagesTest {
    private val current = Firmware("UNISOC/ls11161032:user", "DUDU7870_B")
    private val older = Firmware("UNISOC/ls11161032:user", "DUDU7870_A")

    /** Stands in for the unit: files with their checksum, and the texts of the details. */
    private class Unit(var firmware: Firmware) {
        val sums = mutableMapOf<String, String>()
        val details = mutableMapOf<String, String>()
        val commands = mutableListOf<String>()
        var status = ""
        var cutsCopiesOff = false
        var failures = 0

        val images = BootImages { cmd, _ -> commands += cmd; answer(cmd) }

        private fun ok(text: String = "") = CommandResult(0, text)

        private fun answer(cmd: String): CommandResult = when {
            cmd == "getprop ro.build.fingerprint" -> ok(firmware.fingerprint)
            cmd == "getprop ro.fota.version" -> ok(firmware.fota)
            cmd.startsWith("for m in") -> ok(details.entries.joinToString("\n") { "meta=${it.key}\n${it.value}" })
            cmd.startsWith("sha256sum") -> sums[cmd.substringAfter('"').substringBefore('"')]?.let { ok("$it  file") } ?: CommandResult(1)
            cmd.startsWith("stat -c") -> ok("4096")
            "/status" in cmd -> if (failures-- > 0) CommandResult(-1) else ok(status)
            " cp \"" in cmd -> {
                val (from, to) = Regex("cp \"(.*?)\" \"(.*?)\"").find(cmd)!!.destructured
                sums[to] = if (cutsCopiesOff) CUT_OFF else sums.getValue(from)
                ok()
            }
            else -> ok()
        }

        fun add(backup: Backup, content: String = backup.sha256) {
            details[backup.path.replace(".img", ".meta")] = BootImages.details(backup)
            sums[backup.path] = content
        }
    }

    private fun backup(name: String, firmware: Firmware, sha: String = STOCK) =
        Backup("${BootImages.BACKUP_DIR}/$name.img", firmware, 4096, sha)

    @Test
    fun backupOfAnotherFirmware_isNeverOffered() {
        val unit = Unit(current).apply { add(backup("old", older)) }
        assertTrue(unit.images.backups().isEmpty())
        assertNull(unit.images.intactBackup())

        unit.add(backup("new", current))
        assertEquals(backup("new", current), unit.images.intactBackup())
    }

    /** Two unknown ones would otherwise look like the same. */
    @Test
    fun unknownFirmware_matchesNothing() {
        val nothing = Firmware("", "")
        val unit = Unit(nothing).apply { add(backup("x", nothing)); sums["/w/boot.img"] = STOCK }
        assertTrue(unit.images.backups().isEmpty())
        assertNull(unit.images.saveBackup("/w/boot.img", STOCK, "y"))
    }

    @Test
    fun changedBackup_isSkipped() {
        val unit = Unit(current).apply {
            add(backup("a", current), content = CUT_OFF)
            add(backup("b", current))
        }
        assertEquals("${BootImages.BACKUP_DIR}/b.img", unit.images.intactBackup()?.path)
    }

    @Test
    fun cutOffCopy_isNoBackup() {
        val unit = Unit(current).apply { sums["/w/boot.img"] = STOCK; cutsCopiesOff = true }
        assertNull(unit.images.saveBackup("/w/boot.img", STOCK, "new"))
        assertTrue(unit.commands.any { it.startsWith("rm -f") && "new.img" in it })
        assertFalse(unit.commands.any { "base64 -d" in it })
    }

    @Test
    fun sameImageAgain_keepsTheFirstBackup() {
        val unit = Unit(current).apply { sums["/w/boot.img"] = STOCK }
        val first = unit.images.saveBackup("/w/boot.img", STOCK, "first")
        assertNotNull(first)
        unit.add(first!!)
        assertEquals(first, unit.images.saveBackup("/w/boot.img", STOCK, "second"))
    }

    @Test
    fun details_areReadBack_andIncompleteOnesLeftOut() {
        val good = backup("good", current)
        val text = "meta=${BootImages.BACKUP_DIR}/bad.meta\nfingerprint=x\nfota=y\nsize=4096\nsha256=123\n" +
            "meta=${BootImages.BACKUP_DIR}/good.meta\n" + BootImages.details(good)
        assertEquals(listOf(good), BootImages.parseBackups(text))
        assertTrue(BootImages.parseBackups("").isEmpty())
    }

    private fun status(state: String, now: String = "b1", alive: Boolean = false) =
        (if (alive) "alive=1\n" else "") + "now=$now\nid=abc\nkind=ROOT\nboot=b1\npid=7\nstate=$state\ndetail=why\n"

    @Test
    fun flashStates() {
        assertEquals(FlashState.RUNNING, BootImages.parseFlash(status("running", alive = true))?.state)
        // Stopped halfway: must not look like it is still going or never happened.
        assertEquals(FlashState.DAMAGED, BootImages.parseFlash(status("running"))?.state)
        assertEquals(BootImages.Flash("abc", FlashKind.ROOT, FlashState.DONE, "why"), BootImages.parseFlash(status("done")))
        assertEquals(FlashState.REVERTED, BootImages.parseFlash(status("reverted"))?.state)
        assertEquals(FlashState.REFUSED, BootImages.parseFlash(status("refused"))?.state)
    }

    @Test
    fun flashBeforeTheReboot_isForgotten() {
        assertNull(BootImages.parseFlash(status("done", now = "b2")))
        assertNull(BootImages.parseFlash("now=b1\n"))
        assertNull(BootImages.parseFlash("now=\nboot=\nkind=ROOT\nstate=done"))
        assertNull(BootImages.parseFlash(""))
    }

    @Test
    fun secondFlash_waitsForNoOne() {
        val unit = Unit(current).apply { status = status("running", alive = true) }
        val flash = unit.images.flash(ByteArray(1), FlashKind.RESTORE, "/i", STOCK, "/d", backup("a", current))
        assertEquals(FlashState.RUNNING, flash.state)
        assertFalse(unit.commands.any { "setsid" in it })
    }

    /** adbd restarts now and then; the write goes on meanwhile. */
    @Test
    fun waiting_survivesALostConnection() {
        val unit = Unit(current).apply { status = status("done"); failures = 2 }
        assertEquals(FlashState.DONE, unit.images.awaitFlash(timeoutMs = 5_000, pollMs = 1)?.state)
    }

    private companion object {
        val STOCK = "a".repeat(64)
        val CUT_OFF = "b".repeat(64)
    }
}
