package de.marcely.fytplusplus

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import de.marcely.fytplusplus.update.AppRelease
import de.marcely.fytplusplus.update.UpdateChecker
import de.marcely.fytplusplus.update.UpdateInstaller
import de.marcely.fytplusplus.update.UpdatePhase
import de.marcely.fytplusplus.update.UpdateViewModel
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class UpdateTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val dispatcher = UnconfinedTestDispatcher()

    private var latest: () -> AppRelease? = { null }
    private var fetches = 0
    private var now = 0L

    private class FakeInstaller(app: Application) : UpdateInstaller(app) {
        var allowed = true
        var downloadFails = false
        val installed = mutableListOf<String>()
        override fun canInstall() = allowed
        override suspend fun download(release: AppRelease, onProgress: (Float) -> Unit): File {
            if (downloadFails) throw IOException("offline")
            return File("update.apk")
        }

        override suspend fun install(apk: File, version: String) {
            installed += version
        }
    }

    private val installer = FakeInstaller(app)
    private val newer = AppRelease("999.0", "", "https://example.invalid/app.apk", 1)

    @Before
    fun setUp() {
        PreferenceManager.resetForTesting()
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel() = UpdateViewModel(app, { fetches++; latest() }, installer, dispatcher, { now })

    @Test
    fun comparesVersionsByNumber() {
        assertTrue(UpdateChecker.isNewer("1.10", "1.9"))
        assertTrue(UpdateChecker.isNewer("v1.0.1", "1.0"))
        assertFalse(UpdateChecker.isNewer("1.0.0", "1.0"))
        assertFalse(UpdateChecker.isNewer("0.9", "1.0"))
        assertFalse(UpdateChecker.isNewer("nightly", "1.0"))
    }

    @Test
    fun parsesGitHubRelease() {
        val release = UpdateChecker.parse(
            """{"tag_name":"v1.1","body":"## Changes\r\n* Add thing (abc1234)\r\n\r\n**Full Changelog**: https://x",
               "assets":[{"name":"mapping.txt","browser_download_url":"https://x/m"},
               {"name":"FytPlusPlus-v1.1.apk","size":5,"digest":"sha256:AB12","browser_download_url":"https://x/a.apk"}]}"""
        )!!
        assertEquals("1.1", release.version)
        assertEquals("Changes\n• Add thing", release.notes)
        assertEquals("https://x/a.apk", release.apkUrl)
        assertEquals("ab12", release.apkSha256)
    }

    @Test
    fun releaseWithoutApkIsIgnored() {
        assertNull(UpdateChecker.parse("""{"tag_name":"v2","body":null,"assets":[]}"""))
    }

    @Test
    fun automaticCheckStaysSilentWhenItFails() {
        latest = { throw IOException("offline") }
        val viewModel = viewModel()
        viewModel.checkOnOpen()
        assertEquals(UpdatePhase.IDLE, viewModel.uiState.value.phase)
        assertFalse(viewModel.uiState.value.isDialogVisible)
    }

    @Test
    fun automaticCheckStaysSilentWhenUpToDate() {
        val viewModel = viewModel()
        viewModel.checkOnOpen()
        assertEquals(UpdatePhase.IDLE, viewModel.uiState.value.phase)
        assertFalse(viewModel.uiState.value.isDialogVisible)
    }

    @Test
    fun manualCheckReportsTheOutcome() {
        val viewModel = viewModel()
        viewModel.checkNow()
        assertEquals(UpdatePhase.UP_TO_DATE, viewModel.uiState.value.phase)

        latest = { throw IOException("offline") }
        viewModel.checkNow()
        assertEquals(UpdatePhase.CHECK_FAILED, viewModel.uiState.value.phase)
    }

    @Test
    fun foundUpdateOpensTheDialog() {
        latest = { newer }
        val viewModel = viewModel()
        viewModel.checkOnOpen()
        assertTrue(viewModel.uiState.value.isDialogVisible)
        assertEquals(newer, viewModel.uiState.value.release)
    }

    @Test
    fun disabledSettingOnlyStopsTheAutomaticCheck() {
        val viewModel = viewModel()
        viewModel.setCheckOnOpenEnabled(false)
        viewModel.checkOnOpen()
        assertEquals(0, fetches)
        viewModel.checkNow()
        assertEquals(1, fetches)
    }

    @Test
    fun reopeningSoonDoesNotAskAgain() {
        val viewModel = viewModel()
        viewModel.checkOnOpen()
        viewModel.checkOnOpen()
        assertEquals(1, fetches)
        now += 2 * 60 * 60_000L
        viewModel.checkOnOpen()
        assertEquals(2, fetches)
    }

    @Test
    fun installsAfterDownloading() {
        latest = { newer }
        val viewModel = viewModel()
        viewModel.checkNow()
        viewModel.installUpdate()
        assertEquals(listOf("999.0"), installer.installed)
        assertEquals(UpdatePhase.INSTALLING, viewModel.uiState.value.phase)
    }

    @Test
    fun asksForPermissionBeforeInstalling() {
        latest = { newer }
        installer.allowed = false
        val viewModel = viewModel()
        viewModel.checkNow()
        viewModel.installUpdate()
        assertEquals(UpdatePhase.NEEDS_PERMISSION, viewModel.uiState.value.phase)
        assertTrue(installer.installed.isEmpty())
    }

    @Test
    fun failedDownloadIsReported() {
        latest = { newer }
        installer.downloadFails = true
        val viewModel = viewModel()
        viewModel.checkNow()
        viewModel.installUpdate()
        assertEquals(UpdatePhase.INSTALL_FAILED, viewModel.uiState.value.phase)
    }
}
