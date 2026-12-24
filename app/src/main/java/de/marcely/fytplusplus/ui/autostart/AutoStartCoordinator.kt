package de.marcely.fytplusplus.ui.autostart

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.annotation.StringRes
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What triggered an auto-start run. */
enum class AutoStartSource(@param:StringRes private val labelRes: Int) {
    BOOT(R.string.common_boot),
    ACC_ON(R.string.auto_start_coordinator_acc),
    PERIODIC(R.string.auto_start_coordinator_periodic_check),
    USER(R.string.auto_start_coordinator_settings_change),
    APP_OPEN(R.string.auto_start_coordinator_app_opened),
    UPDATE(R.string.auto_start_coordinator_update);

    val label: String get() = str(labelRes)
}

/**
 * Serializes every auto-start run so BOOT_COMPLETED, ACC ON, the periodic alarm and UI edits
 * can never execute [AutoStartExecutor.executeAll] concurrently (which caused double launches
 * and fights over focus restore).
 */
object AutoStartCoordinator {
    private const val TAG = "AutoStartCoordinator"

    /** System triggers that arrive within this window after a finished run are dropped (BOOT + ACCON on cold start). */
    private const val SYSTEM_TRIGGER_COOLDOWN_MS = 5_000L

    private val mutex = Mutex()

    @Volatile
    private var lastRunFinishedAt = 0L

    /**
     * Runs triggered by the system (boot, ACC, periodic alarm). Skipped if a run is in progress
     * or one has just finished.
     *
     * @return true if this call performed a run.
     */
    suspend fun runFromSystemTrigger(
        context: Context,
        items: List<AutoStartItem>,
        source: AutoStartSource,
        waitForWifiMs: Long = 0L
    ): Boolean {
        if (items.isEmpty()) return false

        val sinceLast = SystemClock.elapsedRealtime() - lastRunFinishedAt
        if (lastRunFinishedAt != 0L && sinceLast in 0 until SYSTEM_TRIGGER_COOLDOWN_MS) {
            log("Skipping auto-start from $source: previous run finished ${sinceLast}ms ago.")
            return false
        }
        if (!mutex.tryLock()) {
            log("Skipping auto-start from $source: a run is already in progress.")
            return false
        }
        try {
            AutoStartExecutor.executeAll(context, items, source, waitForWifiMs)
        } finally {
            lastRunFinishedAt = SystemClock.elapsedRealtime()
            mutex.unlock()
        }
        return true
    }

    /**
     * Runs triggered by the user (config changes, enabling periodic mode). Waits for any running
     * pass to finish instead of being dropped, so a just-added item is still launched.
     */
    suspend fun runFromUser(context: Context, items: List<AutoStartItem>) {
        if (items.isEmpty()) return
        mutex.withLock {
            try {
                AutoStartExecutor.executeAll(context, items, AutoStartSource.USER)
            } finally {
                lastRunFinishedAt = SystemClock.elapsedRealtime()
            }
        }
    }

    private fun log(message: String) {
        try {
            Log.i(TAG, message)
        } catch (_: Throwable) {
        }
    }
}
