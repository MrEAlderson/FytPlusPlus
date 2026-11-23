package de.marcely.fytplusplus

import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import de.marcely.fytplusplus.util.PreferenceManager

import android.app.Application
import de.marcely.fytplusplus.shell.AccessMode
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.ui.launcher.LauncherApp
import de.marcely.fytplusplus.ui.launcher.LauncherRepository
import de.marcely.fytplusplus.ui.launcher.LauncherViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FakeLauncherRepository(
    private val fakeList: List<LauncherApp>
) : LauncherRepository {
    override fun getInstalledLaunchers(): List<LauncherApp> = fakeList
    override fun getDefaultLauncher(): LauncherApp? = fakeList.firstOrNull { it.isDefault }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class LauncherViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val fakeApplication: Application = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        PreferenceManager.resetForTesting()
        SUExecutor.resetForTesting()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun repository_returnsInstalledLaunchersAndIdentifiesDefault() {
        val sampleList = listOf(
            LauncherApp("FYT Home", "com.fyt.launcher", "com.fyt.launcher.MainActivity", isDefault = true),
            LauncherApp("Nova Launcher", "com.teslacoilsw.launcher", "com.teslacoilsw.launcher.NovaLauncher", isDefault = false)
        )
        val fakeRepo = FakeLauncherRepository(sampleList)

        assertEquals(2, fakeRepo.getInstalledLaunchers().size)
        val defaultLauncher = fakeRepo.getDefaultLauncher()
        assertNotNull(defaultLauncher)
        assertEquals("com.fyt.launcher", defaultLauncher?.packageName)
        assertTrue(defaultLauncher?.isDefault == true)
    }

    @Test
    fun viewModel_loadsLaunchersFromRepository() = runTest(testDispatcher) {
        val sampleList = listOf(
            LauncherApp("FYT Home", "com.fyt.launcher", "com.fyt.launcher.MainActivity", isDefault = true),
            LauncherApp("Nova Launcher", "com.teslacoilsw.launcher", "com.teslacoilsw.launcher.NovaLauncher", isDefault = false)
        )
        val fakeRepo = FakeLauncherRepository(sampleList)
        val viewModel = LauncherViewModel(fakeApplication, fakeRepo, testDispatcher)

        val state = viewModel.uiState.value
        assertEquals(2, state.launchers.size)
        assertNotNull(state.currentDefault)
        assertEquals("FYT Home", state.currentDefault?.label)
    }

    @Test
    fun selectLauncher_executesCommandsAndUpdatesState() = runTest(testDispatcher) {
        val sampleList = listOf(
            LauncherApp("Nova Launcher", "com.teslacoilsw.launcher", "com.teslacoilsw.launcher.NovaLauncher", isDefault = false)
        )
        val fakeRepo = FakeLauncherRepository(sampleList)
        val viewModel = LauncherViewModel(fakeApplication, fakeRepo, testDispatcher)

        SUExecutor.selectMode(AccessMode.ADB)

        viewModel.selectLauncher(sampleList[0])

        val state = viewModel.uiState.value
        assertNotNull(state.actionMessage)
        assertFalse(state.isSettingDefault)
    }

    @Test
    fun resetDefaultLauncher_clearsConfigurationAndUpdatesState() = runTest(testDispatcher) {
        val fakeRepo = FakeLauncherRepository(emptyList())
        val viewModel = LauncherViewModel(fakeApplication, fakeRepo, testDispatcher)

        SUExecutor.selectMode(AccessMode.ADB)

        viewModel.resetDefaultLauncher()

        val state = viewModel.uiState.value
        assertNotNull(state.actionMessage)
        assertFalse(state.isSettingDefault)
        assertEquals("Reset default launcher configuration.", state.actionMessage)
        assertTrue(state.lastCommandResult?.isSuccess == true)
    }

    @Test
    fun clearActionMessage_resetsStateMessage() = runTest(testDispatcher) {
        val fakeRepo = FakeLauncherRepository(emptyList())
        val viewModel = LauncherViewModel(fakeApplication, fakeRepo, testDispatcher)

        viewModel.clearActionMessage()
        assertNull(viewModel.uiState.value.actionMessage)
    }
}
