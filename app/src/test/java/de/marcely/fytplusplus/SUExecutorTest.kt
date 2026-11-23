package de.marcely.fytplusplus

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

import de.marcely.fytplusplus.shell.AccessMode
import de.marcely.fytplusplus.shell.AdbImpl
import de.marcely.fytplusplus.shell.CommandResult
import de.marcely.fytplusplus.shell.RootImpl
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.shell.ShizukuImpl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SUExecutorTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        SUExecutor.resetForTesting()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun commandResult_isSuccessProperty_worksCorrectly() {
        val successResult = CommandResult(exitCode = 0, stdout = "OK")
        val errorResult = CommandResult(exitCode = 1, stderr = "Failed")
        val fatalResult = CommandResult(exitCode = -1)

        assertTrue(successResult.isSuccess)
        assertFalse(errorResult.isSuccess)
        assertFalse(fatalResult.isSuccess)
    }

    @Test
    fun adbImpl_endpointConfiguration_updatesCorrectly() {
        val adb = AdbImpl(host = "127.0.0.1", port = 5555)
        assertEquals("127.0.0.1", adb.host)
        assertEquals(5555, adb.port)

        adb.setEndpoint("192.168.1.100", 5556)
        assertEquals("192.168.1.100", adb.host)
        assertEquals(5556, adb.port)

        // Invalid port fallback
        adb.setEndpoint("", -1)
        assertEquals("127.0.0.1", adb.host)
        assertEquals(5555, adb.port)
    }

    @Test
    fun adbImpl_checkPermissionWhenDisconnected_setsConnectionError() {
        val adb = AdbImpl(host = "255.255.255.255", port = 59999) // Invalid unreachable IP
        val hasPermission = adb.checkPermission()
        assertFalse(hasPermission)
        assertNotNull(adb.getLastConnectionError())
    }

    @Test
    fun rootImpl_checkPermission_handlesMissingRootGracefully() {
        val root = RootImpl()
        // In JVM test environment, root is not available
        val isRoot = root.checkPermission()
        assertFalse(isRoot)
    }

    @Test
    fun shizukuImpl_checkPermission_handlesMissingShizukuGracefully() {
        val shizuku = ShizukuImpl()
        // In JVM test environment, Shizuku binder is not available
        assertFalse(shizuku.isShizukuInstalledOrRunning())
        assertFalse(shizuku.checkPermission())
    }

    @Test
    fun suExecutor_selectMode_updatesState() {
        assertNull(SUExecutor.activeMode.value)
        assertFalse(SUExecutor.isAccessActive.value)

        SUExecutor.selectMode(AccessMode.ADB)
        assertEquals(AccessMode.ADB, SUExecutor.activeMode.value)

        val implementation = SUExecutor.getActiveImplementation()
        assertNotNull(implementation)
        assertTrue(implementation is AdbImpl)
    }

    @Test
    fun suExecutor_getImplementation_returnsCorrectClasses() {
        assertTrue(SUExecutor.getImplementation(AccessMode.ROOT) is RootImpl)
        assertTrue(SUExecutor.getImplementation(AccessMode.SHIZUKU) is ShizukuImpl)
        assertTrue(SUExecutor.getImplementation(AccessMode.ADB) is AdbImpl)
    }

    @Test
    fun suExecutor_executeWithMode_delegatesExecution() {
        SUExecutor.selectMode(AccessMode.ADB)
        val result = SUExecutor.execute("echo test")
        assertNotNull(result)
    }
}
