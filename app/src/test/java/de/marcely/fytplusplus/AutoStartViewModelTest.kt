package de.marcely.fytplusplus

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import de.marcely.fytplusplus.util.PreferenceManager

import de.marcely.fytplusplus.ui.autostart.AutoStartItem
import de.marcely.fytplusplus.ui.autostart.AutoStartType
import de.marcely.fytplusplus.ui.autostart.AutoStartViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AutoStartViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val fakeApplication: Application = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        PreferenceManager.resetForTesting()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun setPeriodicEnabled_updatesState() = runTest(testDispatcher) {
        val viewModel = AutoStartViewModel(fakeApplication)

        viewModel.setPeriodicEnabled(true)
        assertTrue(viewModel.uiState.value.isPeriodicEnabled)

        viewModel.setPeriodicEnabled(false)
        assertFalse(viewModel.uiState.value.isPeriodicEnabled)
    }

    @Test
    fun setPeriodicInterval_updatesStateWithValidRange() = runTest(testDispatcher) {
        val viewModel = AutoStartViewModel(fakeApplication)

        viewModel.setPeriodicInterval(60)
        assertEquals(60, viewModel.uiState.value.periodicIntervalSeconds)

        viewModel.setPeriodicInterval(-5)
        assertEquals(1, viewModel.uiState.value.periodicIntervalSeconds)
    }

    @Test
    fun toggleOptions_updatesState() = runTest(testDispatcher) {
        val viewModel = AutoStartViewModel(fakeApplication)

        viewModel.setBroadcastBootOnAccEnabled(true)
        assertTrue(viewModel.uiState.value.isBroadcastBootOnAccEnabled)

        viewModel.setBroadcastBootOnAccConfiguredAppsOnly(true)
        assertTrue(viewModel.uiState.value.isBroadcastBootOnAccConfiguredAppsOnly)
    }

    @Test
    fun addAndRemoveItem_updatesItemsState() = runTest(testDispatcher) {
        val viewModel = AutoStartViewModel(fakeApplication)
        val item = AutoStartItem(
            id = "item1",
            type = AutoStartType.APP,
            packageName = "com.example.test",
            className = null,
            appName = "Test App",
            componentName = "com.example.test",
            requireWifi = false
        )

        viewModel.addItem(item)
        assertEquals(1, viewModel.uiState.value.items.size)
        assertEquals("com.example.test", viewModel.uiState.value.items[0].packageName)

        viewModel.toggleItemWifi(item, true)
        assertTrue(viewModel.uiState.value.items[0].requireWifi)

        viewModel.removeItem(item)
        assertEquals(0, viewModel.uiState.value.items.size)
    }
}
