package de.marcely.fytplusplus

import de.marcely.fytplusplus.privacy.AgnssMode
import de.marcely.fytplusplus.privacy.Check
import de.marcely.fytplusplus.privacy.DaemonLogLine
import de.marcely.fytplusplus.privacy.DeviceStatus
import de.marcely.fytplusplus.privacy.FileServerMode
import de.marcely.fytplusplus.privacy.OwnProviderInfo
import de.marcely.fytplusplus.privacy.PrivacyShell
import de.marcely.fytplusplus.privacy.PrivacyVerdict
import de.marcely.fytplusplus.privacy.ProbeMode
import de.marcely.fytplusplus.privacy.Verdict
import de.marcely.fytplusplus.privacy.gnss.AgnssServer
import de.marcely.fytplusplus.privacy.gnss.EphemerisStore
import de.marcely.fytplusplus.privacy.gnss.StationCatalog
import de.marcely.fytplusplus.privacy.gnss.civilDays
import de.marcely.fytplusplus.privacy.gnss.civilSeconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPOutputStream

@RunWith(RobolectricTestRunner::class)
class PrivacyTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val now = civilSeconds(2026, 12, 21, 4, 20, 0) * 1000L

    /** A real status output of the unit's shape, with the daemon having taken our reply. */
    private val statusOutput = """
        SVC=running
        PID=812
        RULE=to-ports 38211
        HOOK=1
        PROBE=https://connectivitycheck.gstatic.com/generate_204
        FSRULE=1
        FSHOOK=1
        FSLISTEN=1
        BOOT=1
        BOOTDIR=1
        RP=resetprop
        LOG=${now / 1000 - 125}.100  1021  1300 E unicore_service: recv data error
        LOG=${now / 1000 - 60}.250  1021  1300 I unicore_service: get respCode = 200
        LOG=${now / 1000 - 60}.260  1021  1300 I unicore_service: agnss rtcm data decode end, receLen: 7012
    """.trimIndent()

    @Test
    fun status_parsesAllFields() {
        val status = DeviceStatus.parse(statusOutput)
        assertTrue(status.isDaemonRunning)
        assertEquals(812, status.pid)
        assertEquals(38211, status.redirectPort)
        assertTrue(status.isRedirectActive)
        assertTrue(status.isGoogleProbe)
        assertTrue(status.hasBootScript)
        assertEquals("resetprop", status.resetprop)
        assertEquals(3, status.log.size)
        assertTrue(status.log[0].isFailure)
        assertTrue(status.log[2].isSuccess)
        assertEquals(now - 60_000 + 260, status.log[2].atMillis)
    }

    @Test
    fun fileServer_statusAndVerdict() {
        val blocked = DeviceStatus.parse(statusOutput)
        assertTrue(blocked.isFileServerBlocked)
        assertTrue(blocked.isFileServerListening)
        assertEquals(Verdict.Level.WORKING, PrivacyVerdict.fileServer(FileServerMode.BLOCK, blocked).level)
        // Rule there but not hooked into INPUT: not blocked.
        val unhooked = DeviceStatus.parse(statusOutput.replace("FSHOOK=1", "FSHOOK=0"))
        assertFalse(unhooked.isFileServerBlocked)
        assertEquals(Verdict.Level.PROBLEM, PrivacyVerdict.fileServer(FileServerMode.BLOCK, unhooked).level)
        // Stock is the user's choice: never a warning.
        assertEquals(Verdict.Level.NEUTRAL, PrivacyVerdict.fileServer(FileServerMode.STOCK, unhooked).level)
    }

    @Test
    fun shell_fileServerBlockSparesTheUnitItself() {
        val cmd = PrivacyShell.fileServerBlock()
        assertTrue(cmd.contains("--dport 4571 ! -i lo -j REJECT"))
        assertTrue(cmd.contains("-C INPUT -j fytpp_files"))
        assertTrue(cmd.contains("ip6tables"))
        assertTrue(PrivacyShell.fileServerUnblock().contains("-X fytpp_files"))
        val script = PrivacyShell.bootScript(AgnssMode.OWN, ProbeMode.STOCK, 38211, FileServerMode.BLOCK)
        // The block runs in a subshell so its exit doesn't skip the redirect after it.
        val block = script.indexOf("(\niptables -w 5 -N fytpp_files")
        assertTrue(script, block > 0)
        assertTrue(script.indexOf("\n)\n", block) < script.indexOf("--to-ports 38211"))
        assertFalse(PrivacyShell.bootScript(AgnssMode.OWN, ProbeMode.STOCK, 38211).contains("fytpp_files"))
    }

    @Test
    fun status_emptyOutputMeansNothingIsThere() {
        val status = DeviceStatus.parse("SVC=\nPID=\nRULE=\nHOOK=0\nPROBE=\nBOOT=\nBOOTDIR=\nRP=\n")
        assertFalse(status.serviceExists)
        assertFalse(status.isRedirectActive)
        assertNull(status.resetprop)
        assertFalse(status.isGoogleProbe)
    }

    @Test
    fun logLine_ignoresOtherFormats() {
        assertNull(DaemonLogLine.parse("--------- beginning of main"))
    }

    private fun own(
        port: Int = 38211,
        satellites: Int = 60,
        request: AgnssServer.Served? = AgnssServer.Served(now - 61_000, 60, 7012),
        served: AgnssServer.Served? = request,
        problem: String? = null
    ) = OwnProviderInfo(
        isServerRunning = port > 0,
        serverPort = port,
        availableSatellites = satellites,
        satellitesBySystem = mapOf('G' to 30, 'E' to 30),
        source = "WTZR00DEU",
        dataStoredMillis = now - 20 * 60_000,
        downloadProblem = problem,
        isDownloading = false,
        lastRequest = request,
        lastServed = served
    )

    @Test
    fun verdict_workingWhenTheDaemonConfirmed() {
        val verdict = PrivacyVerdict.agnss(AgnssMode.OWN, DeviceStatus.parse(statusOutput), own(), now)
        assertEquals(Verdict.Level.WORKING, verdict.level)
        assertTrue(verdict.checks.all { it.state == Check.State.OK })
        assertTrue("${verdict.detail}", verdict.detail.orEmpty().contains("60 satellites"))
    }

    @Test
    fun verdict_waitsWithoutConfirmation() {
        val device = DeviceStatus.parse(statusOutput.lines().filterNot { it.contains("decode end") }.joinToString("\n"))
        val verdict = PrivacyVerdict.agnss(AgnssMode.OWN, device, own(), now)
        assertEquals(Verdict.Level.WAITING, verdict.level)
    }

    @Test
    fun verdict_theStoredReplyConfirmsOnceTheLogIsGone() {
        val noLog = statusOutput.lines().filterNot { it.contains("LOG=") }.joinToString("\n")
        fun verdict(eph: String) = PrivacyVerdict.agnss(AgnssMode.OWN, DeviceStatus.parse("$noLog\n$eph"), own(), now)
        val stored = now / 1000 - 60
        assertEquals(Verdict.Level.WORKING, verdict("EPH=$stored 7012").level)
        // Another reply, an older one, or none at all.
        assertEquals(Verdict.Level.WAITING, verdict("EPH=$stored 4193").level)
        assertEquals(Verdict.Level.WAITING, verdict("EPH=${stored - 3600} 7012").level)
        assertEquals(Verdict.Level.WAITING, verdict("EPH=").level)
    }

    @Test
    fun verdict_noProblemIsShownWhileApplying() {
        val before = DeviceStatus.parse("SVC=stopped\nPID=\nRULE=\nHOOK=0\nPROBE=\nRP=resetprop\n")
        val verdict = PrivacyVerdict.agnss(AgnssMode.OWN, before, own(port = 0), now)
        assertEquals(Verdict.Level.PROBLEM, verdict.level)
        val shown = verdict.whileApplying()
        assertEquals(Verdict.Level.WAITING, shown.level)
        assertTrue(shown.checks.none { it.state == Check.State.PROBLEM })
        assertEquals(verdict.checks.size, shown.checks.size)
        assertEquals(Verdict.Level.WAITING, PrivacyVerdict.probe(ProbeMode.GOOGLE, before).whileApplying().level)
        // What already works stays as it is.
        val working = PrivacyVerdict.agnss(AgnssMode.OWN, DeviceStatus.parse(statusOutput), own(), now)
        assertEquals(working, working.whileApplying())
    }

    @Test
    fun verdict_anOldConfirmationDoesNotCountForANewerReply() {
        val served = AgnssServer.Served(now - 10_000, 60, 7012) // after the logged success
        val verdict = PrivacyVerdict.agnss(AgnssMode.OWN, DeviceStatus.parse(statusOutput), own(request = served), now)
        assertEquals(Verdict.Level.WAITING, verdict.level)
    }

    @Test
    fun verdict_problemWhenTheRedirectPointsElsewhere() {
        val verdict = PrivacyVerdict.agnss(AgnssMode.OWN, DeviceStatus.parse(statusOutput), own(port = 38212), now)
        assertEquals(Verdict.Level.PROBLEM, verdict.level)
        assertTrue("${verdict.detail}", verdict.detail.orEmpty().contains("Redirect"))
    }

    @Test
    fun verdict_problemWhenDownloadsFail() {
        val verdict = PrivacyVerdict.agnss(
            AgnssMode.OWN, DeviceStatus.parse(statusOutput), own(satellites = 0, request = null, problem = "No connection to BKG"), now
        )
        assertEquals(Verdict.Level.PROBLEM, verdict.level)
        assertTrue("${verdict.detail}", verdict.detail.orEmpty().contains("No connection"))
    }

    @Test
    fun verdict_offAndProbe() {
        val stopped = DeviceStatus.parse(statusOutput.replace("SVC=running", "SVC=stopped").replace("PID=812", "PID="))
        assertEquals(Verdict.Level.WORKING, PrivacyVerdict.agnss(AgnssMode.OFF, stopped, own(), now).level)
        assertEquals(Verdict.Level.PROBLEM, PrivacyVerdict.agnss(AgnssMode.OFF, DeviceStatus.parse(statusOutput), own(), now).level)
        assertEquals(Verdict.Level.WORKING, PrivacyVerdict.probe(ProbeMode.GOOGLE, stopped).level)
        val huawei = DeviceStatus.parse(statusOutput.replace(Regex("PROBE=.*"), "PROBE=").replace("RP=resetprop", "RP="))
        val notApplied = PrivacyVerdict.probe(ProbeMode.GOOGLE, huawei)
        assertEquals(Verdict.Level.PROBLEM, notApplied.level)
        assertTrue("${notApplied.detail}", notApplied.detail.orEmpty().contains("Magisk"))
    }

    @Test
    fun shell_redirectTargetsTheGpsUserOnly() {
        val cmd = PrivacyShell.redirectAdd(38211)
        assertTrue(cmd.contains("--uid-owner \$U"))
        assertTrue(cmd.contains("--dport 80"))
        assertTrue(cmd.contains("--to-ports 38211"))
        assertTrue(cmd.contains("-C OUTPUT -j fytpp_agnss"))
    }

    @Test
    fun shell_bootScriptHoldsOnlyWhatIsChosen() {
        val probeOnly = PrivacyShell.bootScript(AgnssMode.STOCK, ProbeMode.GOOGLE, 38211)
        assertTrue(probeOnly.contains("ro.lsec.probe_net"))
        assertFalse(probeOnly.contains("iptables"))
        assertFalse(probeOnly.contains("stop vendor"))
        val off = PrivacyShell.bootScript(AgnssMode.OFF, ProbeMode.STOCK, 0)
        assertTrue(off.contains("stop vendor.unicore_service"))
        assertFalse(off.contains("resetprop"))
        val own = PrivacyShell.bootScript(AgnssMode.OWN, ProbeMode.STOCK, 38213)
        assertTrue(own.contains("--to-ports 38213"))
        assertFalse(own.lines().any { it.trim() == "exit 0" })
        val write = PrivacyShell.bootScriptWrite(own)
        assertTrue(write.contains("<<'FYTPP_EOF'\n#!/system/bin/sh"))
        assertTrue(write.contains("\nFYTPP_EOF\n"))
    }

    @Test
    fun server_answersLikeTheProvider() {
        val header = String(AgnssServer.header(200, "OK", 8155, civilSeconds(2026, 12, 20, 1, 39, 19) * 1000L))
        assertEquals(
            "HTTP/1.1 200 OK\r\nDate: Sun, 20 Dec 2026 01:39:19 GMT\r\nContent-Type: application/octet-stream\r\n" +
                "Content-Length: 8155\r\nConnection: close\r\n\r\n",
            header
        )
        val request = "POST /rxn-api/locationApi/rtcm HTTP/1.1\r\nHost: lsectek-api.rx-networks.cn \r\n" +
            "Content-length: 5\r\n\r\n[{}]x"
        assertTrue(AgnssServer.readRequest(ByteArrayInputStream(request.toByteArray())))
        assertFalse(AgnssServer.readRequest(ByteArrayInputStream("\u0016\u0003\u0001garbage".toByteArray())))
    }

    @Test
    fun catalog_everyCountryResolvesAndHasStations() {
        assertTrue(StationCatalog.COUNTRIES.size >= 40)
        assertEquals(StationCatalog.COUNTRIES.size, StationCatalog.COUNTRIES.map { it.iso3 }.toSet().size)
        StationCatalog.COUNTRIES.forEach { country ->
            assertTrue(country.iso3, country.iso2 != null)
            assertTrue(country.iso3, country.stations.isNotEmpty())
            assertTrue(country.iso3, country.stations.all { it.matches(Regex("(IGS|EUREF)/[A-Z0-9]{4}00${country.iso3}")) })
        }
        assertEquals("DEU", StationCatalog.defaultFor("de", "Europe/Berlin").iso3)
        assertEquals("DEU", StationCatalog.defaultFor("LU", "Europe/Luxembourg").iso3)
        assertEquals("CAN", StationCatalog.defaultFor("US", "America/New_York").iso3)
        assertEquals("AUS", StationCatalog.defaultFor(null, "Australia/Sydney").iso3)
        val germany = StationCatalog.stationsFor("DEU")
        assertEquals("IGS/WTZR00DEU", germany.first())
        assertTrue(germany.size > StationCatalog.byIso3("DEU")!!.stations.size)
    }

    @Test
    fun store_urlsAndDayNumbers() {
        assertEquals(2026 to 355, EphemerisStore.yearAndDay(civilDays(2026, 12, 21)))
        assertEquals(2024 to 366, EphemerisStore.yearAndDay(civilDays(2024, 12, 31)))
        assertEquals(2025 to 1, EphemerisStore.yearAndDay(civilDays(2025, 1, 1)))
        val hour = civilSeconds(2026, 12, 21, 3) / 3600
        assertEquals(
            "https://igs.bkg.bund.de/root_ftp/IGS/nrt/355/03/WTZR00DEU_R_20263550300_01H_MN.rnx.gz",
            EphemerisStore.stationUrl("IGS/WTZR00DEU", "R", hour)
        )
        assertEquals(
            "https://igs.bkg.bund.de/root_ftp/IGS/BRDC/2026/355/BRDC00WRD_S_20263550000_01D_MN.rnx.gz",
            EphemerisStore.worldwideUrl(civilDays(2026, 12, 21))
        )
    }

    @Test
    fun store_fallsBackToTheNextStationAndCaches() {
        val requested = ArrayList<String>()
        val file = gzip(SAMPLE)
        val store = EphemerisStore(tmp.newFolder("agnss")) { url ->
            requested += url
            if (url.contains("PTBB00DEU_R")) file else null
        }
        val result = store.refresh("DEU", now)
        assertEquals(EphemerisStore.Result.Downloaded("PTBB00DEU", file.size), result)
        assertTrue(requested[0].contains("WTZR00DEU_R_20263550300"))
        assertEquals(1, store.records().size)
        assertEquals("PTBB00DEU", store.newestSource())
        // The same hour isn't downloaded again.
        requested.clear()
        assertEquals(EphemerisStore.Result.UpToDate("PTBB00DEU"), store.refresh("DEU", now))
        assertTrue(requested.isEmpty())
    }

    @Test
    fun store_stopsAtTheFirstNetworkError() {
        var calls = 0
        val store = EphemerisStore(tmp.newFolder("agnss")) { calls++; throw IOException("timeout") }
        val result = store.refresh("DEU", now)
        assertTrue(result is EphemerisStore.Result.Failed)
        assertEquals(1, calls)
        assertTrue(store.records().isEmpty())
    }

    @Test
    fun store_dropsCorruptFiles() {
        val dir = tmp.newFolder("agnss")
        java.io.File(dir, "WTZR00DEU_2026355_03.rnx.gz").writeBytes(byteArrayOf(0x1F, 0x8B.toByte(), 1, 2, 3))
        val store = EphemerisStore(dir) { null }
        assertTrue(store.records().isEmpty())
        assertTrue(dir.listFiles()!!.isEmpty())
    }

    private fun gzip(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(text.toByteArray()) }
        return out.toByteArray()
    }

    private companion object {
        val SAMPLE = """
     3.04           N: GNSS NAV DATA    M: MIXED            RINEX VERSION / TYPE
                                                            END OF HEADER
G01 2026 12 21 04 00 00 1.035910099745e-04-7.503331289627e-12 0.000000000000e+00
     3.300000000000e+01-3.115625000000e+01 4.860559604675e-09-2.891603607765e+00
    -1.629814505577e-06 2.415659138933e-03 2.546235918999e-06 5.153723817825e+03
     1.440000000000e+04-9.126961231232e-08-2.127624322013e+00-3.911554813385e-08
     9.555033386522e-01 3.279375000000e+02 1.548731376250e-01-8.424993791951e-09
    -1.282196265764e-10 1.000000000000e+00 2.450000000000e+03 0.000000000000e+00
     2.000000000000e+00 0.000000000000e+00-9.313225746155e-09 8.010000000000e+02
     9.999000000000e+08
""".trimStart('\n')
    }

    @Test
    fun store_answersWhileDownloading_andDropsWhatWasClearedMeanwhile() {
        val isDownloading = java.util.concurrent.CountDownLatch(1)
        val mayFinish = java.util.concurrent.CountDownLatch(1)
        val dir = tmp.newFolder("agnss")
        val store = EphemerisStore(dir) {
            isDownloading.countDown()
            mayFinish.await(10, java.util.concurrent.TimeUnit.SECONDS)
            ByteArray(32).also { it[0] = 0x1F; it[1] = 0x8B.toByte() }
        }
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val refresh = pool.submit(java.util.concurrent.Callable { store.refresh("DEU", System.currentTimeMillis()) })
            assertTrue(isDownloading.await(5, java.util.concurrent.TimeUnit.SECONDS))
            // Neither may wait for the download: records() answers the GPS, clear() follows a tap.
            pool.submit { store.records(); store.clear() }.get(2, java.util.concurrent.TimeUnit.SECONDS)
            mayFinish.countDown()
            assertEquals(EphemerisStore.Result.Outdated, refresh.get(5, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue(dir.listFiles().orEmpty().isEmpty())
        } finally {
            mayFinish.countDown()
            pool.shutdownNow()
        }
    }
}
