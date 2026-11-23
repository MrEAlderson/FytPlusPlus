package de.marcely.fytplusplus.util

import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Process-wide coroutine scope for work that must outlive a ViewModel or a BroadcastReceiver
 * (shell status checks, auto-start runs).
 *
 * The SupervisorJob keeps one failing job from cancelling the others. The handler logs
 * anything uncaught instead of letting it reach the thread's default handler and crash the process.
 */
object AppScope {
    private const val TAG = "AppScope"

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        try {
            Log.e(TAG, "Uncaught exception in background job", throwable)
        } catch (_: Throwable) {
            // android.util.Log is unavailable in plain JVM unit tests.
        }
    }

    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
}
